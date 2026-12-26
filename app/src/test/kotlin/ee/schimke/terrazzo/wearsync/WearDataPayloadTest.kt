package ee.schimke.terrazzo.wearsync

import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.DataMap
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.terrazzo.wearsync.proto.INLINE_PROTO_LIMIT
import ee.schimke.terrazzo.wearsync.proto.WearDesignBlob
import ee.schimke.terrazzo.wearsync.proto.encodeProto
import ee.schimke.terrazzo.wearsync.proto.putProtoPayload
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

val WearDataPayloadTest by testSuite {
  robolectricTestSuite<WearDataPayloadTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

internal class WearDataPayloadTestContent :
  RobolectricTestSuiteContent({
    test("small settings stay inline and large selected designs use asset transfer") {
      val small = ByteArray(INLINE_PROTO_LIMIT) { 1 }
      val inline = DataMap().apply { putProtoPayload(small) }
      assertContentEquals(small, inline.getByteArray("proto"))
      assertNull(inline.getAsset("proto_asset"))
      val large = encodeProto(WearDesignBlob("hash", ByteArray(INLINE_PROTO_LIMIT + 1) { 2 }))
      val transferred = DataMap().apply { putProtoPayload(large) }
      assertNull(transferred.getByteArray("proto"))
      assertNotNull(transferred.getAsset("proto_asset"))
      assertEquals(Asset.createFromBytes(large), transferred.getAsset("proto_asset"))
    }
  })
