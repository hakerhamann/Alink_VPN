package io.nekohasekai.sagernet.update

import android.content.Context
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkerParameters
import androidx.work.multiprocess.RemoteCoroutineWorker
import androidx.work.multiprocess.RemoteListenableWorker
import androidx.work.multiprocess.RemoteWorkManager
import androidx.work.multiprocess.RemoteWorkerService
import com.google.common.util.concurrent.ListenableFuture
import io.nekohasekai.sagernet.BuildConfig
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** The Android-only background update check (updateCheckAuto): a notification when a newer release exists. */
object UpdateScheduler {

    private const val WORK_NAME = "UpdateCheck"

    /**
     * Update the existing schedule in place so upgrades adopt the new interval. [enabled]
     * overrides updateCheckAuto from a change listener, which runs before the new value is stored.
     */
    fun schedule(enabled: Boolean? = null, restart: Boolean = false) {
        runOnDefaultDispatcher {
            val workManager = RemoteWorkManager.getInstance(app)
            try {
                if (!BuildConfig.IN_APP_UPDATER || !(enabled ?: DataStore.updateCheckAuto)) {
                    UpdateNotifications.cancelAvailable(app)
                    workManager.cancelUniqueWork(WORK_NAME).await()
                    return@runOnDefaultDispatcher
                }
                val request = PeriodicWorkRequest.Builder(CheckTask::class.java, 1, TimeUnit.HOURS)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .setInputData(
                        // Runs in the :bg process like the other workers.
                        Data.Builder()
                            .putString(RemoteListenableWorker.ARGUMENT_PACKAGE_NAME, app.packageName)
                            .putString(RemoteListenableWorker.ARGUMENT_CLASS_NAME, RemoteWorkerService::class.java.name)
                            .build()
                    )
                    .build()
                val policy = when {
                    restart -> ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE
                    else -> ExistingPeriodicWorkPolicy.UPDATE
                }
                workManager.enqueueUniquePeriodicWork(WORK_NAME, policy, request).await()
            } catch (e: Throwable) {
                Logs.w("UpdateScheduler: scheduling failed", e)
            }
        }
    }

    private suspend fun <T> ListenableFuture<T>.await(): T = suspendCancellableCoroutine { cont ->
        addListener({
            try {
                cont.resume(get())
            } catch (e: Throwable) {
                cont.resumeWithException(e)
            }
        }, { it.run() })
    }

    class CheckTask(appContext: Context, params: WorkerParameters) : RemoteCoroutineWorker(appContext, params) {
        override suspend fun doRemoteWork(): Result {
            if (!BuildConfig.IN_APP_UPDATER || !DataStore.updateCheckAuto) return Result.success()
            val result = withContext(Dispatchers.IO) { UpdateChecker.check(applicationContext) }
            if (result is UpdateChecker.Result.UpToDate) {
                UpdateNotifications.cancelAvailable(applicationContext)
                withContext(Dispatchers.IO) { UpdateDownload.clearReady(applicationContext) }
            }
            if (result is UpdateChecker.Result.Available) {
                val offer = result.offer
                if (!DataStore.updateCheckAuto || offer.versionCode == DataStore.updateSkippedVersionCode) {
                    return Result.success()
                }
                // Announce a verified offer even if the subsequent download times out.
                UpdateNotifications.available(applicationContext, offer, ready = false)
                var ready = false
                if (DataStore.alinkUpdatePrefetch && offer.installable) {
                    try {
                        withContext(Dispatchers.IO) { UpdateDownload.prepare(applicationContext, offer) }
                        ready = true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        if (runAttemptCount < 2) return Result.retry()
                    }
                }
                if (ready && DataStore.updateCheckAuto && offer.versionCode != DataStore.updateSkippedVersionCode) {
                    UpdateNotifications.available(applicationContext, offer, ready)
                }
            }
            return Result.success()
        }
    }
}
