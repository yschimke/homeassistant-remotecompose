package ee.schimke.terrazzo.core.di

import ee.schimke.terrazzo.core.session.DemoHaSession
import ee.schimke.terrazzo.core.session.HaSession

/**
 * Demo mode over a loopback Home Assistant (`DemoHaServer`), in builds that carry one: the
 * benchmark build binds it, so its calibrations see the socket, JSON parsing and picture downloads
 * a real server costs. Shipped builds bind nothing and use [InProcess].
 */
interface DemoNetwork {
  /** The running server's address, or null before a demo session has started it. */
  val url: String?

  /** A demo session that reads the demo data through the server. */
  fun createSession(): HaSession

  /** Demo mode with no server: everything read in process. */
  object InProcess : DemoNetwork {
    override val url: String? = null

    override fun createSession(): HaSession = DemoHaSession()
  }
}
