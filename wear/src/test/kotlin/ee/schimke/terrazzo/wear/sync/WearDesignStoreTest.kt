package ee.schimke.terrazzo.wear.sync

import ee.schimke.terrazzo.wearsync.proto.WearDesignBlob
import ee.schimke.terrazzo.wearsync.proto.WearSlotDesign
import ee.schimke.terrazzo.wearsync.proto.WearSlotDesigns
import ee.schimke.terrazzo.wearsync.proto.WearSyncPaths
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/** Phone-selected designs survive out-of-order delivery and are removed on explicit deletion. */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [35])
class WearDesignStoreTest {
  private val store = WearOfflineStore(RuntimeEnvironment.getApplication())

  private fun blob(vararg bytes: Byte): WearDesignBlob {
    val sha =
      MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    return WearDesignBlob(sha, bytes)
  }

  @Test
  fun aDesignIsKeptOnlyWhenItHashesToItsName() {
    val good = blob(1, 2, 3)
    store.writeDesign(good)
    assertContentEquals(good.rc, store.readDesign(good.sha256))
    val forged = WearDesignBlob(blob(9).sha256, byteArrayOf(4, 5))
    store.writeDesign(forged)
    assertNull(store.readDesign(forged.sha256))
    assertNull(store.readDesign("../slots"))
  }

  @Test
  fun anOlderIndexCannotDeleteANewerBlobAndSignOutForgetsThemAll() {
    val small = blob(1)
    val large = blob(2)
    store.writeDesign(small)
    store.writeDesign(large)
    store.writeSlotDesigns(
      WearSlotDesigns(listOf(WearSlotDesign("pin", "small", small.sha256)), updatedAtMs = 1),
    )
    assertContentEquals(small.rc, store.readDesign(small.sha256))
    // Data Layer items arrive independently: this blob may belong to the NEXT index.
    assertContentEquals(large.rc, store.readDesign(large.sha256))
    assertEquals(small.sha256, store.readSlotDesigns()?.designs?.single()?.sha256)

    store.writeSlotDesigns(
      WearSlotDesigns(listOf(WearSlotDesign("pin", "large", large.sha256)), updatedAtMs = 2),
    )
    assertContentEquals(
      large.rc,
      WearOfflineStore(RuntimeEnvironment.getApplication()).readDesign(large.sha256),
    )
    store.forget(WearSyncPaths.designPath(small.sha256))
    assertNull(store.readDesign(small.sha256))
    store.forget(WearSyncPaths.SLOT_DESIGNS)
    assertNull(store.readSlotDesigns())
    assertNull(store.readDesign(small.sha256))
  }
}
