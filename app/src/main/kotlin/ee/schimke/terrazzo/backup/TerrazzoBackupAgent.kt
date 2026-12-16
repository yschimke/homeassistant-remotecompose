package ee.schimke.terrazzo.backup

import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.work.await
import ee.schimke.terrazzo.TerrazzoGraphProvider
import ee.schimke.terrazzo.core.auth.TokenVault
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Restores the sign-in as soon as the app's data is restored on a new phone, before the app is
 * first opened (the Restore Credentials guide's "Tier 1" background restoration:
 * https://developer.android.com/identity/sign-in/restore-credentials-implementation#tier-1-background-restoration),
 * then queues push registration for each restored instance, as the guide says, so notifications
 * arrive before then too ([RestoredPushWorker]).
 *
 * The agent keeps its own work short, because the restore waits for it. `onRestoreFinished` is
 * synchronous: Android holds the restore session (and, during setup, the restores queued behind it)
 * until it returns, the app can't be opened while it runs, and after about 30 s Android gives up on
 * the agent and may end the process. So the sign-in gets [RESTORE_TIMEOUT_MS], one Credential
 * Manager read that normally takes a second or two, and the network work, connecting to each Home
 * Assistant and registering `mobile_app`, goes to an expedited WorkManager job instead of running
 * here; the agent waits only until WorkManager has saved that job. Before this agent there was no
 * restore-time work at all; the first launch is unchanged.
 *
 * On Android 15 the restore always runs in restricted mode, with the base `Application` and so no
 * app graph (`PROPERTY_USE_RESTRICTED_BACKUP_MODE` takes effect from Android 16): the sign-in is
 * restored with a vault of the agent's own, and push is left to the app's first connection (the
 * base `Application` doesn't configure WorkManager).
 *
 * Backups stay Auto Backup's (`android:fullBackupOnly`, with `data_extraction_rules.xml`): this
 * agent backs nothing up itself. If it doesn't finish (Play services slow, or the process killed),
 * the first read of a token restores instead ([ee.schimke.terrazzo.core.auth.TokenVault.get]), the
 * guide's "Tier 2".
 */
class TerrazzoBackupAgent : BackupAgent() {

  override fun onRestoreFinished() {
    super.onRestoreFinished()
    // onRestoreFinished is synchronous, and Android may end the process when it returns: block,
    // with a short limit (see the class comment), as the guide says.
    runBlocking(Dispatchers.IO) {
      val graph = (applicationContext as? TerrazzoGraphProvider)?.graph
      val restored =
        withTimeoutOrNull(RESTORE_TIMEOUT_MS) {
          runCatching { (graph?.tokenVault ?: TokenVault(applicationContext)).restore() }
            .onFailure { Log.w(TAG, "Can't restore the sign-in after the app's data", it) }
            .getOrNull()
        }
      Log.i(TAG, "Sign-in restored after the app's data: ${restored?.size ?: "timed out"}")
      if (restored.isNullOrEmpty()) return@runBlocking
      if (graph == null) {
        Log.i(TAG, "Restricted restore: push registration left to the app's first connection")
        return@runBlocking
      }
      // Wait for WorkManager to save the job, not for the job: enqueueing is asynchronous, and
      // Android may end the process as soon as this returns (killAfterRestore).
      val queued =
        try {
          withTimeoutOrNull(ENQUEUE_TIMEOUT_MS) {
            RestoredPushWorker.enqueue(applicationContext, restored).await()
          }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Log.w(TAG, "Can't queue push registration", e)
          null
        }
      if (queued == null) Log.i(TAG, "Push registration left to the app's first connection")
    }
  }

  // Key/value backup isn't used; Auto Backup takes the files (android:fullBackupOnly).
  override fun onBackup(
    oldState: ParcelFileDescriptor?,
    data: BackupDataOutput?,
    newState: ParcelFileDescriptor?,
  ) {}

  override fun onRestore(
    data: BackupDataInput?,
    appVersionCode: Int,
    newState: ParcelFileDescriptor?,
  ) {}

  private companion object {
    const val TAG = "TerrazzoBackupAgent"
    /**
     * Well inside Android's ~30 s limit for `onRestoreFinished`; past it the first read of a token
     * restores instead.
     */
    const val RESTORE_TIMEOUT_MS = 10_000L

    /** Saving the push job to WorkManager's database: normally milliseconds. */
    const val ENQUEUE_TIMEOUT_MS = 5_000L
  }
}
