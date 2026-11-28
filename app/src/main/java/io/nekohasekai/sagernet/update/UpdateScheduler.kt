package io.nekohasekai.sagernet.update

import android.content.Context
import android.net.ConnectivityManager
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

/** The Android-only daily update check (updateCheckAuto): a notification when a newer release exists. */
object UpdateScheduler {

    private const val WORK_NAME = "UpdateCheck"

    /**
     * (Re)schedules or cancels the daily check; [keepExisting] (app start) leaves a scheduled check alone. [enabled]
     * overrides updateCheckAuto from a change listener, which runs before the new value is stored.
     */
    fun schedule(keepExisting: Boolean = false, enabled: Boolean? = null, restart: Boolean = false) {
        runOnDefaultDispatcher {
            val workManager = RemoteWorkManager.getInstance(app)
            try {
                if (!BuildConfig.IN_APP_UPDATER || !(enabled ?: DataStore.updateCheckAuto)) {
                    workManager.cancelUniqueWork(WORK_NAME).await()
                    return@runOnDefaultDispatcher
                }
                val network = if (DataStore.alinkUpdatePrefetch) NetworkType.UNMETERED else NetworkType.CONNECTED
                val request = PeriodicWorkRequest.Builder(CheckTask::class.java, 1, TimeUnit.DAYS)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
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
                    keepExisting -> ExistingPeriodicWorkPolicy.KEEP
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
            if (result is UpdateChecker.Result.Available) {
                val offer = result.offer
                if (!DataStore.updateCheckAuto || offer.versionCode == DataStore.updateSkippedVersionCode) {
                    return Result.success()
                }
                val connectivity = applicationContext.getSystemService(ConnectivityManager::class.java)
                if (DataStore.alinkUpdatePrefetch && offer.installable && connectivity?.isActiveNetworkMetered == false) {
                    try {
                        withContext(Dispatchers.IO) { UpdateDownload.prepare(applicationContext, offer) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // A manual attempt remains available after storage, network, or verification errors.
                    }
                }
                if (DataStore.updateCheckAuto) UpdateNotifications.available(applicationContext, offer)
            }
            return Result.success()
        }
    }
}
