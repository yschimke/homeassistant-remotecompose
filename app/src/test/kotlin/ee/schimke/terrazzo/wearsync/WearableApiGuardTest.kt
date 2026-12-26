package ee.schimke.terrazzo.wearsync

import android.content.pm.PackageInfo
import android.content.pm.Signature
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Mirrors play-services-wearable's connect-time signature check on the China Wear OS companion,
 * which dereferences `PackageInfo.signatures` without a null check (Crashlytics: `zzkp.zzc`).
 */
val WearableApiGuardTest by testSuite {
  robolectricTestSuite<WearableApiGuardTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

internal class WearableApiGuardTestContent :
  RobolectricTestSuiteContent({
    test("absent companion is usable") {
      assertTrue(WearableApiGuard.isUsable(null as PackageInfo?))
    }

    test("signed companion is usable") {
      val info = PackageInfo().apply { signatures = arrayOf(Signature(byteArrayOf(1, 2, 3))) }
      assertTrue(WearableApiGuard.isUsable(info))
    }

    test("companion without signatures is not usable") {
      val info = PackageInfo().apply { signatures = null }
      assertFalse(WearableApiGuard.isUsable(info))
    }
  })
