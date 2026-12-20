package love.amon.chorus.runtime

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import love.amon.chorus.data.AccountDatabase
import love.amon.chorus.data.AccountDatabaseFactory

internal class ApplicationScopeContextElement(val runtimeInstanceId: Long) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ApplicationScopeContextElement>
}

/**
 * Process/Application-scoped runtime owner.
 *
 * Owns build metadata, application-wide structured concurrency with failure isolation, and
 * serialized transitions of the active [AccountSession]. Independent from Activity/UI
 * recreation: destroying a page or Activity does not cancel Application or Account work.
 */
class ApplicationRuntime(
    val buildInfo: BuildInfo,
    private val databaseFactory: AccountDatabaseFactory,
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val accountDiScopeFactory: ((AccountId, Long, AccountDatabase) -> AutoCloseable)? = null,
    private val databaseCloser: (AccountDatabase) -> Unit = { it.close() },
    private val logger: RuntimeLogger = TimberRuntimeLogger
) {
    private val runtimeInstanceId = runtimeSequence.incrementAndGet()
    private val transitionMutex = Mutex()
    private val sessionSequence = AtomicLong(0L)
    private val isShutDown = AtomicBoolean(false)

    private val _activeAccount = MutableStateFlow<AccountSession?>(null)
    val activeAccount: StateFlow<AccountSession?> = _activeAccount.asStateFlow()

    private val _isolatedFailures = MutableStateFlow<List<IsolatedFailure>>(emptyList())
    val isolatedFailures: StateFlow<List<IsolatedFailure>> = _isolatedFailures.asStateFlow()

    private val applicationJob: CompletableJob = SupervisorJob()

    private val exceptionHandler = CoroutineExceptionHandler { context, throwable ->
        val taskName = context[CoroutineName]?.name ?: "unnamed"
        recordIsolatedFailure(
            IsolatedFailure(
                scopeName = "application",
                taskName = taskName,
                errorType = throwable::class.simpleName ?: "Throwable"
            )
        )
    }

    val applicationScope: CoroutineScope = CoroutineScope(
        applicationJob +
            defaultDispatcher +
            CoroutineName("ApplicationScope") +
            ApplicationScopeContextElement(runtimeInstanceId) +
            exceptionHandler
    )

    /**
     * Launches an independent application-owned capability under [SupervisorJob] isolation so an
     * uncaught failure in one capability (e.g. collaboration) does not cancel sibling capabilities
     * (e.g. personal playback).
     */
    fun launchIndependentCapability(capabilityName: String, block: suspend CoroutineScope.() -> Unit): Job {
        check(!isShutDown.get()) { "Cannot launch capability '$capabilityName' after ApplicationRuntime shutdown" }
        return applicationScope.launch(CoroutineName(capabilityName), block = block)
    }

    /**
     * Serializes account activation/switching.
     *
     * Any previously active [AccountSession] is unpublished and torn down under [NonCancellable]
     * so caller cancellation cannot leak old tasks, DB connections, or DI scopes. Newly acquired
     * DB and DI resources either transfer ownership to the published [AccountSession] or are
     * released immediately if acquisition fails, the caller cancels, or runtime shuts down.
     */
    suspend fun activateAccount(accountId: AccountId): AccountSession {
        rejectAccountOwnedCaller("activateAccount")
        val callerContext = currentCoroutineContext()
        callerContext.ensureActive()

        return transitionMutex.withLock {
            callerContext.ensureActive()
            check(!isShutDown.get()) { "ApplicationRuntime has been shut down" }

            unpublishAndShutdownCurrentLocked()

            callerContext.ensureActive()
            check(!isShutDown.get()) { "ApplicationRuntime has been shut down" }

            val instanceId = sessionSequence.incrementAndGet()
            // Acquire resources inside NonCancellable + ioDispatcher so a newly opened database
            // never crosses a cancellable dispatcher boundary without an owner.
            withContext(NonCancellable + ioDispatcher) {
                var database: AccountDatabase? = null
                var diScopeCloser: AutoCloseable? = null
                var published = false
                try {
                    if (!callerContext.isActive) {
                        throw CancellationException("Account activation cancelled before database open")
                    }
                    check(!isShutDown.get()) { "ApplicationRuntime has been shut down" }

                    val openedDb = databaseFactory.open(accountId)
                    database = openedDb

                    if (!callerContext.isActive) {
                        throw CancellationException("Account activation cancelled after database open")
                    }
                    check(!isShutDown.get()) { "ApplicationRuntime has been shut down" }

                    diScopeCloser = accountDiScopeFactory?.invoke(accountId, instanceId, openedDb)

                    if (!callerContext.isActive) {
                        throw CancellationException("Account activation cancelled after DI scope creation")
                    }
                    check(!isShutDown.get()) { "ApplicationRuntime has been shut down" }

                    val next = AccountSession(
                        accountId = accountId,
                        sessionInstanceId = instanceId,
                        database = openedDb,
                        dispatcher = defaultDispatcher,
                        ioDispatcher = ioDispatcher,
                        onIsolatedFailure = ::recordIsolatedFailure,
                        diScopeCloser = diScopeCloser,
                        databaseCloser = { databaseCloser(openedDb) },
                        logger = logger,
                        runtimeInstanceId = runtimeInstanceId
                    )
                    _activeAccount.value = next
                    published = true
                    next
                } finally {
                    if (!published) {
                        releaseAcquiredResources(
                            instanceId = instanceId,
                            database = database,
                            diScopeCloser = diScopeCloser
                        )
                    }
                }
            }
        }
    }

    /**
     * Unpublishes and tears down the active [AccountSession], awaiting account-owned jobs before
     * closing its database and DI scope. Rejects callers owned by any [AccountSession] of this
     * runtime regardless of whether that session is still published.
     */
    suspend fun clearAccount() {
        rejectAccountOwnedCaller("clearAccount")
        transitionMutex.withLock {
            unpublishAndShutdownCurrentLocked()
        }
    }

    /**
     * Serialized, owner-controlled runtime shutdown. Tears down any active [AccountSession],
     * prevents any subsequent activation, and cancels/awaits application-owned capabilities.
     */
    suspend fun shutdown() {
        rejectAccountOwnedCaller("shutdown")
        val callerAppRuntimeId = currentCoroutineContext()[ApplicationScopeContextElement]?.runtimeInstanceId
        check(callerAppRuntimeId != runtimeInstanceId) {
            "Application-owned coroutine cannot synchronously await ApplicationRuntime.shutdown()"
        }

        withContext(NonCancellable) {
            var sessionFailure: Throwable? = null
            transitionMutex.withLock {
                isShutDown.set(true)
                try {
                    unpublishAndShutdownCurrentLocked()
                } catch (t: Throwable) {
                    sessionFailure = t
                }
            }
            applicationJob.cancel(CancellationException("ApplicationRuntime shut down"))
            applicationJob.join()
            if (sessionFailure != null) {
                throw sessionFailure
            }
        }
    }

    private suspend fun rejectAccountOwnedCaller(operation: String) {
        val callerSession = currentCoroutineContext()[AccountSessionContextElement]
        check(callerSession == null || callerSession.runtimeInstanceId != runtimeInstanceId) {
            "Account-owned coroutine cannot synchronously invoke ApplicationRuntime.$operation()"
        }
    }

    private suspend fun unpublishAndShutdownCurrentLocked() {
        val previous = _activeAccount.value ?: return
        withContext(NonCancellable) {
            _activeAccount.value = null
            previous.shutdown()
        }
    }

    private fun releaseAcquiredResources(instanceId: Long, database: AccountDatabase?, diScopeCloser: AutoCloseable?) {
        if (diScopeCloser != null) {
            try {
                diScopeCloser.close()
            } catch (t: Throwable) {
                logger.logError(
                    LOG_TAG,
                    "Rollback DI scope close failed for session #$instanceId (${t::class.simpleName})"
                )
            }
        }
        if (database != null) {
            try {
                databaseCloser(database)
            } catch (t: Throwable) {
                logger.logError(
                    LOG_TAG,
                    "Rollback database close failed for session #$instanceId (${t::class.simpleName})"
                )
            }
        }
    }

    private fun recordIsolatedFailure(failure: IsolatedFailure) {
        logger.logError(
            LOG_TAG,
            "Isolated failure scope=${failure.scopeName} task=${failure.taskName} error=${failure.errorType}"
        )
        _isolatedFailures.update { current -> (current + failure).takeLast(MAX_RECORDED_FAILURES) }
    }

    private companion object {
        const val LOG_TAG = "ChorusRuntime"
        const val MAX_RECORDED_FAILURES = 20
        val runtimeSequence = AtomicLong(0L)
    }
}
