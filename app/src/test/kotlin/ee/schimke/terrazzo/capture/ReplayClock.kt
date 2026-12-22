package ee.schimke.terrazzo.capture

import ee.schimke.ha.rc.HaClock
import ee.schimke.ha.rc.SystemHaClock
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/**
 * Makes the app's [SystemHaClock] tell the session's time while [at] runs. A widget is built with
 * that clock everywhere, so its date line and time zones are the recorded phone's. The time a
 * launcher's player ticks by itself is still this machine's.
 */
@Implements(SystemHaClock::class)
class ReplayClock {
  @Implementation fun now(): Instant = told?.now() ?: Clock.System.now()

  @Implementation fun zone(): TimeZone = told?.zone() ?: TimeZone.currentSystemDefault()

  companion object {
    private var told: HaClock? = null

    fun <T> at(clock: HaClock, block: () -> T): T {
      told = clock
      return try {
        block()
      } finally {
        told = null
      }
    }
  }
}
