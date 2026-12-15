package ee.schimke.terrazzo.backup

import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.os.ParcelFileDescriptor
import android.util.Log
import ee.schimke.terrazzo.TerrazzoGraphProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Restores the sign-in as soon as the app's data is restored on a new phone, before the app is
 * first opened (the Restore Credentials guide's "Tier 1" background restoration:
 * https://developer.android.com/identity/sign-in/restore-credentials-implementation#tier-1-background-restoration).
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
    val restored =
      runBlocking(Dispatchers.IO) {
        withTimeoutOrNull(RESTORE_TIMEOUT_MS) {
          runCatching { (applicationContext as TerrazzoGraphProvider).graph.tokenVault.restore() }
            .onFailure { Log.w(TAG, "Can't restore the sign-in after the app's data", it) }
            .getOrNull()
        }
      }
    Log.i(TAG, "Sign-in restore after the app's data: $restored")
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
  }
}
