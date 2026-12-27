@file:OptIn(ExperimentalCoroutinesApi::class)

package ee.schimke.terrazzo

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.terrazzo.core.session.ReconnectBackoff
import ee.schimke.terrazzo.core.session.SessionConnectionStatus
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent

private val QUIET = listOf(ConnectionStatus.Pending, ConnectionStatus.Connected)
private val OUTAGE =
  listOf(ConnectionStatus.Pending, ConnectionStatus.Connecting, ConnectionStatus.Failed)

val MobileConnectionStatusTest by testSuite {
  test("a slow start shows progress and then the problem") {
    testScope.run {
      val ui = Presentation(this)
      wait(CONNECTION_QUIET_MS - 1)
      assertEquals(ConnectionStatus.Pending, ui.seen.last())
      wait(1)
      assertEquals(ConnectionStatus.Connecting, ui.seen.last())
      wait(CONNECTION_ERROR_GRACE_MS - CONNECTION_QUIET_MS - 1)
      assertEquals(ConnectionStatus.Connecting, ui.seen.last())
      wait(1)
      assertEquals(OUTAGE, ui.seen)
      ui.connection.value = SessionConnectionStatus.Connected
      runCurrent()
      assertEquals(ConnectionStatus.Connected, ui.seen.last())
    }
  }

  test("a first attempt that fails goes unmentioned when the retry connects") {
    testScope.run {
      val ui = Presentation(this, SessionConnectionStatus.Connecting)
      wait(300)
      ui.connection.value = SessionConnectionStatus.Failed
      wait(ReconnectBackoff().next().inWholeMilliseconds)
      ui.connection.value = SessionConnectionStatus.Connecting
      wait(300)
      ui.connection.value = SessionConnectionStatus.Connected
      wait(60_000)
      assertEquals(QUIET, ui.seen)
    }
  }

  test("retry state changes do not extend the deadline") {
    testScope.run {
      val ui = Presentation(this, SessionConnectionStatus.Connecting)
      repeat(5) {
        wait(CONNECTION_ERROR_GRACE_MS / 10)
        ui.connection.value = SessionConnectionStatus.Failed
        wait(CONNECTION_ERROR_GRACE_MS / 10)
        ui.connection.value = SessionConnectionStatus.Connecting
      }
      wait(1)
      ui.connection.value = SessionConnectionStatus.Failed
      runCurrent()
      assertEquals(OUTAGE, ui.seen)
    }
  }

  test("leaving the screen cancels the deadline and coming back starts a new one") {
    testScope.run {
      val ui = Presentation(this)
      wait(CONNECTION_QUIET_MS - 1)
      ui.foreground.value = false
      wait(60_000)
      ui.foreground.value = true
      wait(CONNECTION_QUIET_MS - 1)
      assertTrue(ui.seen.all { it == ConnectionStatus.Pending }, "${ui.seen}")
      wait(1)
      assertEquals(ConnectionStatus.Connecting, ui.seen.last())
      ui.connection.value = SessionConnectionStatus.Connected
      runCurrent()
      assertEquals(ConnectionStatus.Connected, ui.seen.last())
    }
  }

  test("a connection that drops and comes back is quiet, and a later one gets its own deadline") {
    testScope.run {
      val ui = Presentation(this, SessionConnectionStatus.Connected)
      runCurrent()
      ui.connection.value = SessionConnectionStatus.Failed
      wait(CONNECTION_QUIET_MS - 1)
      ui.connection.value = SessionConnectionStatus.Connected
      runCurrent()
      assertEquals(listOf(ConnectionStatus.Connected) + QUIET, ui.seen)
      ui.connection.value = SessionConnectionStatus.Failed
      wait(CONNECTION_ERROR_GRACE_MS - 1)
      assertEquals(ConnectionStatus.Connecting, ui.seen.last())
      wait(1)
      assertEquals(ConnectionStatus.Failed, ui.seen.last())
    }
  }

  test("changing target cancels old timer and starts a new deadline") {
    testScope.run {
      val old = MutableStateFlow(SessionConnectionStatus.Failed)
      val new = MutableStateFlow(SessionConnectionStatus.Connecting)
      val target = MutableStateFlow(old)
      val foreground = MutableStateFlow(true)
      val seen = mutableListOf<ConnectionStatus>()
      backgroundScope.launch {
        target.collectLatest {
          mobileConnectionStatus(it, foreground).collect { status -> seen += status }
        }
      }
      wait(CONNECTION_QUIET_MS - 1)
      target.value = new
      runCurrent()
      old.value = SessionConnectionStatus.Connected
      wait(CONNECTION_QUIET_MS - 1)
      assertTrue(seen.all { it == ConnectionStatus.Pending }, "$seen")
      wait(1)
      assertEquals(ConnectionStatus.Connecting, seen.last())
      new.value = SessionConnectionStatus.Connected
      runCurrent()
      assertEquals(ConnectionStatus.Connected, seen.last())
    }
  }
}

/** Passes [millis], and runs what is due at the end of them too. */
private fun TestScope.wait(millis: Long) {
  runCurrent()
  advanceTimeBy(millis)
  runCurrent()
}

private class Presentation(
  scope: TestScope,
  initial: SessionConnectionStatus = SessionConnectionStatus.Disconnected,
) {
  val connection = MutableStateFlow(initial)
  val foreground = MutableStateFlow(true)
  val seen = mutableListOf<ConnectionStatus>()

  init {
    scope.backgroundScope.launch {
      mobileConnectionStatus(connection, foreground).collect { seen += it }
    }
  }
}
