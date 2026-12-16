package ee.schimke.terrazzo.restore

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import ee.schimke.terrazzo.core.auth.RestoreKeyEscrow
import ee.schimke.terrazzo.core.auth.TokenVault
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Zero-tap sign-in restoration (issue #1595): the refresh tokens are escrowed in the restore key's
 * `largeBlob`, never in the app's backup, and come back from it on a new phone, so every instance
 * is signed in again with no taps.
 *
 * A new phone is reproduced by deleting what never leaves a device, the Keystore key and
 * `noBackupFilesDir`, and keeping the escrow (in memory here; in the app, Credential Manager's
 * restore key).
 */
@RunWith(AndroidJUnit4::class)
class RestoreKeyEscrowTest {

  private val context = ApplicationProvider.getApplicationContext<Context>()
  private val escrow = InMemoryEscrow()

  /** Whether the phone has a screen lock; a restored sign-in waits for one. */
  private var secure = true
  private val tokenVault = TokenVault(context, escrow) { secure }

  @Before
  fun setUp() {
    moveToNewPhone()
    // Not a restored phone: these tests restore only after moveToNewPhone.
    File(context.noBackupFilesDir, RESTORE_CHECKED_FILE).createNewFile()
  }

  @After
  fun tearDown(): Unit = runBlocking {
    tokenVault.clear(HOME)
    tokenVault.clear(CABIN)
  }

  @Test
  fun restoredPhoneRecoversEveryInstanceFromTheEscrow(): Unit = runBlocking {
    tokenVault.put(HOME, "home-refresh")
    tokenVault.put(CABIN, "cabin-refresh")
    tokenVault.putClientId(CABIN, "http://cabin.invalid:8123/")
    assertNotNull("Signing in escrows the tokens", escrow.payload)

    moveToNewPhone()

    // A fresh instance, as the restored app's first launch has.
    val restored = TokenVault(context, escrow) { secure }
    assertEquals("home-refresh", restored.get(HOME))
    assertEquals("cabin-refresh", restored.get(CABIN))
    assertEquals("http://cabin.invalid:8123/", restored.clientId(CABIN))
    assertEquals(1, escrow.recoveries)

    // Stored under this phone's Keystore; later reads don't ask again.
    assertEquals("home-refresh", TokenVault(context, escrow) { secure }.get(HOME))
    assertEquals(1, escrow.recoveries)
  }

  @Test
  fun theTokensAreNotInTheBackup(): Unit = runBlocking {
    tokenVault.put(HOME, "home-refresh")
    val backedUp = context.filesDir.walkTopDown().filter { it.isFile }.toList()
    for (file in backedUp) {
      assertFalse("$file holds a token", file.readBytes().decodeToString().contains("home-refresh"))
    }
    assertTrue(
      "The escrow holds the token, for Play services to back up",
      escrow.payload!!.decodeToString().contains("home-refresh"),
    )
  }

  @Test
  fun nothingEscrowedSignsInAgain(): Unit = runBlocking {
    tokenVault.put(HOME, "home-refresh")
    // An uninstall deletes the app's restore key.
    escrow.payload = null

    moveToNewPhone()

    val restored = TokenVault(context, escrow) { secure }
    assertNull(restored.get(HOME))
    restored.put(HOME, "home-again")
    assertEquals("home-again", restored.get(HOME))
  }

  @Test
  fun escrowUnavailableAsksAgainOnALaterRead(): Unit = runBlocking {
    tokenVault.put(HOME, "home-refresh")
    moveToNewPhone()

    escrow.unavailable = true
    assertNull(TokenVault(context, escrow) { secure }.get(HOME))

    escrow.unavailable = false
    assertEquals("home-refresh", TokenVault(context, escrow) { secure }.get(HOME))
  }

  @Test
  fun aSignInBeforeTheFirstReadKeepsTheRestoredInstances(): Unit = runBlocking {
    tokenVault.put(HOME, "home-refresh")
    moveToNewPhone()

    val restored = TokenVault(context, escrow) { secure }
    restored.put(CABIN, "cabin-refresh")
    assertEquals("home-refresh", restored.get(HOME))
    assertEquals("cabin-refresh", restored.get(CABIN))
    val escrowed = escrow.payload!!.decodeToString()
    assertTrue(escrowed, escrowed.contains("home-refresh") && escrowed.contains("cabin-refresh"))
  }

  @Test
  fun aSignInWhileTheEscrowCantBeReadDoesNotReplaceIt(): Unit = runBlocking {
    tokenVault.put(HOME, "home-refresh")
    moveToNewPhone()

    escrow.unavailable = true
    val restored = TokenVault(context, escrow) { secure }
    restored.put(CABIN, "cabin-refresh")
    val escrowed = escrow.payload!!.decodeToString()
    assertTrue("The old phone's escrow is kept", escrowed.contains("home-refresh"))
    assertFalse(escrowed.contains("cabin-refresh"))

    escrow.unavailable = false
    // A later signed-in read merges the restored instances, then escrows both.
    assertEquals("cabin-refresh", restored.get(CABIN))
    assertEquals("home-refresh", restored.get(HOME))
    val merged = escrow.payload!!.decodeToString()
    assertTrue(merged, merged.contains("home-refresh") && merged.contains("cabin-refresh"))
  }

  @Test
  fun aSignOutWhileTheEscrowCantBeReadStaysSignedOut(): Unit = runBlocking {
    tokenVault.put(HOME, "home-refresh")
    moveToNewPhone()

    escrow.unavailable = true
    val restored = TokenVault(context, escrow) { secure }
    restored.put(HOME, "home-new-refresh")
    // Signed out (forgetInstance) before the escrow could be read.
    restored.clear(HOME)

    escrow.unavailable = false
    assertNull("Reading the escrow doesn't undo the sign-out", restored.get(HOME))
    assertNull("Nor does a later launch", TokenVault(context, escrow) { secure }.get(HOME))
    assertNull("The escrow was cleared of it", escrow.payload)
  }

  @Test
  fun aFailedEscrowDeletionIsRetriedOnTheNextLaunch(): Unit = runBlocking {
    tokenVault.put(HOME, "home-refresh")
    escrow.failClears = true
    tokenVault.clear(HOME)
    assertNotNull("Credential Manager was unavailable at sign-out", escrow.payload)

    escrow.failClears = false
    // A later launch, signed out, so no signed-in read escrows anything.
    assertNull(TokenVault(context, escrow) { secure }.get(HOME))
    assertNull("The escrow was deleted", escrow.payload)
  }

  @Test
  fun withoutAScreenLockTheRestoredSignInWaitsForOne(): Unit = runBlocking {
    tokenVault.put(HOME, "home-refresh")
    moveToNewPhone()

    secure = false
    val restored = TokenVault(context, escrow) { secure }
    assertTrue("The agent restores nothing", restored.restore().isEmpty())
    assertNull(restored.get(HOME))
    assertEquals(0, escrow.recoveries)

    // Setup set a screen lock after restoring the app.
    secure = true
    assertEquals("home-refresh", restored.get(HOME))
  }

  @Test
  fun signingInWithoutAScreenLockLeavesTheRestoredSignInOut(): Unit = runBlocking {
    tokenVault.put(HOME, "home-refresh")
    moveToNewPhone()

    secure = false
    val restored = TokenVault(context, escrow) { secure }
    restored.put(CABIN, "cabin-refresh")
    val escrowed = escrow.payload!!.decodeToString()
    assertTrue(escrowed.contains("cabin-refresh"))
    assertFalse("The old phone's instances aren't merged in", escrowed.contains("home-refresh"))

    secure = true
    assertNull("A later screen lock doesn't bring them back", restored.get(HOME))
  }

  @Test
  fun aSignOutCancelledWhileDeletingTheEscrowIsRetried(): Unit = runBlocking {
    tokenVault.put(HOME, "home-refresh")
    escrow.cancelClears = true
    runCatching { tokenVault.clear(HOME) }
    assertNotNull(escrow.payload)

    escrow.cancelClears = false
    assertNull(TokenVault(context, escrow) { secure }.get(HOME))
    assertNull("The escrow was deleted on the next launch", escrow.payload)
  }

  @Test
  fun aFailedEscrowIsRetriedOnTheNextSignedInRead(): Unit = runBlocking {
    escrow.failStores = true
    tokenVault.put(HOME, "home-refresh")
    assertNull("Credential Manager was unavailable at sign-in", escrow.payload)

    escrow.failStores = false
    // A later launch, signed in without a new sign-in or a rotated token.
    assertEquals("home-refresh", TokenVault(context, escrow) { secure }.get(HOME))
    assertNotNull("The signed-in read escrowed the tokens", escrow.payload)

    moveToNewPhone()
    assertEquals("home-refresh", TokenVault(context, escrow) { secure }.get(HOME))
  }

  @Test
  fun signingOutRewritesTheEscrowThenClearsIt(): Unit = runBlocking {
    tokenVault.put(HOME, "home-refresh")
    tokenVault.put(CABIN, "cabin-refresh")

    tokenVault.clear(HOME)
    val escrowed = escrow.payload!!.decodeToString()
    assertFalse("A signed-out instance isn't restored", escrowed.contains("home-refresh"))
    assertTrue("Still signed in to the cabin", escrowed.contains("cabin-refresh"))
    tokenVault.clear(CABIN)
    assertNull("A signed-out user isn't signed back in by a restore", escrow.payload)
  }

  @Test
  fun theDataKeyVaultMigratesAndIsEscrowedAnew(): Unit = runBlocking {
    writeDataKeyVault(HOME to "home-refresh")

    // An updated app's first read.
    val updated = TokenVault(context, escrow) { secure }
    assertEquals("home-refresh", updated.get(HOME))
    assertFalse("The backed-up vault is gone", File(context.filesDir, DEK_VAULT_FILE).exists())
    assertFalse(File(context.noBackupFilesDir, DEK_FILE).exists())
    assertTrue(escrow.payload!!.decodeToString().contains("home-refresh"))
    assertEquals("An updated install isn't a restored phone", 0, escrow.recoveries)
  }

  @Test
  fun aRestoredDataKeyVaultWithoutItsKeySignsInAgain(): Unit = runBlocking {
    // A backup from before the update, restored on a new phone: the vault without its data key.
    writeDataKeyVault(HOME to "home-refresh")
    File(context.noBackupFilesDir, DEK_FILE).delete()
    File(context.noBackupFilesDir, RESTORE_CHECKED_FILE).delete()

    assertNull(TokenVault(context, escrow) { secure }.get(HOME))
    assertFalse(File(context.filesDir, DEK_VAULT_FILE).exists())
  }

  private fun moveToNewPhone() {
    KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(KEY_ALIAS)
    for (name in NO_BACKUP_FILES) File(context.noBackupFilesDir, name).delete()
    File(context.filesDir, DEK_VAULT_FILE).delete()
  }

  /** The vault as the previous release wrote it: tokens under a data key the Keystore wraps. */
  private fun writeDataKeyVault(vararg tokens: Pair<String, String>) {
    val random = SecureRandom()
    val dataKey = SecretKeySpec(ByteArray(32).also(random::nextBytes), "AES")
    val entries =
      tokens.joinToString(",") { (instanceId, token) ->
        val (iv, ciphertext) = encrypt(dataKey, instanceId, token.toByteArray())
        "\"$instanceId\":{\"ciphertext\":\"${ciphertext.b64()}\",\"iv\":\"${iv.b64()}\"}"
      }
    File(context.filesDir, DEK_VAULT_FILE).writeText("{\"entries\":{$entries}}")
    val (iv, wrapped) = encrypt(keystoreKey(), null, dataKey.encoded)
    File(context.noBackupFilesDir, DEK_FILE)
      .writeText("{\"iv\":\"${iv.b64()}\",\"ciphertext\":\"${wrapped.b64()}\"}")
  }

  private fun encrypt(
    key: SecretKey,
    aad: String?,
    plaintext: ByteArray,
  ): Pair<ByteArray, ByteArray> {
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    if (key is SecretKeySpec) {
      cipher.init(
        Cipher.ENCRYPT_MODE,
        key,
        GCMParameterSpec(128, ByteArray(12).also(SecureRandom()::nextBytes)),
      )
    } else {
      cipher.init(Cipher.ENCRYPT_MODE, key)
    }
    aad?.let { cipher.updateAAD(it.toByteArray()) }
    val ciphertext = cipher.doFinal(plaintext)
    return cipher.iv to ciphertext
  }

  private fun keystoreKey(): SecretKey {
    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
    generator.init(
      KeyGenParameterSpec.Builder(
          KEY_ALIAS,
          KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256)
        .build(),
    )
    return generator.generateKey()
  }

  private fun ByteArray.b64(): String = Base64.encodeToString(this, Base64.NO_WRAP)

  private class InMemoryEscrow : RestoreKeyEscrow {
    var payload: ByteArray? = null
    var unavailable = false
    var failStores = false
    var failClears = false
    var cancelClears = false
    var recoveries = 0

    override suspend fun store(payload: ByteArray): Boolean {
      if (failStores) return false
      this.payload = payload.copyOf()
      return true
    }

    override suspend fun recover(): RestoreKeyEscrow.Recovery {
      recoveries++
      if (unavailable) return RestoreKeyEscrow.Recovery.Unavailable
      return payload?.let { RestoreKeyEscrow.Recovery.Found(it.copyOf()) }
        ?: RestoreKeyEscrow.Recovery.None
    }

    override suspend fun clear(): Boolean {
      if (failClears) return false
      if (cancelClears) throw kotlinx.coroutines.CancellationException("sign-out's scope ended")
      payload = null
      return true
    }
  }

  private companion object {
    const val HOME = "http://home.invalid:8123"
    const val CABIN = "http://cabin.invalid:8123"

    // TokenVault's private names; renaming one makes moveToNewPhone keep it, and these fail.
    const val KEY_ALIAS = "terrazzo-token-vault-v1"
    const val RESTORE_CHECKED_FILE = "terrazzo_tokens.restore_checked"
    val NO_BACKUP_FILES =
      listOf(
        "terrazzo_tokens.json",
        "terrazzo_tokens.escrowed",
        "terrazzo_tokens.escrow_clear_pending",
        RESTORE_CHECKED_FILE,
        "terrazzo_vault_dek.json",
        "terrazzo_vault_dek.escrowed",
      )

    // The previous release's data-key vault, which an update migrates.
    const val DEK_VAULT_FILE = "terrazzo_token_vault_backup.json"
    const val DEK_FILE = "terrazzo_vault_dek.json"
  }
}
