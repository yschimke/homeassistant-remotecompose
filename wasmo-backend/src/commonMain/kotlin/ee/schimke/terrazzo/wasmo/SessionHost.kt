package ee.schimke.terrazzo.wasmo

import wit.wasmo.http.v0_1_0.HttpService

/**
 * What keeping a Home Assistant sign-in needs that Wasmo doesn't offer apps yet. Everything else
 * here uses only Wasmo's own interfaces, so on a host without this, settings still work and
 * `haSession` is reported as unavailable.
 */
interface SessionHost {
  /**
   * Bounded HTTPS that follows no redirect and reaches public Internet addresses only. The owner
   * types the Home Assistant address, so the host's ordinary HTTP service would let it point the
   * server at its own network.
   */
  val publicHttps: HttpService

  /** This install's root URL from the host's own configuration, never from a request header. */
  val applicationUrl: String

  val vault: Vault
}

/** Authenticated encryption with keys that the app never sees. */
interface Vault {
  /** Encrypts [value] so that only [open] with the same [context] can read it. */
  fun seal(context: String, value: String): String

  /** Reads what [seal] returned, or throws if it was altered or sealed for another context. */
  fun open(context: String, sealed: String): String

  /** False once the host has moved to a newer key, when [sealed] should be sealed again. */
  fun isCurrent(sealed: String): Boolean
}
