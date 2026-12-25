package ee.schimke.ha.rc.cards

import de.infix.testBalloon.framework.core.testSuite
import java.util.Locale
import kotlin.test.assertEquals

val DecimalTextTest by testSuite {
  testFixture {
    object {
      fun restoreLocale() {
        Locale.setDefault(original)
      }
    }
  }
    .closeWith { restoreLocale() }
    .asContextForEach {
      test("uses a dot whatever the device locale") {
        Locale.setDefault(Locale.GERMANY)
        assertEquals("21.5", decimalText(21.5, 1))
        assertEquals("0.33", decimalText(1.0 / 3, 2))
      }

      test("whole numbers have no decimals") {
        assertEquals("21", decimalText(21.0, 1))
        assertEquals("-3", decimalText(-3.0, 2))
      }

      test("float temperatures round to their short form") {
        assertEquals("21.3", decimalText(21.3f.toDouble(), 1))
      }
    }
}

private val original = Locale.getDefault()
