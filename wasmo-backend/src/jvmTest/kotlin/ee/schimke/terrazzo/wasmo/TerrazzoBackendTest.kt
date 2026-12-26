package ee.schimke.terrazzo.wasmo

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.ByteString.Companion.encodeUtf8
import wasmo.app.FakePlatform
import wasmo.http.HttpRequest
import wasmo.sql.FakeSqlDatabaseFactory
import wasmo.sql.execute
import wasmo.sql.get
import wit.wasmo.http.v0_1_0.Header
import wit.wasmo.sql.v0_1_0.SqlDatabase
import wit.wasmo.sql.v0_1_0.SqlDatabaseFactory

// FakeSqlDatabaseFactory intentionally caches one handle. Keep it owned by the test fixture while
// the
// production app exercises its per-request open/close lifecycle on borrowed handles.
private class BorrowedSql(private val sql: SqlDatabaseFactory) : SqlDatabaseFactory {
  var opened = 0
  var closed = 0

  override suspend fun get(name: String): SqlDatabase {
    val shared = sql.get(name)
    opened++
    return object : SqlDatabase() {
      override suspend fun newConnection() = shared.newConnection()

      override fun close() {
        closed++
      }
    }
  }
}

private suspend fun TestScope.withApp(block: suspend (TerrazzoBackend, FakePlatform) -> Unit) {
  FakeSqlDatabaseFactory("wasmo_services_test", this).use { sql ->
    val platform = FakePlatform(BorrowedSql(sql))
    val app = TerrazzoBackend(platform)
    // Deliberately don't call afterInstall: URL reinstalls don't reliably invoke an update hook.
    block(app, platform)
  }
}

private suspend fun TerrazzoBackend.request(
  path: String,
  method: String = "GET",
  body: String? = null,
  csrf: Boolean = true,
  contentType: String = "application/json",
) =
  httpService.execute(
    HttpRequest(
      method = method,
      url = "https://terrazzo-owner.example/api/wasmo/v1/$path",
      headers =
        buildList {
          add(Header("Content-Type", contentType))
          if (csrf) add(Header("X-Wasmo-Api", "1"))
        },
      body = body?.encodeUtf8(),
    ),
  )

