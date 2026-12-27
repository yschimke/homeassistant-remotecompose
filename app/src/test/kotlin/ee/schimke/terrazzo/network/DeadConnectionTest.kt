package ee.schimke.terrazzo.network

import android.app.Application
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.terrazzo.core.auth.HaAuthService
import ee.schimke.terrazzo.core.network.HttpEngineFactory
import ee.schimke.terrazzo.core.network.LanConnectionPolicy
import ee.schimke.terrazzo.core.network.RemoteUrlStore
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import org.robolectric.RuntimeEnvironment

/**
 * Renewing the access token after the phone slept or changed network, when the connection the last
 * request left in the pool is dead: still open here, but nothing answers on it.
 */
val DeadConnectionTest by testSuite {
  robolectricTestSuite<DeadConnectionTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        application = Application::class
      },
  )
}

internal class DeadConnectionTestContent :
  RobolectricTestSuiteContent({
    test("a token is renewed on a new connection, not on one gone dead") {
      val context = RuntimeEnvironment.getApplication()
      val engines = HttpEngineFactory(LanConnectionPolicy(context), RemoteUrlStore(context))
      val auth = HaAuthService(context, engines)
      OneAnswerServer().use { server ->
        assertEquals("token-1", auth.refreshAccessToken(server.url, "refresh").accessToken)
        assertEquals("token-2", auth.refreshAccessToken(server.url, "refresh").accessToken)
      }
    }
  })

/**
 * Keeps every connection open but answers only the first request on each, with a token of its own.
 */
private class OneAnswerServer : AutoCloseable {
  private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
  private val connections = AtomicInteger()
  val url = "http://127.0.0.1:${server.localPort}"

  init {
    thread(isDaemon = true) {
      runCatching {
        while (true) {
          val socket = server.accept()
          thread(isDaemon = true) { runCatching { answerOnce(socket) } }
        }
      }
    }
  }

  private fun answerOnce(socket: Socket) {
    val token = "token-${connections.incrementAndGet()}"
    val request = socket.getInputStream().bufferedReader()
    val length = generateSequence {
      request.readLine()?.ifEmpty { null }
    }
      .firstNotNullOf { line ->
        line.takeIf { it.startsWith("Content-Length:", ignoreCase = true) }
      }
      .substringAfter(':')
      .trim()
      .toInt()
    while (!request.readLine().isNullOrEmpty()) Unit
    repeat(length) { request.read() }
    val body = """{"access_token":"$token","expires_in":1800,"token_type":"Bearer"}"""
    socket
      .getOutputStream()
      .write(
        "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\n\r\n$body"
          .toByteArray(),
      )
    while (request.read() >= 0) Unit
  }

  override fun close() = server.close()
}
