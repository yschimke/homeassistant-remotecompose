package ee.schimke.terrazzo.wasmo

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import wasmo.sql.execute
import wasmo.sql.executeQuery
import wasmo.sql.get
import wasmo.sql.s32
import wasmo.sql.s64
import wasmo.sql.sql
import wasmo.sql.string
import wasmox.sql.list
import wasmox.sql.single
import wasmox.sql.singleOrNull
import wit.wasmo.sql.v0_1_0.SqlConnection
import wit.wasmo.sql.v0_1_0.SqlDatabase

/**
 * Per-install PostgreSQL storage.
 *
 * The table names and versions are the ones existing installs were created with, by the shared
 * service in the yschimke/wasmo fork that this code came from, so their data carries over.
 */
internal class TerrazzoDb(private val database: SqlDatabase) {
  suspend fun ensureSchema(): Unit = transaction { connection ->
    // Serializes first use even before the schema table exists. Locks belong to this app's
    // database.
    connection.execute("SELECT pg_advisory_xact_lock(76219251)")
    connection.execute(
      "CREATE TABLE IF NOT EXISTS wasmo_services_schema (singleton INTEGER PRIMARY KEY CHECK (singleton = 1), version INTEGER NOT NULL)",
    )
    connection.execute("INSERT INTO wasmo_services_schema VALUES (1, 0) ON CONFLICT DO NOTHING")
    val version =
      connection
        .executeQuery("SELECT version FROM wasmo_services_schema WHERE singleton = 1 FOR UPDATE")
        .single { get(0)!!.s32 }
    if (version > NEWEST_VERSION) throw NewerSchema()
    if (version == 0) {
      connection.execute(
        "CREATE TABLE wasmo_services_kv (key TEXT PRIMARY KEY, value TEXT NOT NULL)",
      )
      connection.execute("UPDATE wasmo_services_schema SET version = 1 WHERE singleton = 1")
    }
    if (version < 2) {
      connection.execute(
        "CREATE TABLE wasmo_services_ha (singleton INTEGER PRIMARY KEY CHECK (singleton = 1), initialized BOOLEAN NOT NULL, session_id TEXT NOT NULL, sealed TEXT)",
      )
      connection.execute("INSERT INTO wasmo_services_ha VALUES (1, FALSE, '', NULL)")
      connection.execute("UPDATE wasmo_services_schema SET version = 2 WHERE singleton = 1")
    }
  }

  suspend fun read(): JsonObject =
    database.newConnection().use { connection ->
      val rows =
        connection.executeQuery("SELECT key, value FROM wasmo_services_kv ORDER BY key").list {
          get(0)!!.string to Json.parseToJsonElement(get(1)!!.string)
        }
      JsonObject(rows.toMap())
    }

  suspend fun put(key: String, value: JsonElement) = transaction { connection ->
    // Lock the quota check and write together across requests, app instances and OS restarts.
    connection.execute("LOCK TABLE wasmo_services_kv IN EXCLUSIVE MODE")
    val serialized = value.toString()
    val otherBytes =
      connection
        .executeQuery(
          "SELECT COALESCE(SUM(octet_length(key) + octet_length(value)), 0)::BIGINT FROM wasmo_services_kv WHERE key <> $1",
          listOf(key.sql),
        )
        .single { get(0)!!.s64 }
    if (
      otherBytes + key.encodeToByteArray().size + serialized.encodeToByteArray().size > TOTAL_BYTES
    )
      throw StorageLimit()
    connection.execute(
      "INSERT INTO wasmo_services_kv (key, value) VALUES ($1, $2) ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value",
      listOf(key.sql, serialized.sql),
    )
  }

  /** Bootstrap once, atomically: concurrent devices cannot overwrite an existing install. */
  suspend fun importIfEmpty(values: JsonObject) = transaction { connection ->
    connection.execute("LOCK TABLE wasmo_services_kv IN EXCLUSIVE MODE")
    val existing =
      connection.executeQuery("SELECT key FROM wasmo_services_kv LIMIT 1").singleOrNull {
        get(0)!!.string
      }
    if (existing != null) throw AlreadyInitialized()
    val bytes =
      values.entries.sumOf { (key, value) ->
        key.encodeToByteArray().size + value.toString().encodeToByteArray().size
      }
    if (bytes > TOTAL_BYTES) throw StorageLimit()
    for ((key, value) in values) {
      connection.execute(
        "INSERT INTO wasmo_services_kv (key, value) VALUES ($1, $2)",
        listOf(key.sql, value.toString().sql),
      )
    }
  }

  suspend fun delete(key: String) =
    database.newConnection().use { connection ->
      connection.execute("DELETE FROM wasmo_services_kv WHERE key = $1", listOf(key.sql))
    }

  internal suspend fun <T> transaction(block: suspend (SqlConnection) -> T): T =
    database.newConnection().use { connection ->
      connection.execute("BEGIN")
      try {
        val result = block(connection)
        connection.execute("COMMIT")
        result
      } catch (failure: Throwable) {
        try {
          connection.execute("ROLLBACK")
        } catch (rollback: Throwable) {
          failure.addSuppressed(rollback)
        }
        throw failure
      }
    }

  class AlreadyInitialized : Exception()

  class NewerSchema : Exception()

  class StorageLimit : Exception()

  companion object {
    /**
     * Version 3 only added a table for other apps, unused here. The next change here is version 4.
     */
    private const val NEWEST_VERSION = 3

    const val VALUE_BYTES = 256 * 1024
    const val TOTAL_BYTES = 1024 * 1024
  }
}
