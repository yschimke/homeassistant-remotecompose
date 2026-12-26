package ee.schimke.ha.client

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.dashboard.AgentChoice
import ee.schimke.ha.client.dashboard.AgentEditSession
import ee.schimke.ha.client.dashboard.DashboardAgent
import ee.schimke.ha.client.dashboard.DashboardChatLine
import ee.schimke.ha.client.dashboard.DashboardConflictException
import ee.schimke.ha.client.dashboard.EditScope
import ee.schimke.ha.client.dashboard.scopeLabel
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The Terrazzo integration's edit session commands, as the phone and panel call them. */
val HaClientAgentEditsTest by testSuite {
  test("a sessions age follows home assistants last change") {
    // An agent's status, a tool call or a discard moves only updated_at: the age follows it.
    val discarded =
      AgentEditSession(
        id = "s1",
        status = "discarded",
        createdAt = 100.0,
        updatedAt = 300.0,
        drafts = listOf(AgentEditSession.Draft(id = "d1", at = 160.0)),
      )
    assertEquals(300.0, discarded.lastActivityAt)
    // An older integration sends no updated_at: the newest draft still counts.
    assertEquals(160.0, discarded.copy(updatedAt = 0.0).lastActivityAt)
  }

  test("the list says where each session is and closing one sends close") {
    val commands = mutableListOf<JsonObject>()
    fakeHa(
      commands,
      { command, id ->
        when (command.type) {
          "terrazzo/edit/list" ->
            listOf(
              result(
                id,
                """{"sessions":[{"session_id":"s1","status":"applied","created_at":100,
                  "drafts":[{"id":"d1","summary":"Soil","at":160}],
                  "agent":{"status":"Waiting","seen_at":150,"client":{"kind":"home_assistant",
                    "name":"OpenAI","version":null,"model":"gpt-4.1"}},
                  "where":{"whole":false,"view":"Home","sections":["Lights"],"changed":null},
                  "preview":{"view":0,"section":1,"title":"Lights",
                    "cards":[{"type":"tile","entity":"light.kitchen"}]},"closed":false}]}""",
              ),
            )
          else -> listOf(result(id, session(status = "applied")))
        }
      },
    ) { client ->
      val listed = client.agentEdits.recent("garden").single()
      assertEquals(listOf("Lights"), listed.where?.sections)
      assertEquals("Home", listed.where?.view)
      assertEquals("tile", listed.preview?.cards?.single()?.get("type")?.jsonPrimitive?.content)
      assertEquals(160.0, listed.lastActivityAt)
      assertEquals("gpt-4.1", listed.agent?.client?.model)
      assertEquals("home_assistant", listed.agent?.client?.kind)
      client.agentEdits.close("s1")
      val close = commands.last()
      assertEquals("terrazzo/edit/close", close.type)
      assertEquals("s1", close.getValue("session_id").jsonPrimitive.content)
    }
  }

  test("a session the list cannot read leaves the others listed") {
    fakeHa(
      mutableListOf(),
      { _, id ->
        listOf(
          result(
            id,
            """{"sessions":[
              {"session_id":"odd","status":"open","preview":{"view":0,"cards":[null]}},
              {"session_id":"fine","status":"open"}]}""",
          ),
        )
      },
    ) { client ->
      assertEquals(listOf("fine"), client.agentEdits.recent("garden").map { it.id })
    }
  }

  test("starting a session returns it and the prompt") {
    val commands = mutableListOf<JsonObject>()
    fakeHa(
      commands,
      { _, id ->
        val body = session().removeSuffix("}") + ""","prompt":"Connect to /api/terrazzo/mcp"}"""
        listOf(result(id, body))
      },
    ) { client ->
      val started = client.agentEdits.start("garden", "Add the pump")
      assertEquals("s1", started.session.id)
      assertEquals("garden", started.session.urlPath)
      assertTrue(started.session.isOpen)
      assertEquals("Connect to /api/terrazzo/mcp", started.prompt)
    }
    val command = commands.single()
    assertEquals("terrazzo/edit/start", command.type)
    assertEquals("Add the pump", command.getValue("request").jsonPrimitive.content)
  }

  test("the dashboard agent is read and off for an older integration") {
    fakeHa(
      mutableListOf(),
      { _, id ->
        listOf(
          result(
            id,
            """{"enabled":true,"agent_id":"conversation.google_generative_ai",
              "name":"Google Generative AI"}""",
          ),
        )
      },
    ) { client ->
      val agent = client.terrazzoDashboardAgent()
      assertTrue(agent.enabled)
      assertEquals("conversation.google_generative_ai", agent.agentId)
      assertEquals("Google Generative AI", agent.displayName)
    }
    fakeHa(
      mutableListOf(),
      { _, id ->
        listOf(
          """{"id":$id,"type":"result","success":false,
            "error":{"code":"unknown_command","message":"Unknown command."}}""",
        )
      },
    ) { client ->
      assertEquals(DashboardAgent.Off, client.terrazzoDashboardAgent())
    }
  }

  test("the dashboard chat sends what is on screen and reads the drafts session") {
    val commands = mutableListOf<JsonObject>()
    fakeHa(
      commands,
      { _, id ->
        listOf(
          result(
            id,
            """{"speech":"I turned the lights off.","error":false,"conversation_id":"c1",
              "session_id":"s1","drafted":true,
              "steps":[{"tool":"submit_draft","input":"Lights","output":"Draft submitted","ok":true}]}""",
          ),
        )
      },
    ) { client ->
      val reply =
        client.terrazzoAssist(
          "Turn these off",
          urlPath = "garden",
          view = "Lights",
          entityIds = List(100) { "light.l$it" },
          conversationId = "c0",
        )
      assertEquals("I turned the lights off.", reply.speech)
      assertEquals("c1", reply.conversationId)
      assertEquals("s1", reply.sessionId)
      assertTrue(reply.drafted)
      assertEquals("submit_draft", reply.steps.single().tool)
    }
    val command = commands.single()
    assertEquals("terrazzo/assist", command.type)
    assertEquals("garden", command.getValue("url_path").jsonPrimitive.content)
    assertEquals("Lights", command.getValue("view").jsonPrimitive.content)
    assertEquals("c0", command.getValue("conversation_id").jsonPrimitive.content)
    assertEquals(60, command.getValue("entities").jsonArray.size)
    assertTrue("session_id" !in command)
    // Said nothing about A2UI: the agent is offered no UI tool.
    assertTrue("a2uiClientCapabilities" !in command)
  }

  test("the home chat says it is one and when it is spoken") {
    val commands = mutableListOf<JsonObject>()
    fakeHa(commands, { _, id -> listOf(result(id, """{"speech":"Hi","error":false}""")) }) { client
      ->
      client.terrazzoAssist(
        "Hi",
        urlPath = null,
        home = true,
        spoken = true,
        controlsLocked = true,
        history = listOf(DashboardChatLine(fromPerson = true, text = "Is it warm?")),
      )
      client.terrazzoAssist("Hi", urlPath = "garden")
    }
    val (home, dashboard) = commands
    assertEquals("true", home.getValue("home").jsonPrimitive.content)
    assertEquals("true", home.getValue("spoken").jsonPrimitive.content)
    assertEquals("""[{"person":true,"text":"Is it warm?"}]""", home["history"].toString())
    assertTrue("history" !in dashboard)
    assertEquals("true", home["controls_locked"].toString())
    assertTrue("controls_locked" !in dashboard)
    // An older integration refuses keys it doesn't know.
    assertTrue("home" !in dashboard && "spoken" !in dashboard)
  }

  test("the setup lists the agents and chooses one") {
    val commands = mutableListOf<JsonObject>()
    fakeHa(
      commands,
      { command, id ->
        listOf(
          result(
            id,
            if (command.type == "terrazzo/agent/options")
              """{"agents":[{"agent_id":"conversation.claude","name":"Claude",
                "integration":"anthropic","model":"claude","chosen":false,"control":false,"short_answers":true}]}"""
            else "{}",
          ),
        )
      },
    ) { client ->
      assertEquals("Claude", client.terrazzoAgentOptions()?.single()?.name)
      assertEquals(true, client.terrazzoAgentOptions()?.single()?.shortAnswers)
      client.terrazzoChooseAgent(AgentChoice("conversation.claude", control = true))
      client.terrazzoChooseAgent(
        AgentChoice("conversation.claude", control = true, longerAnswers = true, stronger = true),
      )
    }
    val (choose, longer) = commands.takeLast(2)
    // An older integration refuses keys it doesn't know.
    assertTrue("longer_answers" !in choose && "stronger" !in choose)
    assertEquals("true", longer.getValue("stronger").jsonPrimitive.content)
    assertEquals("true", longer.getValue("longer_answers").jsonPrimitive.content)
    assertEquals("terrazzo/agent/choose", choose.type)
    assertEquals("conversation.claude", choose.getValue("agent_id").jsonPrimitive.content)
    assertEquals("true", choose.getValue("control").jsonPrimitive.content)
  }

  test("the dashboard chat declares the a2ui catalogs it draws") {
    val commands = mutableListOf<JsonObject>()
    fakeHa(commands, { _, id -> listOf(result(id, """{"speech":"Hi","error":false}""")) }) { client
      ->
      client.terrazzoAssist("Hi", urlPath = null, a2uiCatalogs = listOf("ha", "basic"))
    }
    val declared =
      commands.single().getValue("a2uiClientCapabilities").jsonObject.getValue("v0.9").jsonObject
    assertEquals(
      listOf("ha", "basic"),
      declared.getValue("supportedCatalogIds").jsonArray.map { it.jsonPrimitive.content },
    )
  }

  test("the chat is offered only when the integration has it") {
    assertTrue(DashboardAgent(enabled = true, chat = true).chatAvailable)
    assertTrue(!DashboardAgent(enabled = true).chatAvailable)
    assertTrue(!DashboardAgent(enabled = false, chat = true).chatAvailable)
  }

  test("a listed session says whether an agent is listening") {
    val listed =
      """{"sessions":[
        {"session_id":"s1","url_path":"garden","status":"open","drafts":[],"agent_listening":true},
        {"session_id":"s2","url_path":"garden","status":"open","drafts":[]}]}"""
    fakeHa(mutableListOf(), { _, id -> listOf(result(id, listed)) }) { client ->
      val open = client.agentEdits.open("garden")
      assertEquals(listOf(true, false), open.map { it.agentListening })
    }
  }

  test("a new dashboard is started with its scope and listed while being built") {
    val commands = mutableListOf<JsonObject>()
    val building =
      """{"session_id":"s2","url_path":"dashboard-garden","request":"Build it","status":"open",
        "notes":[],"applied":null,"drafts":[],"created_at":1,"updated_at":1,"expires_at":2,
        "scope":{"kind":"new_dashboard","title":"Garden","label":"Garden"}}"""
    fakeHa(
      commands,
      { command, id ->
        if (command.type == "terrazzo/edit/list") listOf(result(id, """{"sessions":[$building]}"""))
        else listOf(result(id, """{"session":$building,"prompt":""}"""))
      },
    ) { client ->
      val started =
        client.agentEdits.start(null, "Build it", EditScope.newDashboard("Garden")).session
      assertTrue(started.scope!!.isNewDashboard)
      assertEquals("Garden", started.scopeLabel("ignored"))
      assertEquals(listOf("s2"), client.agentEdits.newDashboards().map { it.id })
    }
    val (start, list) = commands
    assertEquals(
      "new_dashboard",
      start.getValue("scope").jsonObject.getValue("kind").jsonPrimitive.content,
    )
    assertEquals(
      "Garden",
      start.getValue("scope").jsonObject.getValue("title").jsonPrimitive.content,
    )
    assertEquals(true, list.getValue("new_dashboards").jsonPrimitive.content.toBoolean())
  }

  test("a relayed draft uses the signed in home assistant session") {
    val commands = mutableListOf<JsonObject>()
    fakeHa(commands, { _, id -> listOf(result(id, session())) }) { client ->
      val draft = Json.parseToJsonElement("""{"views":[{"title":"Garden"}]}""").jsonObject
      client.relayAgentDraft("s1", draft, "Garden", "cloud:1")
      val command = commands.single()
      assertEquals("terrazzo/edit/submit", command.type)
      assertEquals("s1", command.getValue("session_id").jsonPrimitive.content)
      assertEquals(draft, command["config"])
      assertEquals("Garden", command.getValue("summary").jsonPrimitive.content)
      assertEquals("cloud:1", command.getValue("relay_id").jsonPrimitive.content)
    }
  }

  test("a draft shown to the person is reported seen") {
    val commands = mutableListOf<JsonObject>()
    fakeHa(commands, { _, id -> listOf(result(id, """{"seen":true}""")) }) { client ->
      client.agentEdits.seen("s1", "d1")
      val command = commands.single()
      assertEquals("terrazzo/edit/seen", command.type)
      assertEquals("s1", command.getValue("session_id").jsonPrimitive.content)
      assertEquals("d1", command.getValue("draft_id").jsonPrimitive.content)
    }
  }

  test("a conflicting apply is a conflict") {
    fakeHa(
      mutableListOf(),
      { _, id ->
        listOf(
          """{"id":$id,"type":"result","success":false,
            "error":{"code":"conflict","message":"This dashboard changed in Home Assistant"}}""",
        )
      },
    ) { client ->
      val conflict =
        assertFailsWith<DashboardConflictException> { client.agentEdits.apply("s1", "d1") }
      assertEquals("This dashboard changed in Home Assistant", conflict.message)
    }
  }

  test("a refused apply keeps home assistants code") {
    fakeHa(
      mutableListOf(),
      { _, id ->
        listOf(
          """{"id":$id,"type":"result","success":false,
            "error":{"code":"unauthorized","message":"Unauthorized"}}""",
        )
      },
    ) { client ->
      val refused = assertFailsWith<HaCommandException> { client.agentEdits.apply("s1", "d1") }
      assertEquals("unauthorized", refused.code)
    }
  }

  test("watching a session sees the latest and unsubscribes when done") {
    val commands = mutableListOf<JsonObject>()
    val draft = """[{"id":"d1","summary":"Pump card","by":"u","at":3,"config":{"views":[]}}]"""
    fakeHa(
      commands,
      { command, id ->
        when (command.type) {
          // The integration acks, then sends the session now; a draft follows.
          "terrazzo/edit/subscribe" ->
            listOf(
              result(id, "null"),
              """{"id":$id,"type":"event","event":${session()}}""",
              """{"id":$id,"type":"event","event":${session(drafts = draft)}}""",
            )
          else -> listOf(result(id, "null"))
        }
      },
    ) { client ->
      // The session is state: a watcher may skip one it was too late for, never the latest.
      val drafted =
        withTimeout(10_000) { client.agentEdits.watch("s1").first { it.drafts.isNotEmpty() } }
      assertEquals("Pump card", drafted.latestDraft?.summary)
      assertEquals<Any?>(Json.parseToJsonElement("""{"views":[]}"""), drafted.latestDraft?.config)
      withTimeout(10_000) {
        while (synchronized(commands) { commands.none { it.type == "unsubscribe_events" } }) {
          kotlinx.coroutines.yield()
        }
      }
    }
    val subscribe = commands.first { it.type == "terrazzo/edit/subscribe" }
    val unsubscribe = commands.first { it.type == "unsubscribe_events" }
    assertEquals("s1", subscribe.getValue("session_id").jsonPrimitive.content)
    assertEquals(
      subscribe.getValue("id").jsonPrimitive.int,
      unsubscribe.getValue("subscription").jsonPrimitive.int,
    )
  }

  test("a watch started late still sees the current session") {
    fakeHa(
      mutableListOf(),
      { command, id ->
        if (command.type == "terrazzo/edit/subscribe")
          listOf(result(id, "null"), """{"id":$id,"type":"event","event":${session("applied")}}""")
        else listOf(result(id, "null"))
      },
    ) { client ->
      val first = withTimeout(10_000) { client.agentEdits.watch("s1").first() }
      assertTrue(first.isApplied)
    }
  }
}

