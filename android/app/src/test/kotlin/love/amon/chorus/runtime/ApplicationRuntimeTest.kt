package love.amon.chorus.runtime

import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import love.amon.chorus.data.AccountDatabase
import love.amon.chorus.data.AccountDatabaseFactory
import love.amon.chorus.data.BundledAccountDatabaseFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ApplicationRuntimeTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun testBuildInfo() = BuildInfo(
        versionName = "0.1.test",
        versionCode = 1,
        gitSha = "0000000000000000000000000000000000000000",
        milestone = "Test"
    )

    @Test
    fun stalledSinkPreservesBoundedSnapshotAndSiblingWork() = runBlocking {
        val workerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val sinkEntered = CompletableDeferred<Unit>()
        val releaseSink = CountDownLatch(1)
        val logger = BufferedRuntimeLogger(workerScope) {
            sinkEntered.complete(Unit)
            check(releaseSink.await(10, TimeUnit.SECONDS))
            error("sink unavailable")
        }
        val runtime = ApplicationRuntime(
            buildInfo = testBuildInfo(),
            databaseFactory = BundledAccountDatabaseFactory(tempFolder.newFolder("db")),
            logger = logger
        )
        try {
            val started = CompletableDeferred<Unit>()
            val resume = CompletableDeferred<Unit>()
            val slow = async {
                withTimeout(10_000) {
                    runtime.isolatedFailures.first { failures ->
                        started.complete(Unit)
                        resume.await()
                        failures.isNotEmpty()
                    }
                }
            }
            started.await()
            withTimeout(5_000) {
                runtime.launchIndependentCapability("probe-0") { error("failure") }.join()
                sinkEntered.await()
                for (index in 1..24) {
                    runtime.launchIndependentCapability("probe-$index") { error("failure") }.join()
                }
            }
            val snapshot = runtime.isolatedFailures.first()
            resume.complete(Unit)
            assertEquals(snapshot, slow.await())
            assertEquals((5..24).map { "probe-$it" }, snapshot.map { it.taskName })
            val sibling = runtime.launchIndependentCapability("healthy") {}
            withTimeout(5_000) { sibling.join() }
            assertFalse(sibling.isCancelled)
            // Runtime teardown is independent of the process-owned diagnostic worker.
            withTimeout(5_000) { runtime.shutdown() }
            assertEquals(0L, logger.snapshot().failedWrites)
        } finally {
            releaseSink.countDown()
            workerScope.cancel()
            runtime.shutdown()
        }
    }

    @Test
    fun switchingAccountAwaitsOldTaskFinalizationBeforeClosingDbAndDi() = runBlocking {
        val events = Collections.synchronizedList(mutableListOf<String>())
        val runtime = ApplicationRuntime(
            buildInfo = testBuildInfo(),
            databaseFactory = BundledAccountDatabaseFactory(tempFolder.newFolder("db")),
            accountDiScopeFactory = { _, instanceId, _ ->
                AutoCloseable { events += "di-closed:$instanceId" }
            },
            databaseCloser = { db ->
                events += "db-closed"
                db.close()
            }
        )
        try {
            val sessionA = runtime.activateAccount(AccountId("user-alpha"))
            val taskStarted = CompletableDeferred<Unit>()
            val allowCleanupFinish = CompletableDeferred<Unit>()

            val jobA = sessionA.launchSupervisedTask("sync-task") {
                taskStarted.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) {
                        allowCleanupFinish.await()
                        events += "task-finalized"
                    }
                }
            }
            withTimeout(5_000) { taskStarted.await() }

            val switchJob = launch(Dispatchers.Default) {
                runtime.activateAccount(AccountId("user-beta"))
            }

            // Wait until sessionA is unpublished before releasing task cleanup.
            withTimeout(5_000) {
                runtime.activeAccount.first { it == null }
            }
            assertFalse("DB must not close before task finalization", events.contains("db-closed"))
            assertFalse("DI must not close before task finalization", events.any { it.startsWith("di-closed") })

            allowCleanupFinish.complete(Unit)
            withTimeout(5_000) { switchJob.join() }

            assertTrue(jobA.isCancelled)
            assertFalse(sessionA.isActive.value)
            val sessionB = runtime.activeAccount.value
            assertEquals(AccountId("user-beta"), sessionB?.accountId)
            assertNotEquals(sessionA.sessionInstanceId, sessionB?.sessionInstanceId)
            assertEquals(
                listOf("task-finalized", "db-closed", "di-closed:${sessionA.sessionInstanceId}"),
                events
            )
        } finally {
            runtime.shutdown()
        }
    }

    @Test
    fun clearingAccountAndReenteringCreatesDistinctSessionInstance() = runBlocking {
        val runtime = ApplicationRuntime(
            buildInfo = testBuildInfo(),
            databaseFactory = BundledAccountDatabaseFactory(tempFolder.newFolder("db"))
        )
        try {
            val first = runtime.activateAccount(AccountId("user-alpha"))
            runtime.clearAccount()
            assertNull(runtime.activeAccount.value)
            assertFalse(first.isActive.value)

            val second = runtime.activateAccount(AccountId("user-alpha"))
            assertNotEquals(first.sessionInstanceId, second.sessionInstanceId)
            assertTrue(second.isActive.value)
        } finally {
            runtime.shutdown()
        }
    }

    @Test
    fun capabilityFailureIsIsolatedAndLoggedWithoutSensitiveMessage() = runBlocking {
        val loggedMessages = Collections.synchronizedList(mutableListOf<String>())
        val runtime = ApplicationRuntime(
            buildInfo = testBuildInfo(),
            databaseFactory = BundledAccountDatabaseFactory(tempFolder.newFolder("db")),
            logger = RuntimeLogger { _, _, message -> loggedMessages += message }
        )
        try {
            val siblingStarted = CompletableDeferred<Unit>()
            val proceedSibling = CompletableDeferred<Unit>()
            val siblingCompleted = AtomicBoolean(false)

            val playbackJob = runtime.launchIndependentCapability("personal-playback") {
                siblingStarted.complete(Unit)
                proceedSibling.await()
                siblingCompleted.set(true)
            }
            withTimeout(5_000) { siblingStarted.await() }

            val failingJob = runtime.launchIndependentCapability("collaboration-sync") {
                error("Bearer secret-token-should-not-be-logged")
            }
            withTimeout(5_000) { failingJob.join() }

            proceedSibling.complete(Unit)
            withTimeout(5_000) { playbackJob.join() }

            assertTrue("Sibling capability must complete despite peer failure", siblingCompleted.get())
            assertFalse(playbackJob.isCancelled)
            val failures = runtime.isolatedFailures.first { it.isNotEmpty() }
            assertEquals("collaboration-sync", failures.last().taskName)
            assertEquals("IllegalStateException", failures.last().errorType)
            assertTrue(loggedMessages.any { it.contains("collaboration-sync") && it.contains("IllegalStateException") })
            assertFalse(
                "Raw exception message must not be logged",
                loggedMessages.any { it.contains("secret-token-should-not-be-logged") }
            )
        } finally {
            runtime.shutdown()
        }
    }

    @Test
    fun uiCollectorCancellationDoesNotCancelRuntimeOwnedWork() = runBlocking {
        val runtime = ApplicationRuntime(
            buildInfo = testBuildInfo(),
            databaseFactory = BundledAccountDatabaseFactory(tempFolder.newFolder("db"))
        )
        try {
            val session = runtime.activateAccount(AccountId("user-alpha"))
            val workGate = CompletableDeferred<Unit>()
            val workFinished = AtomicBoolean(false)

            val accountJob = session.launchSupervisedTask("background-work") {
                workGate.await()
                workFinished.set(true)
            }

            val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val observed = CompletableDeferred<AccountSession?>()
            uiScope.launch {
                runtime.activeAccount.collect { current ->
                    if (current != null && !observed.isCompleted) {
                        observed.complete(current)
                    }
                }
            }
            withTimeout(5_000) { observed.await() }
            uiScope.cancel("Simulated Activity destroyed")

            assertTrue(session.isActive.value)
            assertFalse(accountJob.isCancelled)

            workGate.complete(Unit)
            withTimeout(5_000) { accountJob.join() }
            assertTrue(workFinished.get())
        } finally {
            runtime.shutdown()
        }
    }

    @Test
    fun callerCancellationDuringTeardownStillReleasesOldSessionAndSkipsNextOpen() = runBlocking {
        val openedAccounts = Collections.synchronizedList(mutableListOf<AccountId>())
        val dbClosed = CompletableDeferred<Unit>()
        val diClosed = CompletableDeferred<Unit>()
        val realFactory = BundledAccountDatabaseFactory(tempFolder.newFolder("db"))
        val trackingFactory = object : AccountDatabaseFactory {
            override fun open(accountId: AccountId): AccountDatabase {
                openedAccounts += accountId
                return realFactory.open(accountId)
            }
        }
        val runtime = ApplicationRuntime(
            buildInfo = testBuildInfo(),
            databaseFactory = trackingFactory,
            accountDiScopeFactory = { _, _, _ -> AutoCloseable { diClosed.complete(Unit) } },
            databaseCloser = { db ->
                db.close()
                dbClosed.complete(Unit)
            }
        )
        try {
            val sessionA = runtime.activateAccount(AccountId("user-alpha"))
            val taskStarted = CompletableDeferred<Unit>()
            val allowTaskExit = CompletableDeferred<Unit>()

            sessionA.launchSupervisedTask("long-task") {
                taskStarted.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) {
                        allowTaskExit.await()
                    }
                }
            }
            withTimeout(5_000) { taskStarted.await() }

            val callerJob = launch(Dispatchers.Default) {
                runtime.activateAccount(AccountId("user-beta"))
            }

            // Wait until sessionA is unpublished, then cancel caller BEFORE teardown completes.
            withTimeout(5_000) { runtime.activeAccount.first { it == null } }
            callerJob.cancel(CancellationException("Caller cancelled mid-teardown"))
            allowTaskExit.complete(Unit)
            withTimeout(5_000) { callerJob.join() }

            // Teardown of sessionA must still complete, and user-beta must NOT be opened.
            withTimeout(5_000) { dbClosed.await() }
            withTimeout(5_000) { diClosed.await() }
            assertNull(runtime.activeAccount.value)
            assertEquals(listOf(AccountId("user-alpha")), openedAccounts)
        } finally {
            runtime.shutdown()
        }
    }

    @Test
    fun callerCancellationDuringDatabaseOpenClosesNewlyOpenedDatabase() = runBlocking {
        val openEntered = CompletableDeferred<Unit>()
        val allowOpenReturn = CompletableDeferred<Unit>()
        val closedCount = AtomicInteger(0)
        val realFactory = BundledAccountDatabaseFactory(tempFolder.newFolder("db"))
        val gatedFactory = object : AccountDatabaseFactory {
            override fun open(accountId: AccountId): AccountDatabase {
                openEntered.complete(Unit)
                runBlocking { allowOpenReturn.await() }
                return realFactory.open(accountId)
            }
        }
        val runtime = ApplicationRuntime(
            buildInfo = testBuildInfo(),
            databaseFactory = gatedFactory,
            databaseCloser = { db ->
                closedCount.incrementAndGet()
                db.close()
            }
        )
        try {
            val activationJob = launch(Dispatchers.Default) {
                runtime.activateAccount(AccountId("user-alpha"))
            }

            withTimeout(5_000) { openEntered.await() }
            activationJob.cancel(CancellationException("Caller cancelled while DB opening"))
            allowOpenReturn.complete(Unit)
            withTimeout(5_000) { activationJob.join() }

            assertTrue(activationJob.isCancelled)
            assertNull(runtime.activeAccount.value)
            assertEquals("Newly opened database must be closed on cancellation", 1, closedCount.get())
        } finally {
            runtime.shutdown()
        }
    }

    @Test
    fun diScopeCreationFailureRollsBackNewlyOpenedDatabase() = runBlocking {
        val closedCount = AtomicInteger(0)
        val runtime = ApplicationRuntime(
            buildInfo = testBuildInfo(),
            databaseFactory = BundledAccountDatabaseFactory(tempFolder.newFolder("db")),
            accountDiScopeFactory = { _, _, _ -> error("Simulated DI scope failure") },
            databaseCloser = { db ->
                closedCount.incrementAndGet()
                db.close()
            }
        )
        try {
            var caught: IllegalStateException? = null
            try {
                runtime.activateAccount(AccountId("user-alpha"))
            } catch (e: IllegalStateException) {
                caught = e
            }
            assertEquals("Simulated DI scope failure", caught?.message)
            assertNull(runtime.activeAccount.value)
            assertEquals("Database must be rolled back when DI scope creation fails", 1, closedCount.get())
        } finally {
            runtime.shutdown()
        }
    }

    @Test
    fun databaseCloseFailureStillAttemptsDiScopeCleanup() = runBlocking {
        val diClosed = AtomicBoolean(false)
        val runtime = ApplicationRuntime(
            buildInfo = testBuildInfo(),
            databaseFactory = BundledAccountDatabaseFactory(tempFolder.newFolder("db")),
            accountDiScopeFactory = { _, _, _ -> AutoCloseable { diClosed.set(true) } },
            databaseCloser = { db ->
                db.close()
                throw IllegalStateException("Simulated DB close failure")
            }
        )
        try {
            runtime.activateAccount(AccountId("user-alpha"))
            var caught: IllegalStateException? = null
            try {
                runtime.clearAccount()
            } catch (e: IllegalStateException) {
                caught = e
            }
            assertEquals("Simulated DB close failure", caught?.message)
            assertTrue("DI scope close must still run even when DB close throws", diClosed.get())
            assertNull(runtime.activeAccount.value)
        } finally {
            runtime.shutdown()
        }
    }

    @Test
    fun shutdownSerializesWithConcurrentActivationAndRejectsPostShutdownActivation() = runBlocking {
        val openEntered = CompletableDeferred<Unit>()
        val allowOpenReturn = CompletableDeferred<Unit>()
        val closedCount = AtomicInteger(0)
        val realFactory = BundledAccountDatabaseFactory(tempFolder.newFolder("db"))
        val gatedFactory = object : AccountDatabaseFactory {
            override fun open(accountId: AccountId): AccountDatabase {
                openEntered.complete(Unit)
                runBlocking { allowOpenReturn.await() }
                return realFactory.open(accountId)
            }
        }
        val runtime = ApplicationRuntime(
            buildInfo = testBuildInfo(),
            databaseFactory = gatedFactory,
            databaseCloser = { db ->
                closedCount.incrementAndGet()
                db.close()
            }
        )

        val activationJob = launch(Dispatchers.Default) {
            runtime.activateAccount(AccountId("user-alpha"))
        }
        withTimeout(5_000) { openEntered.await() }

        val shutdownJob = launch(Dispatchers.Default) {
            runtime.shutdown()
        }

        allowOpenReturn.complete(Unit)
        withTimeout(5_000) {
            activationJob.join()
            shutdownJob.join()
        }

        assertNull(runtime.activeAccount.value)
        assertEquals("Session opened before shutdown must be closed by shutdown", 1, closedCount.get())

        var postShutdownError: IllegalStateException? = null
        try {
            runtime.activateAccount(AccountId("user-beta"))
        } catch (e: IllegalStateException) {
            postShutdownError = e
        }
        assertTrue(postShutdownError != null)
        assertNull(runtime.activeAccount.value)
    }

    @Test
    fun accountOwnedJobIsRejectedFromCallingClearOrActivateSynchronously() = runBlocking {
        val runtime = ApplicationRuntime(
            buildInfo = testBuildInfo(),
            databaseFactory = BundledAccountDatabaseFactory(tempFolder.newFolder("db"))
        )
        try {
            val session = runtime.activateAccount(AccountId("user-alpha"))
            val clearError = CompletableDeferred<Throwable?>()
            val activateError = CompletableDeferred<Throwable?>()

            val job = session.launchSupervisedTask("self-transition-attempt") {
                val caughtClear = runCatching { runtime.clearAccount() }.exceptionOrNull()
                clearError.complete(caughtClear)

                val caughtActivate = runCatching { runtime.activateAccount(AccountId("user-beta")) }.exceptionOrNull()
                activateError.complete(caughtActivate)
            }
            withTimeout(5_000) { job.join() }

            assertTrue(clearError.await() is IllegalStateException)
            assertTrue(activateError.await() is IllegalStateException)
            assertEquals(AccountId("user-alpha"), runtime.activeAccount.value?.accountId)
            assertTrue(session.isActive.value)
        } finally {
            runtime.shutdown()
        }
    }

    @Test
    fun unpublishedAccountFinalizerCallingClearOrActivateIsRejectedWithoutDeadlock() = runBlocking {
        val dbClosed = CompletableDeferred<Unit>()
        val diClosed = CompletableDeferred<Unit>()
        val finalizerClearError = CompletableDeferred<Throwable?>()
        val finalizerActivateError = CompletableDeferred<Throwable?>()
        val runtime = ApplicationRuntime(
            buildInfo = testBuildInfo(),
            databaseFactory = BundledAccountDatabaseFactory(tempFolder.newFolder("db")),
            accountDiScopeFactory = { _, instanceId, _ ->
                AutoCloseable {
                    if (instanceId == 1L) diClosed.complete(Unit)
                }
            },
            databaseCloser = { db ->
                db.close()
                if (!dbClosed.isCompleted) dbClosed.complete(Unit)
            }
        )
        try {
            val sessionA = runtime.activateAccount(AccountId("user-alpha"))
            val taskStarted = CompletableDeferred<Unit>()

            sessionA.launchSupervisedTask("finalizer-transition-attempt") {
                taskStarted.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) {
                        // Session A is already unpublished (activeAccount == null) during teardown.
                        finalizerClearError.complete(
                            runCatching { runtime.clearAccount() }.exceptionOrNull()
                        )
                        finalizerActivateError.complete(
                            runCatching { runtime.activateAccount(AccountId("user-gamma")) }.exceptionOrNull()
                        )
                    }
                }
            }
            withTimeout(5_000) { taskStarted.await() }

            val sessionB = withTimeout(5_000) {
                runtime.activateAccount(AccountId("user-beta"))
            }

            withTimeout(5_000) {
                dbClosed.await()
                diClosed.await()
            }
            assertTrue(finalizerClearError.await() is IllegalStateException)
            assertTrue(finalizerActivateError.await() is IllegalStateException)
            assertFalse(sessionA.isActive.value)
            assertEquals(AccountId("user-beta"), sessionB.accountId)
            assertEquals(sessionB, runtime.activeAccount.value)
        } finally {
            runtime.shutdown()
        }
    }
}