val TerrazzoBackendTest by testSuite {
  test("settings survive app recreation and schema check is idempotent") {
    testScope.withApp { app, platform ->
      assertEquals(200U, app.request("capabilities").code)
      assertEquals("{}", app.request("kv").body.utf8())
      assertEquals(204U, app.request("kv/terrazzo.usage.sharing", "PUT", "true").code)
      assertEquals(204U, app.request("kv/terrazzo.usage.ledger", "PUT", "{\"uses\":1}").code)
      app.afterInstall(0, 1)
      app.afterInstall(1, 2)
      val reopened = TerrazzoBackend(platform)
      val values = Json.parseToJsonElement(reopened.request("kv").body.utf8()).jsonObject
      assertEquals("true", values["terrazzo.usage.sharing"].toString())
      assertEquals("{\"uses\":1}", values["terrazzo.usage.ledger"].toString())
      assertEquals(204U, reopened.request("kv/terrazzo.usage.ledger", "DELETE").code)
      assertEquals(204U, reopened.request("kv/terrazzo.usage.ledger", "DELETE").code)
      assertFalse(reopened.request("kv").body.utf8().contains("ledger"))
    }
  }

  test("closes each invocation database handle including rejected requests") {
    testScope.withApp { app, platform ->
      val sql = platform.sqlDatabaseFactory as BorrowedSql
      assertEquals(0, sql.opened)
      app.afterInstall(0, 1)
      assertEquals(1, sql.opened)
      assertEquals(1, sql.closed)
      assertEquals(200U, app.request("kv").code)
      assertEquals(403U, app.request("kv/key", "PUT", "true", csrf = false).code)
      assertEquals(3, sql.opened)
      assertEquals(sql.opened, sql.closed)
    }
  }

  test("different app installs keep settings isolated") {
    testScope.withApp { first, _ ->
      FakeSqlDatabaseFactory("wasmo_services_second_app_test", testScope).use { sql ->
        val second = TerrazzoBackend(FakePlatform(BorrowedSql(sql)))
        assertEquals(204U, first.request("kv/setting", "PUT", "\"first-app\"").code)
        assertEquals("{}", second.request("kv").body.utf8())
        assertEquals(204U, second.request("kv/setting", "PUT", "\"second-app\"").code)
        assertEquals("{\"setting\":\"first-app\"}", first.request("kv").body.utf8())
        assertEquals("{\"setting\":\"second-app\"}", second.request("kv").body.utf8())
      }
    }
  }

  test("rejects csrf invalid keys and malformed json without changing data") {
    testScope.withApp { app, _ ->
      for (method in listOf("PUT", "DELETE", "POST", "OPTIONS")) {
        assertEquals(403U, app.request("kv/key", method, "true", csrf = false).code)
      }
      for (key in listOf("UPPER", "bad/key", "a".repeat(65), "%2f", "")) {
        assertEquals(400U, app.request("kv/$key", "PUT", "true").code)
      }
      assertEquals(400U, app.request("kv/key", "PUT", "{").code)
      assertEquals(400U, app.request("kv/key", "PUT", "[".repeat(65) + "0" + "]".repeat(65)).code)
      // Brackets inside strings don't consume the structural depth budget.
      assertEquals(204U, app.request("kv/brackets", "PUT", "\"" + "[".repeat(100) + "\"").code)
      assertEquals(204U, app.request("kv/brackets", "DELETE").code)
      assertEquals(415U, app.request("kv/key", "PUT", "true", contentType = "text/plain").code)
      assertEquals("{}", app.request("kv").body.utf8())
    }
  }

  test("size limits are in bytes and replacing or deleting releases quota") {
    testScope.withApp { app, _ ->
      assertEquals(413U, app.request("kv/huge", "PUT", "\"" + "é".repeat(131072) + "\"").code)
      val value = "\"" + "x".repeat(250000) + "\""
      repeat(4) { assertEquals(204U, app.request("kv/key$it", "PUT", value).code) }
      assertEquals(413U, app.request("kv/key4", "PUT", value).code)
      assertEquals(204U, app.request("kv/key0", "PUT", "null").code)
      assertEquals(204U, app.request("kv/key4", "PUT", value).code)
      assertEquals(204U, app.request("kv/key4", "DELETE").code)
      assertEquals(204U, app.request("kv/key5", "PUT", value).code)
    }
  }

  test("initial import is atomic and cannot overwrite an existing install") {
    testScope.withApp { app, _ ->
      assertEquals(400U, app.request("kv/import", "POST", "{\"valid\":true,\"INVALID\":true}").code)
      assertEquals("{}", app.request("kv").body.utf8())
      assertEquals(
        204U,
        app.request("kv/import", "POST", "{\"sharing\":true,\"ledger\":{\"uses\":1}}").code,
      )
      assertEquals(409U, app.request("kv/import", "POST", "{\"sharing\":false}").code)
      val values = Json.parseToJsonElement(app.request("kv").body.utf8()).jsonObject
      assertEquals("true", values["sharing"].toString())
      assertEquals("{\"uses\":1}", values["ledger"].toString())
    }
  }

  test("rejects newer schema even on an existing instance") {
    testScope.withApp { app, platform ->
      assertEquals(200U, app.request("kv").code)
      platform.sqlDatabaseFactory.get().newConnection().use {
        it.execute("UPDATE wasmo_services_schema SET version = 4")
      }
      assertEquals(503U, app.request("kv").code)
      assertEquals(503U, app.request("kv/key", "PUT", "true").code)
    }
  }

  test("no secrets or publishing are advertised and api responses are not cacheable") {
    testScope.withApp { app, _ ->
      val response = app.request("capabilities")
      val caps = Json.parseToJsonElement(response.body.utf8()).jsonObject
      assertEquals("false", caps["haSession"]!!.jsonPrimitive.content)
      assertEquals("false", caps["publish"]!!.jsonPrimitive.content)
      assertTrue(response.headers.any { it.name == "Cache-Control" && it.value == "no-store" })
      assertFalse(response.headers.any { it.name.startsWith("Access-Control-") })
      assertEquals(404U, app.request("ha/session").code)
      assertEquals(404U, app.request("publish").code)
    }
  }

  test("keeps the settings of an install made by the shared service in the Wasmo fork") {
    testScope.withApp { app, platform ->
      platform.sqlDatabaseFactory.get().newConnection().use {
        // Version 3 of that service's schema, with its table for another app.
        for (statement in
          listOf(
            "CREATE TABLE wasmo_services_schema (singleton INTEGER PRIMARY KEY CHECK (singleton = 1), version INTEGER NOT NULL)",
            "INSERT INTO wasmo_services_schema VALUES (1, 3)",
            "CREATE TABLE wasmo_services_kv (key TEXT PRIMARY KEY, value TEXT NOT NULL)",
            "INSERT INTO wasmo_services_kv VALUES ('terrazzo.usage.sharing', 'true')",
            "CREATE TABLE wasmo_services_ha (singleton INTEGER PRIMARY KEY CHECK (singleton = 1), initialized BOOLEAN NOT NULL, session_id TEXT NOT NULL, sealed TEXT)",
            "INSERT INTO wasmo_services_ha VALUES (1, FALSE, '', NULL)",
            "CREATE TABLE wasmo_services_pocketcasts (singleton INTEGER PRIMARY KEY CHECK (singleton = 1), sealed TEXT)",
            "INSERT INTO wasmo_services_pocketcasts VALUES (1, NULL)",
          )) it.execute(statement)
      }
      app.afterInstall(1, 2)
      assertEquals("{\"terrazzo.usage.sharing\":true}", app.request("kv").body.utf8())
      assertEquals(204U, app.request("kv/other", "PUT", "1").code)
    }
  }

  test("finds the route with or without a host, query or fragment") {
    testScope.withApp { app, _ ->
      for (url in
        listOf(
          "/api/wasmo/v1/kv",
          "https://host.example:8443/api/wasmo/v1/kv?from=/other",
          "https://host.example/api/wasmo/v1/kv#part",
        )) {
        assertEquals(200U, app.httpService.execute(HttpRequest(url = url)).code, url)
      }
      for (url in listOf("https://host.example", "https://host.example?/api/wasmo/v1/kv")) {
        assertEquals(404U, app.httpService.execute(HttpRequest(url = url)).code, url)
      }
    }
  }
}
