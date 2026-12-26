package ee.schimke.terrazzo.desktop

import com.github.javakeyring.BackendNotSupportedException
import com.github.javakeyring.Keyring
import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

val KeyringDesktopCredentialStoreTest by testSuite {
  test(
    "a computer without a credential store has no saved sign-in, and still refuses to save one",
  ) {
    // Only where there is none, as on a CI machine: a developer's own store is left alone.
    val missing =
      try {
        Keyring.create().close()
        false
      } catch (_: BackendNotSupportedException) {
        true
      }
    if (missing) {
      val store = KeyringDesktopCredentialStore()
      assertNull(store.read())
      assertFailsWith<BackendNotSupportedException> {
        store.write(DesktopSavedSignIn("https://ha.test", "refresh"))
      }
    }
  }
}
