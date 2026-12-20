package ee.schimke.ha.designserver

import ee.schimke.ha.design.HaSharedValues
import java.util.Base64
import kotlinx.serialization.json.*

/** A small stateless MCP surface scoped by the agent capability, never an HA identity. */
object AgentDesignMcp {
  fun handle(message: JsonObject, token: String, sessions: AgentDesignSessions): JsonObject? {
    val id = message["id"] ?: return null
    val method = (message["method"] as? JsonPrimitive)?.contentOrNull
    fun error(code: Int, reason: String) = buildJsonObject {
      put("jsonrpc", "2.0")
      put("id", id)
      putJsonObject("error") {
        put("code", code)
        put("message", reason)
      }
    }
    fun result(value: JsonElement) = buildJsonObject {
      put("jsonrpc", "2.0")
      put("id", id)
      put("result", value)
    }
    if (message["jsonrpc"] != JsonPrimitive("2.0") || method == null)
      return error(-32600, "Invalid request")
    if (!sessions.isAgent(token)) return error(-32001, "Design session unavailable")
    when (method) {
      "initialize" ->
        return result(
          buildJsonObject {
            put("protocolVersion", "2025-03-26")
            putJsonObject("capabilities") { putJsonObject("tools") { put("listChanged", false) } }
            putJsonObject("serverInfo") {
              put("name", "terrazzo-card-session")
              put("version", "1")
            }
            put(
              "instructions",
              "Read the card request, then submit a complete draft. A person reviews and publishes it.",
            )
          },
        )
      "ping" -> return result(JsonObject(emptyMap()))
      "tools/list" ->
        return result(
          buildJsonObject {
            putJsonArray("tools") {
              add(
                buildJsonObject {
                  put("name", "get_card_request")
                  put("description", "Read the request, current card draft, and revision.")
                  putJsonObject("inputSchema") {
                    put("type", "object")
                    putJsonObject("properties") {}
                  }
                },
              )
              add(
                buildJsonObject {
                  put("name", "put_card_asset")
                  put("description", PUT_ASSET_DESCRIPTION)
                  put("inputSchema", putAssetSchema(remote = false))
                },
              )
              add(
                buildJsonObject {
                  put("name", "submit_card_draft")
                  put(
                    "description",
                    "Submit the complete card document at the revision you read; the person reviews it. " +
                      "For each asset/image, put a binding under document.assets: the one put_card_asset returned for that key, or one whose contentDigest this server already holds.",
                  )
                  putJsonObject("inputSchema") {
                    put("type", "object")
                    putJsonObject("properties") {
                      putJsonObject("revision") { put("type", "integer") }
                      putJsonObject("document") { put("type", "object") }
                    }
                    putJsonArray("required") {
                      add("revision")
                      add("document")
                    }
                  }
                },
              )
            }
          },
        )
      "tools/call" -> {
        val params = message["params"] as? JsonObject ?: return error(-32602, "Missing parameters")
        val name = (params["name"] as? JsonPrimitive)?.contentOrNull
        val args = params["arguments"] as? JsonObject ?: JsonObject(emptyMap())
        val data =
          when (name) {
            "put_card_asset" -> {
              val key =
                (args["key"] as? JsonPrimitive)?.contentOrNull
                  ?: return error(-32602, "Missing asset key")
              val encoded = (args["imageBase64"] as? JsonPrimitive)?.contentOrNull
              val image =
                if (encoded != null) {
                  try {
                    require(encoded.length <= 1_400_000)
                    Base64.getDecoder().decode(encoded)
                  } catch (_: IllegalArgumentException) {
                    return result(
                      toolResult(buildJsonObject { put("error", "Invalid image") }, true),
                    )
                  }
                } else {
                  val digest =
                    AgentAssetSources.digestArgument(args)
                      ?: return error(
                        -32602,
                        "Pass imageBase64, or the picture's contentDigest (sha256:<hex>)",
                      )
                  if ("designId" in args || "url" in args)
                    return result(
                      toolResult(
                        buildJsonObject {
                          put(
                            "error",
                            "designId and url are fetched by the agent relay's put_card_asset " +
                              "(https://ha.coo.ee/api/agent/mcp); here pass imageBase64.",
                          )
                        },
                        true,
                      ),
                    )
                  sessions.held(digest)?.bytes
                    ?: return result(
                      toolResult(
                        buildJsonObject {
                          put(
                            "error",
                            "This server holds no picture with contentDigest sha256:$digest: " +
                              "pass imageBase64, or designId or url with it.",
                          )
                        },
                        true,
                      ),
                    )
                }
              return attach(id, token, key, image, sessions)
            }
            "get_card_request" -> {
              val session =
                sessions.readAgent(token) ?: return error(-32001, "Design session unavailable")
              buildJsonObject {
                put("instruction", session.instruction)
                put("document", session.document)
                put("revision", session.revision)
                put("sharedValues", sharedValues())
              }
            }
            "submit_card_draft" -> {
              val revision = (args["revision"] as? JsonPrimitive)?.longOrNull
              val document = args["document"] as? JsonObject
              if (revision == null || document == null)
                return error(-32602, "Expected revision and document")
              try {
                if (!sessions.submit(token, revision, document))
                  return error(-32001, "Design session unavailable")
              } catch (_: Exception) {
                return result(
                  toolResult(
                    buildJsonObject {
                      put(
                        "error",
                        "Invalid or stale draft; read the current revision and preserve the binding contract.",
                      )
                    },
                    true,
                  ),
                )
              }
              buildJsonObject {
                put("status", "submitted")
                put("next", "The person reviews and publishes the draft.")
              }
            }
            else -> return error(-32602, "Unknown tool")
          }
        return result(toolResult(data, false))
      }
      else -> return error(-32601, "Method not found")
    }
  }

