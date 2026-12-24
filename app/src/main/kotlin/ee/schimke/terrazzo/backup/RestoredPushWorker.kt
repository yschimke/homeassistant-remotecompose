package ee.schimke.terrazzo.backup

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.Operation
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.binding
import ee.schimke.terrazzo.core.di.AppScope
import ee.schimke.terrazzo.di.AssistedWorkerFactory
import ee.schimke.terrazzo.di.WorkerKey
import ee.schimke.terrazzo.notify.PushRelay
import ee.schimke.terrazzo.notify.registerRestored
import ee.schimke.terrazzo.terrazzoGraph

/**
 * Registers the instances whose sign-in [TerrazzoBackupAgent] restored for push
 * ([registerRestored]), the Restore Credentials guide's push step.
 *
 * It runs here rather than in the agent because the agent's `onRestoreFinished` holds up the
 * restore: Android waits for it (and gives up on it after about 30 s), and the app can't be opened
 * until it returns. Connecting to each Home Assistant and registering `mobile_app` takes as long as
 * the network and the servers take, so the agent only queues this and returns. Expedited, with a
 * network constraint, so it runs straight after the restore when it can, and when the phone gets a
 * connection when it can't. Best effort: the app's first connection registers too.
 */
@AssistedInject
class RestoredPushWorker(
  @Assisted context: Context,
  @Assisted params: WorkerParameters,
) : CoroutineWorker(context, params) {

  override suspend fun doWork(): Result {
    val instances = inputData.getNullableStringArray(INSTANCES)?.filterNotNull()?.toSet().orEmpty()
    if (instances.isEmpty()) return Result.success()
    PushRelay.registerRestored(applicationContext, applicationContext.terrazzoGraph(), instances)
    return Result.success()
  }

  @AssistedFactory
  @ContributesIntoMap(
    AppScope::class,
    binding<AssistedWorkerFactory>(),
  )
  @WorkerKey(RestoredPushWorker::class)
  fun interface Factory : AssistedWorkerFactory {
    override fun create(context: Context, params: WorkerParameters): RestoredPushWorker
  }

  companion object {
    private const val WORK_NAME = "terrazzo.restore.push"
    private const val INSTANCES = "instances"

    /**
     * Queues the registration. The [Operation] completes once WorkManager has saved the job; the
     * agent waits for that, since Android may end the process when the agent returns.
     */
    fun enqueue(context: Context, instances: Set<String>): Operation {
      val request =
        OneTimeWorkRequestBuilder<RestoredPushWorker>()
          .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
          .setConstraints(
            Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build(),
          )
          .setInputData(workDataOf(INSTANCES to instances.toTypedArray()))
          .build()
      return WorkManager.getInstance(context)
        .enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }
  }
}
