package love.amon.chorus.runtime

import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import love.amon.chorus.data.AccountDatabase

data class IsolatedFailure(val scopeName: String, val taskName: String, val errorType: String)

internal class AccountSessionContextElement(val runtimeInstanceId: Long, val sessionInstanceId: Long) :
    AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<AccountSessionContextElement>
}

/**
 * Account-scoped runtime instance owned by [ApplicationRuntime].
 *
 * Re-entering the same [AccountId] after sign-out or account switch creates a brand-new
 * [AccountSession] with a distinct [sessionInstanceId]. Teardown cancels all account-owned
 * coroutines and awaits their completion before closing [database] and any DI scope resources.
 */
class AccountSession(
    val accountId: AccountId,
    val sessionInstanceId: Long,
    val database: AccountDatabase,
    dispatcher: CoroutineDispatcher,
    private val ioDispatcher: CoroutineDispatcher,
    private val onIsolatedFailure: (IsolatedFailure) -> Unit,
    private val diScopeCloser: AutoCloseable? = null,
    private val databaseCloser: () -> Unit = { database.close() },
    private val logger: RuntimeLogger = TimberRuntimeLogger,
    private val runtimeInstanceId: Long = 0L
) {
    private val closing = AtomicBoolean(false)
    private val _isActive = MutableStateFlow(true)
    val isActive: StateFlow<Boolean> = _isActive.asStateFlow()

    private val sessionJob: CompletableJob = SupervisorJob()

    private val exceptionHandler = CoroutineExceptionHandler { context, throwable ->
        val taskName = context[CoroutineName]?.name ?: "unnamed"
        onIsolatedFailure(
            IsolatedFailure(
                scopeName = "account:$sessionInstanceId",
                taskName = taskName,
                errorType = throwable::class.simpleName ?: "Throwable"
            )
        )
    }

    val scope: CoroutineScope = CoroutineScope(
        sessionJob +
            dispatcher +
            CoroutineName("AccountScope-$sessionInstanceId") +
            AccountSessionContextElement(
                runtimeInstanceId = runtimeInstanceId,
                sessionInstanceId = sessionInstanceId
            ) +
            exceptionHandler
    )

    fun launchSupervisedTask(taskName: String, block: suspend CoroutineScope.() -> Unit): Job {
        check(_isActive.value) { "Cannot launch task '$taskName' on closed AccountSession" }
        return scope.launch(CoroutineName(taskName), block = block)
    }

    /**
     * Stops all account-owned work and awaits completion before releasing [database] and
     * [diScopeCloser]. Every cleanup step is attempted even if an earlier step throws.
     *
     * Must not be awaited from inside a coroutine owned by this same [AccountSession].
     */
    internal suspend fun shutdown() {
        if (!closing.compareAndSet(false, true)) {
            val isSelf =
                currentCoroutineContext()[AccountSessionContextElement]?.sessionInstanceId == sessionInstanceId
            if (!isSelf) {
                withContext(NonCancellable) { sessionJob.join() }
            }
            return
        }

        val isSelf =
            currentCoroutineContext()[AccountSessionContextElement]?.sessionInstanceId == sessionInstanceId
        check(!isSelf) {
            "Account-owned coroutine must not directly await shutdown of its own AccountSession"
        }

        withContext(NonCancellable) {
            _isActive.value = false
            sessionJob.cancel(CancellationException("AccountSession $sessionInstanceId closed"))
            sessionJob.join()

            withContext(ioDispatcher) {
                var firstFailure: Throwable? = null
                try {
                    databaseCloser()
                } catch (t: Throwable) {
                    firstFailure = t
                    logger.logError(
                        LOG_TAG,
                        "AccountSession #$sessionInstanceId database close failed (${t::class.simpleName})"
                    )
                }

                try {
                    diScopeCloser?.close()
                } catch (t: Throwable) {
                    logger.logError(
                        LOG_TAG,
                        "AccountSession #$sessionInstanceId DI scope close failed (${t::class.simpleName})"
                    )
                    if (firstFailure == null) {
                        firstFailure = t
                    } else {
                        firstFailure.addSuppressed(t)
                    }
                }

                if (firstFailure != null) {
                    throw firstFailure
                }
            }
        }
    }

    private companion object {
        const val LOG_TAG = "ChorusRuntime"
    }
}