  /**
   * The values every home shares (`HA:sun.sun.elevation`, …) as UI Builder state variables a draft
   * may add, at their daytime defaults: what `get_card_request` and `get_card_guide` list.
   */
  fun sharedValues(): JsonArray = buildJsonArray {
    HaSharedValues.values.forEach { shared ->
      add(
        buildJsonObject {
          put("name", shared.name)
          put("description", shared.description)
          putJsonObject("definition") {
            put("type", "value")
            when (shared.kind) {
              HaSharedValues.Kind.Text -> {
                put("valueType", "string")
                put("initialValue", shared.daytime as String)
              }
              HaSharedValues.Kind.Bool -> {
                put("valueType", "bool")
                put("initialValue", shared.daytime as Boolean)
              }
              HaSharedValues.Kind.Float -> {
                put("valueType", "float")
                put("initialValue", (shared.daytime as Number).toFloat())
              }
            }
            put("nullable", false)
            put("persistence", "design")
          }
        },
      )
    }
  }

  /**
   * Attach [image] under [key] and answer with the binding to put under `document.assets`: the
   * JSON-RPC response for `put_card_asset`, whichever way its bytes came.
   */
  fun attach(
    id: JsonElement,
    token: String,
    key: String,
    image: ByteArray,
    sessions: AgentDesignSessions,
  ): JsonObject {
    fun respond(value: JsonElement) = buildJsonObject {
      put("jsonrpc", "2.0")
      put("id", id)
      put("result", value)
    }
    fun gone() = buildJsonObject {
      put("jsonrpc", "2.0")
      put("id", id)
      putJsonObject("error") {
        put("code", -32001)
        put("message", "Design session unavailable")
      }
    }
    try {
      if (!sessions.putAsset(token, key, image)) return gone()
    } catch (e: IllegalArgumentException) {
      return respond(
        toolResult(buildJsonObject { put("error", "Image rejected: ${e.message}") }, true),
      )
    }
    val asset = sessions.asset(token, key) ?: return gone()
    return respond(
      toolResult(
        buildJsonObject {
          put("key", key)
          put("mediaType", asset.mediaType)
          put("sha256", asset.sha256)
          putJsonObject("binding") {
            put("mediaType", asset.mediaType)
            put("contentDigest", "sha256:${asset.sha256}")
            putJsonObject("source") {
              put("type", "uploaded")
              put("storageKey", "sha256:${asset.sha256}")
            }
          }
        },
        false,
      ),
    )
  }

  /** `put_card_asset`'s description: every way to carry a picture, smallest first. */
  val PUT_ASSET_DESCRIPTION =
    "Attach one PNG, JPEG or WebP picture (1 MiB each, 2 MiB and 8 pictures a session) under key " +
      "before submitting a draft, then put the returned binding under document.assets[key]. " +
      "Give its bytes one way: contentDigest alone (sha256:<hex>) reuses a picture this server " +
      "already holds; contentDigest with designId (and assetKey, default key) copies it from that " +
      "UI Builder design on preview.coo.ee; contentDigest with url fetches an https URL on " +
      "preview.coo.ee, ui.coo.ee or ha.coo.ee; or imageBase64 sends the bytes. Fetched bytes are " +
      "kept only when they hash to contentDigest. A submitted draft whose binding's " +
      "contentDigest this server already holds needs no put_card_asset. Pictures expire with " +
      "the session."

  /** `put_card_asset`'s input: [remote] adds the forms only the relay fetches. */
  fun putAssetSchema(remote: Boolean) = buildJsonObject {
    put("type", "object")
    putJsonObject("properties") {
      putJsonObject("key") {
        put("type", "string")
        put("description", "The name under document.assets: letters, digits, _ and -.")
      }
      putJsonObject("contentDigest") {
        put("type", "string")
        put(
          "description",
          "sha256:<64 hex>, as the design's binding carries it (also its source.storageKey).",
        )
      }
      if (remote) {
        putJsonObject("designId") {
          put("type", "string")
          put("description", "A UI Builder design to copy the picture from.")
        }
        putJsonObject("assetKey") {
          put("type", "string")
          put("description", "The picture's key in that design's assets; defaults to key.")
        }
        putJsonObject("url") {
          put("type", "string")
          put("description", "An https URL on preview.coo.ee, ui.coo.ee or ha.coo.ee.")
        }
      }
      putJsonObject("imageBase64") {
        put("type", "string")
        put("description", "The bytes, when no other form reaches them.")
      }
    }
    putJsonArray("required") { add("key") }
  }

  private fun toolResult(data: JsonObject, isError: Boolean) = buildJsonObject {
    putJsonArray("content") {
      add(
        buildJsonObject {
          put("type", "text")
          put("text", data.toString())
        },
      )
    }
    put("structuredContent", data)
    if (isError) put("isError", true)
  }
}
