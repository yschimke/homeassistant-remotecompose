package ee.schimke.terrazzo.tv.signin

import ee.schimke.terrazzo.discovery.HaInstance
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.cio.CIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.header
import io.ktor.server.response.respondRedirect
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import java.net.Inet4Address
import java.net.NetworkInterface

/** Serves [Pairing]'s pages on the home network, on a port the system picks. */
class PairingServer(private val pairing: Pairing) {
  private var server: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? =
    null

  /** Starts serving; the page's origin, or null when the TV is on no network a phone can reach. */
  suspend fun start(): String? {
    val address = lanAddress() ?: return null
    val started =
      embeddedServer(CIO, port = 0) { pairingRoutes(pairing) { origin } }.also { server = it }
    started.startSuspend(wait = false)
    return "http://$address:${started.engine.resolvedConnectors().first().port}"
      .also { origin = it }
  }

  @Volatile private var origin = ""

  /** Stops, letting an answer on its way (the last page) reach the phone. */
  suspend fun stop() {
    server?.stopSuspend(gracePeriodMillis = 1_000, timeoutMillis = 2_000)
    server = null
  }
}

/** The pairing pages; [origin] is where a phone reaches them. */
internal fun Application.pairingRoutes(pairing: Pairing, origin: () -> String) {
  routing {
    get("/") { call.answer(pairing.open(call.request.queryParameters["code"])) }
    get("/start") {
      val query = call.request.queryParameters
      call.answer(pairing.start(query["code"], query["home"], origin()))
    }
    get("/callback") {
      val query = call.request.queryParameters
      call.answer(pairing.callback(query["state"], query["code"]))
    }
  }
}

private suspend fun ApplicationCall.answer(answer: PairingAnswer) {
  // The address holds the TV's code: neither kept by a cache nor told to the next site.
  response.header(HttpHeaders.CacheControl, "no-store")
  response.header("Referrer-Policy", "no-referrer")
  if (answer is PairingAnswer.SignIn) {
    respondRedirect(answer.url)
    return
  }
  response.header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'")
  response.header("X-Frame-Options", "DENY")
  respondText(
    pairingPage(answer),
    ContentType.Text.Html,
    if (answer is PairingAnswer.AskCode && answer.wrong) HttpStatusCode.Forbidden
    else HttpStatusCode.OK,
  )
}

/** The TV's own address on the home network, preferring wired and Wi-Fi over anything virtual. */
internal fun lanAddress(): String? = runCatching {
  NetworkInterface.getNetworkInterfaces()
    .asSequence()
    .filter { it.isUp && !it.isLoopback && !it.isPointToPoint }
    .sortedBy { if (it.name.startsWith("eth") || it.name.startsWith("wlan")) 0 else 1 }
    .flatMap { it.inetAddresses.asSequence() }
    .filter { it is Inet4Address && !it.isLoopbackAddress && !it.isLinkLocalAddress }
    // A home's own range before anything else an interface happens to have.
    .sortedBy { if (it.isSiteLocalAddress) 0 else 1 }
    .firstOrNull()
    ?.hostAddress
}
  .getOrNull()

/** [answer] as the page a phone shows: plain HTML, nothing to load and no script. */
internal fun pairingPage(answer: PairingAnswer): String {
  val body =
    when (answer) {
      is PairingAnswer.AskCode ->
        """
        <h1>Enter the code on your TV</h1>
        ${if (answer.wrong) problem("That isn't the code on the TV now.") else ""}
        <form action="/" method="get">
          <input name="code" inputmode="numeric" autocomplete="off" autofocus aria-label="Code">
          <button>Continue</button>
        </form>
        """
      is PairingAnswer.Choose ->
        """
        <h1>Connect your TV</h1>
        <p>You sign in on your Home Assistant's own page. The TV never sees your password.</p>
        ${answer.problem?.let(::problem).orEmpty()}
        ${answer.homes.joinToString("") { homeButton(it, answer.code) }}
        <form action="/start" method="get">
          <input type="hidden" name="code" value="${answer.code.escaped()}">
          <label for="home">${if (answer.homes.isEmpty()) "Your Home Assistant's address"
            else "Or enter its address"}</label>
          <input id="home" name="home" type="text" inputmode="url" autocapitalize="off"
            autocorrect="off" spellcheck="false" placeholder="http://homeassistant.local:8123"
            value="${answer.typed.escaped()}">
          <button>Sign in</button>
        </form>
        """
      PairingAnswer.Done ->
        """
        <h1>Your TV is connected</h1>
        <p>Your dashboards are on the TV now. You can close this page.</p>
        """
      is PairingAnswer.SignIn -> ""
    }
  return """
    <!doctype html>
    <html lang="en">
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>Terrazzo on your TV</title>
    <style>
      :root { color-scheme: light dark; }
      body { font: 17px/1.5 system-ui, sans-serif; max-width: 26rem; margin: 0 auto; padding: 2rem 1.25rem; }
      h1 { font-size: 1.6rem; line-height: 1.2; }
      form { margin: 1rem 0; }
      label { display: block; margin-bottom: .4rem; }
      input, button { font: inherit; box-sizing: border-box; width: 100%; padding: .8rem 1rem; border-radius: .8rem; border: 1px solid #8888; }
      button { margin-top: .6rem; border: 0; background: #00695c; color: #fff; font-weight: 600; text-align: left; }
      small { display: block; font-weight: 400; opacity: .85; overflow-wrap: anywhere; }
      .problem { border-left: 4px solid #c62828; padding: .2rem 0 .2rem .8rem; }
    </style>
    <main>$body</main>
    </html>
    """
    .trimIndent()
}

private fun homeButton(home: HaInstance, code: String): String =
  """
  <form action="/start" method="get">
    <input type="hidden" name="code" value="${code.escaped()}">
    <input type="hidden" name="home" value="${home.baseUrl.escaped()}">
    <button>${home.name.escaped()}<small>${home.baseUrl.escaped()}</small></button>
  </form>
  """

private fun problem(text: String): String =
  """<p class="problem" role="alert">${text.escaped()}</p>"""

private fun String.escaped(): String =
  replace("&", "&amp;")
    .replace("<", "&lt;")
    .replace(">", "&gt;")
    .replace("\"", "&quot;")
    .replace("'", "&#39;")
