package ee.schimke.terrazzo.widget

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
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
import ee.schimke.terrazzo.core.logs.referencedEntities
import ee.schimke.terrazzo.core.session.DemoData
import ee.schimke.terrazzo.core.widget.WidgetStore
import ee.schimke.terrazzo.di.AssistedWorkerFactory
import ee.schimke.terrazzo.di.WorkerKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException

/**
 * Refreshes one launcher widget of a live camera because it was tapped
 * (`docs/architecture/live-cameras.md`): current states, and a new frame of its cameras. A job
 * rather than the tap's broadcast, whose 10 s don't cover signing in and connecting to a camera.
 * With no network it fails at once and the widget keeps its last frame and time, so it isn't left
 * saying it is updating.
 */
@AssistedInject
class WidgetFrameWorker(
  @Assisted context: Context,
  @Assisted params: WorkerParameters,
  private val widgetStore: WidgetStore,
) : CoroutineWorker(context, params) {

  override suspend fun doWork(): Result {
    val widgetId = inputData.getInt(KEY_WIDGET_ID, 0)
    val entry = widgetStore.get(widgetId) ?: return Result.success()
    if (DemoData.isDemo(entry.baseUrl)) return Result.success()
    WidgetCameraFrames.updating(widgetId, true)
    WidgetActionRunner.redraw(applicationContext, widgetId)
    try {
      WidgetActionRunner.withSession(applicationContext, entry.baseUrl, TIMEOUT_MS) { session ->
        val cameras = WidgetCameraFrames.sampleNow(applicationContext, session, entry.card)
        val snapshot = session.liveStates.value ?: session.loadSnapshot()
        WidgetCameraFrames.updating(widgetId, false)
        LiveWidgetUpdates.redraw(
          applicationContext,
          entry.baseUrl,
          snapshot,
          // Another widget of the same camera has the new frame too.
          referencedEntities(entry.card) + cameras,
        )
      }
    } catch (timedOut: TimeoutCancellationException) {
      Log.w(TAG, "Timed out refreshing widget $widgetId", timedOut)
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (failure: Exception) {
      Log.w(TAG, "Couldn't refresh widget $widgetId", failure)
    } finally {
      if (WidgetCameraFrames.updating(widgetId, false)) {
        WidgetActionRunner.redraw(applicationContext, widgetId)
      }
    }
    return Result.success()
  }

  @AssistedFactory
  @ContributesIntoMap(
    AppScope::class,
    binding<AssistedWorkerFactory>(),
  )
  @WorkerKey(WidgetFrameWorker::class)
  fun interface Factory : AssistedWorkerFactory {
    override fun create(context: Context, params: WorkerParameters): WidgetFrameWorker
  }

  companion object {
    private const val TAG = "WidgetFrameWorker"
    internal const val KEY_WIDGET_ID = "terrazzo.widgetId"

    /** Signing in and connecting, then the camera's own 15 s. */
    private const val TIMEOUT_MS = 35_000L

    internal fun workName(widgetId: Int): String = "terrazzo.widgetFrame.$widgetId"

    /** Refreshes [widgetId]; taps while it is refreshing change nothing. */
    fun enqueue(context: Context, widgetId: Int) {
      WorkManager.getInstance(context)
        .enqueueUniqueWork(
          workName(widgetId),
          ExistingWorkPolicy.KEEP,
          OneTimeWorkRequestBuilder<WidgetFrameWorker>()
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setInputData(workDataOf(KEY_WIDGET_ID to widgetId))
            .build(),
        )
    }
  }
}