private fun session(status: String = "open", drafts: String = "[]") =
  """{"session":{"session_id":"s1","url_path":"garden","request":"Add the pump",
      "status":"$status","notes":[],"applied":null,"drafts":$drafts,
      "baseline":{"views":[]},"created_at":1,"updated_at":1,"expires_at":2}}"""

/** A fake Home Assistant answering each command with [answer]'s frames (results and events). */
private fun fakeHa(
  commands: MutableList<JsonObject>,
  answer: (JsonObject, Int) -> List<String>,
  block: suspend (HaClient) -> Unit,
) = testApplication {
  install(WebSockets)
  routing {
    webSocket("/api/websocket") {
      send(Frame.Text("""{"type":"auth_required"}"""))
      incoming.receive()
      send(Frame.Text("""{"type":"auth_ok"}"""))
      for (frame in incoming) {
        val command = Json.parseToJsonElement((frame as Frame.Text).readText()).jsonObject
        synchronized(commands) { commands += command }
        answer(command, command.getValue("id").jsonPrimitive.int).forEach { send(Frame.Text(it)) }
      }
    }
  }
  val client = HaClient(HaConfig("http://localhost", "token"), createClient {}.engine)
  try {
    client.connect()
    block(client)
  } finally {
    client.close()
  }
}

private val JsonObject.type
  get() = getValue("type").jsonPrimitive.content

private fun result(id: Int, body: String) =
  """{"id":$id,"type":"result","success":true,"result":$body}"""
