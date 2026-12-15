package ee.schimke.terrazzo.backup

import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.os.ParcelFileDescriptor
import android.util.Log
import ee.schimke.terrazzo.TerrazzoGraphProvider
import ee.schimke.terrazzo.core.auth.TokenVault
import ee.schimke.terrazzo.notify.PushRelay
import ee.schimke.terrazzo.notify.registerRestored
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Restores the sign-in as soon as the app's data is restored on a new phone, before the app is
 * first opened (the Restore Credentials guide's "Tier 1" background restoration:
 * https://developer.android.com/identity/sign-in/restore-credentials-implementation#tier-1-background-restoration),
 * then registers each restored instance for push, as the guide says, so notifications arrive before
 * then too ([registerRestored]).
 *
 * On Android 15 the restore always runs in restricted mode, with the base `Application` and so no
 * app graph (`PROPERTY_USE_RESTRICTED_BACKUP_MODE` takes effect from Android 16): the sign-in is
 * restored with a vault of the agent's own, and push is left to the app's first connection.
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
    // with a limit, as the guide says.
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
      val pushed =
        withTimeoutOrNull(PUSH_TIMEOUT_MS) {
          PushRelay.registerRestored(applicationContext, graph, restored)
        }
      if (pushed == null) Log.i(TAG, "Push registration left to the app's first connection")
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
    const val RESTORE_TIMEOUT_MS = 20_000L

    /** All the instances' push registration; the agent's whole run stays under a minute. */
    const val PUSH_TIMEOUT_MS = 30_000L
  }
}
