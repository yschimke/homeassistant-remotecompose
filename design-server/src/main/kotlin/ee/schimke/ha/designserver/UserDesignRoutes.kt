package ee.schimke.ha.designserver

import ee.schimke.composeai.rcplayer.edit.RcApproximation
import ee.schimke.composeai.rcplayer.edit.RcDisplay
import ee.schimke.composeai.rcplayer.edit.RcTargetProfile
import ee.schimke.composeai.rcplayer.edit.RcTargetProfiles
import ee.schimke.composeai.rcplayer.edit.adaptTo
import ee.schimke.composeai.rcplayer.edit.namedVariables
import ee.schimke.composeai.rcplayer.edit.validateFor
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcNamedVariable
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.ha.design.CardBindingRecipe
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.design.DesignManifest
import ee.schimke.ha.design.DesignSurface
import ee.schimke.ha.design.DeviceMatch
import ee.schimke.ha.design.HaSharedValues
import ee.schimke.ha.design.Sha256
import ee.schimke.ha.designs.UiBuilderDesignCompiler
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.components.HaCellSize
import ee.schimke.ha.rc.components.HaNamedRoleColors
import ee.schimke.ha.rc.components.HaTheme
import ee.schimke.rc.m3.RcAmbientValue
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receiveParameters
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respondRedirect
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import java.util.concurrent.Executors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * A manifest as one caller sees it: its bytes and their ETag. Clients revalidate by ETag, so a
 * signed-in device and an anonymous one each get the version they were sent.
 */
class ServedManifest(val bytes: ByteArray, val etag: String)

/**
 * The manifest [login] (null for anyone) is served: the library's, plus every design its author
 * shared, plus [login]'s own private ones. Its serial adds a store revision to the library's (the
 * shared-set revision for anyone, every change for a signed-in caller), so it rises whenever either
 * changes and never falls, even once the last shared design is unshared: a client never takes it
 * for a rollback. Only while the store has never changed what the caller sees does the library's
 * manifest go out byte for byte, signature and all.
 */
fun DesignLibrary.manifestFor(
  store: UserDesignStore?,
  login: String?,
  /**
   * How often a signed-in caller with designs published from UI Builder should poll, when sooner
   * than the library's own TTL ([LiveDesigns]): those designs follow UI Builder's edits.
   */
  ttlSeconds: Long? = null,
  /**
   * Active live-publish refusals for [login] (`user:<designId>` -> reason), so clients can surface
   * why an edit in UI Builder didn't land without digging into server logs.
   */
  refusals: Map<String, String> = emptyMap(),
): ServedManifest {
  val offset = store?.let { if (login == null) it.sharedRevision else it.revision } ?: 0L
  if (store == null || (offset == 0L && refusals.isEmpty())) {
    return ServedManifest(manifestBytes, manifestEtag)
  }
  val own = login?.let(store::designs).orEmpty()
  val extra = (store.shared() + own).distinctBy { d -> d.entry }
  val live = ttlSeconds != null && own.any { it.sourceDesignId != null }
  val merged: DesignManifest =
    manifest.copy(
      serial = manifest.serial + offset,
      ttlSeconds = if (live) minOf(manifest.ttlSeconds, ttlSeconds!!) else manifest.ttlSeconds,
      designs = manifest.designs + extra.map { it.served },
      // The library's signature covers the library alone.
      signature = null,
      refusals = refusals,
    )
  val bytes = manifestJson.encodeToString(DesignManifest.serializer(), merged).encodeToByteArray()
  return ServedManifest(bytes, "\"${Sha256.hex(bytes)}\"")
}

private val manifestJson = Json { prettyPrint = true }
private val apiJson = Json {
  prettyPrint = true
  ignoreUnknownKeys = true
}

/** What `POST /api/my/designs` takes: a UI Builder design to publish as a variant of [key]. */
@Serializable
data class PublishRequest(
  val designId: String,
  /** The card design it varies: a library design's key; its own variant is ignored. */
  val key: DesignKey,
  /** The variant name it publishes under: lowercase letters, digits and dashes. */
  val variant: String,
  /**
   * A UI Builder revision to pin it at, or null for the latest. Pinned, it stays at that revision
   * ([LiveDesigns] leaves it); published without one, it follows UI Builder's edits again.
   */
  val revision: Long? = null,
  /** The devices it is made for (a boiler's dial), or null for every card of [key]. */
  val device: DeviceMatch? = null,
)

/**
 * Why [bytes] can't stand in for [base], or null when they can: they must decode, play on [profile]
 * (the app's Remote Compose profile, or a Wear widget's), and bind only values the card provides
 * (what [base] binds, or a value every home shares: [HaSharedValues]). Named values without a dot
 * are the design's own state, which a card never pushes, so they are allowed; so are the colours a
 * Wear widget host supplies (`WearM3.*`) when [profile] is the Wear widgets'. On a phone no host
 * sets a colour, so a card theme role (`WearM3.<role>` of an HA role) is allowed only when it holds
 * [theme]'s value, as [ThemeRoleColours.forTheme] writes it: the copy published for that theme.
 *
 * With [likeBase], ops outside [profile] that [base] uses too are allowed: for a template this
 * server captured as it captures the library, which the app already plays with them.
 */
fun userTemplateProblem(
  bytes: ByteArray,
  base: DecodedTemplate,
  profile: RcTargetProfile = RcTargetProfiles.ANDROIDX_EXPERIMENTAL,
  likeBase: Boolean = false,
  theme: HaTheme? = null,
): String? {
  val document = runCatching {
    RcDocumentCodec.decode(bytes, RcWireLimits())
  }
    .getOrElse {
      return "it isn't a Remote Compose document (${it.message ?: it.javaClass.simpleName})"
    }
  val tolerated = if (likeBase) base.violations.toSet() else emptySet()
  document
    .validateFor(profile)
    .firstOrNull { it.message !in tolerated }
    ?.let {
      return "it uses something the app can't play: ${it.message}"
    }
  val provided = base.bindings.map { it.name }.toSet()
  // Hosts push these standard values for every entity slot, even when the original template did
  // not read them. Limit them to slots already present in the base template.
  val slots = provided.mapNotNull { SLOT_BINDING.find(it)?.groupValues?.get(1) }.toSet()
  val standard =
    slots
      .flatMap { slot -> SLOT_VALUE_TYPES.map { (field, type) -> "$slot.$field" to type } }
      .toMap()
  val read = document.namedVariables.map { it.name.removePrefix(DesignLibrary.USER_PREFIX) }
  val unshared =
    read.filter { HaSharedValues.isShared(it) && HaSharedValues.valueOf(it) == null }.distinct()
  if (unshared.isNotEmpty()) {
    return "it reads ${unshared.sorted().joinToString()}, which no home shares. The shared " +
      "values are ${HaSharedValues.values.joinToString { it.name }}"
  }
  // The player drops a pushed value whose type the document declares differently.
  document.namedVariables
    .firstOrNull { variable ->
      HaSharedValues.valueOf(variable.name)?.let { variable.type != playerType(it.kind) } == true
    }
    ?.let {
      val value = HaSharedValues.valueOf(it.name)!!
      return "it reads ${value.name} as the wrong type: it's a ${value.kind.name.lowercase()}"
    }
  document.namedVariables
    .firstOrNull { variable ->
      val bare = variable.name.removePrefix(DesignLibrary.USER_PREFIX)
      val type =
        standard[bare]
          ?: if (bare == HaCellSize.WIDTH_DP || bare == HaCellSize.HEIGHT_DP) {
            RcNamedVariable.FLOAT_TYPE
          } else null
      type != null && type != variable.type
    }
    ?.let {
      return "it reads ${it.name.removePrefix(DesignLibrary.USER_PREFIX)} as the wrong type"
    }
  val themed =
    theme
      ?.let { HaNamedRoleColors - ThemeRoleColours.unthemedRoleColours(document, it).toSet() }
      .orEmpty()
  val unknown =
    read
      .filter { '.' in it && it !in provided && it !in standard }
      .filterNot { it in themed }
      .filterNot { HaSharedValues.valueOf(it) != null }
      .filterNot {
        profile == RcTargetProfiles.WEAR_WIDGETS &&
          (it.startsWith(WEAR_HOST_COLOURS) || it in WEAR_HOST_FRAME)
      }
      // The display's state, not the card's data: written by the host that knows it, the
      // document's own value otherwise (docs/architecture/ambient-mode.md).
      .filterNot { it == RcAmbientValue }
      // The cell dimensions written by every host when present, falling back to the document's
      // own default otherwise (PhotoWithControls responsive layout).
      .filterNot { it == HaCellSize.WIDTH_DP || it == HaCellSize.HEIGHT_DP }
      // The binding recipe the document carries for its host to read (a cover's position, a
      // thermostat's temperatures), never a value pushed into it.
      .filterNot { it == CardBindingRecipe.BINDING }
      .distinct()
      .sorted()
  if (unknown.isNotEmpty()) {
    return "it reads values this card doesn't provide: ${unknown.joinToString()}"
  }
  return null
}

/** The card palette [key]'s theme draws in, or null for a theme the templates don't name. */
private fun paletteOf(key: DesignKey): HaTheme? = runCatching {
  CardDesignTemplates.paletteOf(key)
}
  .getOrNull()

private val SLOT_BINDING = Regex("^([a-z_]+\\.s[0-9]+)\\.")
private val SLOT_VALUE_TYPES =
  mapOf(
    "state" to RcNamedVariable.STRING_TYPE,
    "name" to RcNamedVariable.STRING_TYPE,
    "is_on" to RcNamedVariable.INT_TYPE,
    "is_available" to RcNamedVariable.INT_TYPE,
    "state_int" to RcNamedVariable.INT_TYPE,
    "status" to RcNamedVariable.INT_TYPE,
    "last_changed" to RcNamedVariable.INT_TYPE,
    "last_changed_offset" to RcNamedVariable.INT_TYPE,
    "numeric_state" to RcNamedVariable.FLOAT_TYPE,
  )

/**
 * Whether [bytes] reads the host's ambient flag ([RcAmbientValue]), so it draws its ambient look on
 * an always-on watch. Not a problem when it doesn't: the watch still holds its values between
 * ambient updates, and the design keeps its interactive look. False when it doesn't decode.
 */
fun readsHostAmbient(bytes: ByteArray): Boolean =
  runCatching { RcDocumentCodec.decode(bytes, RcWireLimits()) }
    .getOrNull()
    ?.namedVariables
    ?.any { it.name.removePrefix(DesignLibrary.USER_PREFIX) == RcAmbientValue } == true

/** The named variable type a host pushes a shared value of [kind] as: a flag is an int. */
private fun playerType(kind: HaSharedValues.Kind): Int =
  when (kind) {
    HaSharedValues.Kind.Text -> RcNamedVariable.STRING_TYPE
    HaSharedValues.Kind.Bool -> RcNamedVariable.INT_TYPE
    HaSharedValues.Kind.Float -> RcNamedVariable.FLOAT_TYPE
  }

/** The named colours a Glance Wear widget host supplies (Remote Material 3's). */
private const val WEAR_HOST_COLOURS = "WearM3."

/**
 * The container frame a Wear widget exported with `hostFrame: device` leaves to the watch: exactly
 * the values the watch's `WearWidgetTemplate` writes its own host's into, and nothing else under
 * their prefix.
 */
private val WEAR_HOST_FRAME =
  setOf(
    "wear.container.horizontal_padding",
    "wear.container.vertical_padding",
    "wear.container.corner_radius",
  )

private val VARIANT = Regex("[a-z0-9][a-z0-9-]{0,39}")

/**
 * A person's own designs, signed in with GitHub (a browser session, or the app's device token):
 * - `GET /api/my/designs` lists them; `POST /api/my/designs` publishes a UI Builder design as a
 *   private variant of a library design; `POST /api/my/designs/<sha>/share` shares or unshares one
 *   (`{"shared": true}`). Only a design they own or edit in UI Builder, or one this server made for
 *   them, publishes; it publishes for its card in each theme of its card style.
 * - `GET /api/my/publications` lists their publications by stable id ([Publication.id]), each with
 *   its kept revisions and whether it is pinned ([PublicationHistory]); `GET
 *   /api/my/publications/<id>` is one; `POST /api/my/publications/<id>/restore` (`{"to": "<kept
 *   revision>"}`) serves a kept revision again and pins it there; `POST
 *   /api/my/publications/<id>/follow` unpins it, so it follows UI Builder's latest revision again
 *   ([LiveDesigns]).
 * - `GET /api/my/studio` lists the UI Builder designs this server made for them and the ones they
 *   own or edit in UI Builder: what the app's card studio publishes.
 * - `POST /api/my/device-token` mints the token the app sends as `Authorization: Bearer`.
 * - `/my` is the same for a browser: the designs, share buttons and a device token to copy, and
 *   `/my/publications/<id>` each publication's kept revisions to restore. The app signs itself in
 *   instead ([AppSignIn]).
 *
 * Shared designs join everyone's manifest; private ones only their author's.
 */
fun Route.userDesignRoutes(
  holder: LibraryHolder,
  store: UserDesignStore,
  uiBuilder: UiBuilderIntegration?,
  github: GithubAuth,
  live: LiveDesigns? = null,
) {
  /** Answers 403 to a POST another host's page sent ([isCrossOrigin]); true when it did. */
  suspend fun ApplicationCall.refusedCrossOrigin(): Boolean =
    isCrossOrigin().also {
      if (it) respondText("same-origin request required", status = HttpStatusCode.Forbidden)
    }

  suspend fun ApplicationCall.requireUser(): String? =
    github.user(this)
      ?: run {
        respondText("sign in with GitHub first", status = HttpStatusCode.Unauthorized)
        null
      }

  get("/api/my/designs") {
    val login = call.requireUser() ?: return@get
    // What Home Assistant's account-designs proxy reads: at UI Builder's latest revision too.
    live?.refresh(login)
    val designs =
      store.designs(login).map { design ->
        val refusal = live?.refusalFor(login, design.entry.key, design.entry.device)
        if (refusal != null) design.copy(refusal = refusal) else design
      }
    call.respondJson(
      apiJson.encodeToString(ListSerializer(UserDesign.serializer()), designs),
    )
  }

  // The UI Builder designs this server opened for them (the app's card studio, a seeded schema or
  // fork) and the ones they own or edit there themselves, newest first: what the app offers to
  // publish for a card. A design in both is listed once, as this server recorded it.
  get("/api/my/studio") {
    val login = call.requireUser() ?: return@get
    val made = store.made(login)
    val builder =
      uiBuilder?.client?.designsFor(login)?.getOrElse {
        return@get call.respondText(
          "UI Builder couldn't list your designs: ${it.message}",
          status = HttpStatusCode.BadGateway,
        )
      }
    val designs =
      (made + builder.orEmpty())
        .distinctBy { it.designId }
        .sortedByDescending { it.createdAtEpochMs }
    call.respondJson(apiJson.encodeToString(ListSerializer(MadeDesign.serializer()), designs))
  }

  post("/api/my/designs") {
    if (call.refusedCrossOrigin()) return@post
    val login = call.requireUser() ?: return@post
    val request = runCatching {
      apiJson.decodeFromString(PublishRequest.serializer(), call.receiveText())
    }
      .getOrElse {
        return@post call.respondText(
          "bad request: ${it.message}",
          status = HttpStatusCode.BadRequest,
        )
      }
    when (val result = publish(holder.current(), store, uiBuilder, login, request)) {
      is Published.Done -> {
        live?.clearRefusal(login, result.design.entry.key, result.design.entry.device)
        call.respondJson(
          apiJson.encodeToString(UserDesign.serializer(), result.design),
          HttpStatusCode.Created,
        )
      }
      is Published.Refused -> call.respondText(result.message, status = result.status)
    }
  }

  post("/my/designs") {
    if (call.refusedCrossOrigin()) return@post
    val login = github.login(call) ?: return@post call.respondRedirect(github.signInPath("/my"))
    val form = call.receiveParameters()
    val library = holder.current()
    val base = library.design(form["base"].orEmpty().trim())
    val result =
      if (base == null) {
        Published.Refused(HttpStatusCode.UnprocessableEntity, "No card design with that id.")
      } else {
        publish(
          library,
          store,
          uiBuilder,
          login,
          PublishRequest(
            designId = form["designId"].orEmpty().trim(),
            key = base.key,
            variant = form["variant"].orEmpty().trim(),
            device = deviceMatchOf(form::get),
          ),
        )
      }
    call.response.header(HttpHeaders.CacheControl, "no-store")
    when (result) {
      is Published.Done -> {
        live?.clearRefusal(login, result.design.entry.key, result.design.entry.device)
        call.respondRedirect("/my")
      }
      is Published.Refused ->
        call.respondText(
          MyPage.html(
            login,
            store.designs(login),
            token = null,
            problem = result.message,
            publicationOf = store::publicationOf,
            refusalOf = { live?.refusalFor(login, it.entry.key, it.entry.device) },
          ),
          ContentType.Text.Html,
          result.status,
        )
    }
  }

  post("/api/my/designs/{sha}/share") {
    if (call.refusedCrossOrigin()) return@post
    val login = call.requireUser() ?: return@post
    val shared = runCatching {
      apiJson.decodeFromString(ShareRequest.serializer(), call.receiveText()).shared
    }
      .getOrElse {
        return@post call.respondText("bad request", status = HttpStatusCode.BadRequest)
      }
    val design =
      store.share(login, call.parameters["sha"].orEmpty(), shared) ?: return@post call.notFound()
    call.respondJson(apiJson.encodeToString(UserDesign.serializer(), design))
  }

  // A person's publications ([Publication]), by their stable id: kept revisions, pin and restore.
  get("/api/my/publications") {
    val login = call.requireUser() ?: return@get
    live?.refresh(login)
    call.respondJson(
      apiJson.encodeToString(
        ListSerializer(PublicationHistory.serializer()),
        store.publications(login).map {
          historyOf(store, it, live?.refusalFor(login, it.key, it.device))
        },
      ),
    )
  }

  get("/api/my/publications/{id}") {
    val login = call.requireUser() ?: return@get
    val publication =
      store.publicationById(login, call.parameters["id"].orEmpty()) ?: return@get call.notFound()
    call.respondJson(
      apiJson.encodeToString(
        PublicationHistory.serializer(),
        historyOf(store, publication, live?.refusalFor(login, publication.key, publication.device)),
      ),
    )
  }

  post("/api/my/publications/{id}/restore") {
    if (call.refusedCrossOrigin()) return@post
    val login = call.requireUser() ?: return@post
    val to = runCatching {
      apiJson.decodeFromString(RestoreRequest.serializer(), call.receiveText()).to
    }
      .getOrElse {
        return@post call.respondText("bad request", status = HttpStatusCode.BadRequest)
      }
    when (
      val result =
        restore(store, uiBuilder, login, call.parameters["id"].orEmpty(), to)
          ?: return@post call.notFound()
    ) {
      is Published.Done -> {
        live?.clearRefusal(login, result.design.entry.key, result.design.entry.device)
        call.respondJson(apiJson.encodeToString(UserDesign.serializer(), result.design))
      }
      is Published.Refused -> call.respondText(result.message, status = result.status)
    }
  }

  post("/api/my/publications/{id}/follow") {
    if (call.refusedCrossOrigin()) return@post
    val login = call.requireUser() ?: return@post
    val id = call.parameters["id"].orEmpty()
    store.follow(login, id) ?: return@post call.notFound()
    // Brought to the latest now, in the answer when the export is quick.
    live?.refresh(login, force = true)
    val now = store.publicationById(login, id) ?: return@post call.notFound()
    call.respondJson(
      apiJson.encodeToString(
        PublicationHistory.serializer(),
        historyOf(store, now, live?.refusalFor(login, now.key, now.device)),
      ),
    )
  }

  post("/api/my/device-token") {
    if (call.refusedCrossOrigin()) return@post
    // Only a browser session mints one: a device token can't mint its successor.
    val login =
      github.login(call)
        ?: return@post call.respondText(
          "sign in with GitHub first",
          status = HttpStatusCode.Unauthorized,
        )
    call.respondJson("""{"token":"${github.deviceToken(login)}"}""")
  }

  get("/my") {
    val login = github.login(call) ?: return@get call.respondRedirect(github.signInPath("/my"))
    call.response.header(HttpHeaders.CacheControl, "no-store")
    call.respondText(
      MyPage.html(
        login,
        store.designs(login),
        token = null,
        publicationOf = store::publicationOf,
        refusalOf = { live?.refusalFor(login, it.entry.key, it.entry.device) },
      ),
      ContentType.Text.Html,
    )
  }

  post("/my/device-token") {
    if (call.refusedCrossOrigin()) return@post
    val login = github.login(call) ?: return@post call.respondRedirect(github.signInPath("/my"))
    call.response.header(HttpHeaders.CacheControl, "no-store")
    call.respondText(
      MyPage.html(
        login,
        store.designs(login),
        token = github.deviceToken(login),
        publicationOf = store::publicationOf,
        refusalOf = { live?.refusalFor(login, it.entry.key, it.entry.device) },
      ),
      ContentType.Text.Html,
    )
  }

  get("/my/publications/{id}") {
    val login = github.login(call) ?: return@get call.respondRedirect(github.signInPath("/my"))
    val publication =
      store.publicationById(login, call.parameters["id"].orEmpty()) ?: return@get call.notFound()
    call.response.header(HttpHeaders.CacheControl, "no-store")
    call.respondText(
      MyPage.history(
        login,
        publication.id,
        historyOf(store, publication, live?.refusalFor(login, publication.key, publication.device)),
      ),
      ContentType.Text.Html,
    )
  }

  post("/my/publications/{id}/restore") {
    if (call.refusedCrossOrigin()) return@post
    val login = github.login(call) ?: return@post call.respondRedirect(github.signInPath("/my"))
    val id = call.parameters["id"].orEmpty()
    val to = call.receiveParameters()["to"].orEmpty()
    when (val result = restore(store, uiBuilder, login, id, to) ?: return@post call.notFound()) {
      is Published.Done -> {
        live?.clearRefusal(login, result.design.entry.key, result.design.entry.device)
        call.respondRedirect("/my/publications/$id")
      }
      is Published.Refused -> call.respondText(result.message, status = result.status)
    }
  }

  post("/my/publications/{id}/follow") {
    if (call.refusedCrossOrigin()) return@post
    val login = github.login(call) ?: return@post call.respondRedirect(github.signInPath("/my"))
    val id = call.parameters["id"].orEmpty()
    store.follow(login, id) ?: return@post call.notFound()
    live?.refresh(login, force = true)
    call.respondRedirect("/my/publications/$id")
  }

  post("/my/designs/{sha}/share") {
    if (call.refusedCrossOrigin()) return@post
    val login = github.login(call) ?: return@post call.respondRedirect(github.signInPath("/my"))
    val shared = call.receiveParameters()["shared"] == "true"
    store.share(login, call.parameters["sha"].orEmpty(), shared) ?: return@post call.notFound()
    call.respondRedirect("/my")
  }
}

@Serializable private data class ShareRequest(val shared: Boolean)

@Serializable private data class RestoreRequest(val to: String)

/**
 * Restore kept revision [to] of [login]'s publication [id] ([UserDesignStore.restore]), checked as
 * a publish is: only while they may still publish its UI Builder design ([mayPublish]). Null when
 * they have no such publication or kept revision.
 */
private suspend fun restore(
  store: UserDesignStore,
  uiBuilder: UiBuilderIntegration?,
  login: String,
  id: String,
  to: String,
): Published? {
  val kept = store.publicationById(login, id)?.history?.firstOrNull { it.id == to } ?: return null
  kept.sourceDesignId?.let { designId ->
    val client =
      uiBuilder?.client
        ?: return Published.Refused(
          HttpStatusCode.ServiceUnavailable,
          "This server has no UI Builder.",
        )
    mayPublish(client, store, login, designId)?.let {
      return Published.Refused(HttpStatusCode.Forbidden, it)
    }
  }
  return store.restore(login, id, to)?.let(Published::Done)
}

/**
 * What `GET /api/my/publications/<id>` answers (and `GET /api/my/publications`, one each): one
 * publication ([Publication]) by its stable [id], keyed in its card style, whether it is [pinned],
 * and the revisions it keeps, newest first.
 */
@Serializable
data class PublicationHistory(
  val id: String,
  val key: DesignKey,
  val device: DeviceMatch? = null,
  val pinned: Boolean = false,
  val revisions: List<KeptRevision> = emptyList(),
  val refusal: LiveDesignRefusal? = null,
)

/**
 * One kept revision of a publication: [id] is what `restore` takes (`{"to": id}`); [sha256] its
 * first card design, and [current] whether the publication serves it now.
 */
@Serializable
data class KeptRevision(
  val id: String,
  val sourceDesignId: String? = null,
  val revision: Long? = null,
  val publishedAtEpochMs: Long = 0,
  val sha256: String? = null,
  val current: Boolean = false,
)

private fun historyOf(
  store: UserDesignStore,
  publication: Publication,
  refusal: LiveDesignRefusal? = null,
): PublicationHistory {
  val current = store.currentRevisionId(publication)
  return PublicationHistory(
    id = publication.id,
    key = publication.key,
    device = publication.device,
    pinned = publication.pinned,
    revisions =
      publication.history.reversed().map { kept ->
        KeptRevision(
          id = kept.id,
          sourceDesignId = kept.sourceDesignId,
          revision = kept.revision,
          publishedAtEpochMs = kept.publishedAtEpochMs,
          sha256 = kept.designs.firstOrNull { it.wearOf == null }?.entry?.sha256,
          current = kept.id == current,
        )
      },
    refusal = refusal,
  )
}

private suspend fun ApplicationCall.respondJson(
  text: String,
  status: HttpStatusCode = HttpStatusCode.OK,
) {
  response.header(HttpHeaders.CacheControl, "no-store")
  respondText(text, ContentType.Application.Json, status)
}

/** `/my`: a signed-in person's designs, with share buttons and a device token for the app. */
object MyPage {
  fun html(
    login: String,
    designs: List<UserDesign>,
    token: String?,
    problem: String? = null,
    /** The publication a design belongs to ([UserDesignStore.publicationOf]). */
    publicationOf: (UserDesign) -> Publication? = { null },
    /** The latest live-publish refusal for a design's publication, or null. */
    refusalOf: (UserDesign) -> LiveDesignRefusal? = { null },
  ): String = buildString {
    val esc = Pages::esc
    append("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">")
    append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
    append("<title>My designs</title></head><body>")
    append("<h1>My designs</h1><p>Signed in as ${esc(login)}.</p>")
    append("<h2>The app</h2>")
    if (token == null) {
      append(
        "<p>Your private designs show in harc once it is signed in: in harc's settings, " +
          "under the design server, sign in with GitHub. Or make a device token to paste there.</p>",
      )
      append(
        "<form method=\"post\" action=\"/my/device-token\"><button>Create a device token</button></form>",
      )
    } else {
      append("<p>Paste this into harc's settings, under the design server. Keep it private.</p>")
      append("<pre id=\"device-token\">${esc(token)}</pre>")
    }
    append("<h2>Publish</h2>")
    problem?.let { append("<p role=\"alert\">${esc(it)}</p>") }
    append("<form method=\"post\" action=\"/my/designs\">")
    append("<label>UI Builder design id <input name=\"designId\" required></label> ")
    append(
      "<label>Card design it varies (from /designs/&lt;id&gt;) <input name=\"base\" required></label> ",
    )
    append(
      "<label>Variant name <input name=\"variant\" pattern=\"[a-z0-9][a-z0-9-]{0,39}\" required></label> ",
    )
    append("<fieldset><legend>Only for one kind of device (optional)</legend>")
    append("<label>Integration <input name=\"integration\" placeholder=\"vaillant\"></label> ")
    append("<label>Manufacturer <input name=\"manufacturer\"></label> ")
    append("<label>Model <input name=\"model\" placeholder=\"ecoTEC*\"></label></fieldset>")
    append("<button>Publish privately</button></form>")
    append("<h2>Published</h2>")
    if (designs.isEmpty()) {
      append("<p>Nothing yet. Publish a design from UI Builder or the app's card studio.</p>")
    } else {
      append(
        "<table><tr><th>Card</th><th>Variant</th><th>Device</th><th>Theme</th><th>Revision</th>" +
          "<th>Shared</th><th></th></tr>",
      )
      for (design in designs) {
        val key = design.entry.key
        val next = !design.shared
        val device =
          design.entry.device?.let {
            listOfNotNull(it.integration, it.manufacturer, it.model).joinToString(" ")
          } ?: "any"
        val card = key.cardType + (key.container?.let { " (Wear widget, $it)" } ?: "")
        append("<tr><td>${esc(card)}")
        if (design.readsAmbient == false) {
          append(
            "<br><small class=\"ambient-note\">Doesn't read <code>$RcAmbientValue</code>: keeps " +
              "its interactive look on an always-on watch.</small>",
          )
        }
        append("</td><td>${esc(key.variant)}</td>")
        append("<td>${esc(device)}</td>")
        append("<td>${esc(key.theme)}</td>")
        val revision = design.revision?.let { "r$it" } ?: "–"
        val publication = publicationOf(design)
        val follows =
          when {
            design.sourceDesignId == null -> ""
            publication?.pinned == true -> " · pinned"
            else -> " · follows UI Builder"
          }
        append("<td>${esc(revision + follows)}")
        refusalOf(design)?.let { refusal ->
          append(
            "<br><small class=\"live-refusal\" role=\"alert\">" +
              "r${refusal.revision} couldn't publish: ${esc(refusal.message)}</small>",
          )
        }
        publication?.let {
          append("<br><a href=\"/my/publications/${esc(it.id)}\">Previous versions</a>")
        }
        append("</td>")
        append("<td>${if (design.shared) "yes" else "no"}</td><td>")
        append("<form method=\"post\" action=\"/my/designs/${design.entry.sha256}/share\">")
        append("<input type=\"hidden\" name=\"shared\" value=\"$next\">")
        append("<button>${if (next) "Share" else "Stop sharing"}</button></form></td></tr>")
      }
      append("</table>")
    }
    append("</body></html>")
  }

  /**
   * `/my/publications/<id>`: the revisions publication [id] keeps, newest first, each with a button
   * to restore it (which pins it), and one to follow UI Builder's latest revision again while
   * pinned.
   */
  fun history(login: String, id: String, history: PublicationHistory): String = buildString {
    val esc = Pages::esc
    val key = history.key
    append("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">")
    append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
    append("<title>Previous versions</title></head><body>")
    append("<p><a href=\"/my\">My designs</a> · signed in as ${esc(login)}</p>")
    append("<h1>Previous versions</h1>")
    val device =
      history.device?.let {
        listOfNotNull(it.integration, it.manufacturer, it.model).joinToString(" ")
      }
    append(
      "<p>${esc(key.cardType)}, variant ${esc(key.variant)}, ${esc(key.theme)} style" +
        (device?.let { ", for ${esc(it)}" } ?: "") +
        ".</p>",
    )
    if (history.pinned) {
      append(
        "<p id=\"pinned\">Pinned: it stays at this revision when the design changes in UI " +
          "Builder.</p>",
      )
      append("<form method=\"post\" action=\"/my/publications/${esc(id)}/follow\">")
      append("<button>Follow the latest UI Builder revision</button></form>")
    } else {
      append("<p id=\"following\">Follows the latest UI Builder revision.</p>")
    }
    history.refusal?.let { refusal ->
      append(
        "<p id=\"live-refusal\" role=\"alert\">Latest edit (r${refusal.revision}) couldn't " +
          "publish: ${esc(refusal.message)}</p>",
      )
    }
    if (history.revisions.isEmpty()) {
      append("<p>No earlier versions kept yet. The next publish keeps this one.</p>")
    } else {
      append(
        "<p>The last ${UserDesignStore.MAX_HISTORY} published versions are kept. Restoring one " +
          "pins it, so a later edit in UI Builder doesn't replace it.</p>",
      )
      append("<table><tr><th>Revision</th><th>Published</th><th></th></tr>")
      for (kept in history.revisions) {
        val revision = kept.revision?.let { "r$it" } ?: "–"
        val design = kept.sourceDesignId?.let { " of ${esc(it)}" }.orEmpty()
        val at = java.time.Instant.ofEpochMilli(kept.publishedAtEpochMs).toString()
        append("<tr><td>${esc(revision)}$design</td><td>${esc(at)}</td><td>")
        if (kept.current) {
          append("Current")
        } else {
          append("<form method=\"post\" action=\"/my/publications/${esc(id)}/restore\">")
          append("<input type=\"hidden\" name=\"to\" value=\"${esc(kept.id)}\">")
          append("<button>Restore</button></form>")
        }
        append("</td></tr>")
      }
      append("</table>")
    }
    append("</body></html>")
  }
}

internal sealed interface Published {
  class Done(val design: UserDesign) : Published

  /**
   * Not published, with why. [final] when the design itself is the reason (it plays or binds what
   * the card can't) and the same revision would be refused again; otherwise (UI Builder down, busy,
   * or unable to say who edits it) the same request may publish later.
   */
  class Refused(val status: HttpStatusCode, val message: String, val final: Boolean = false) :
    Published
}

/**
 * Publish [request] as [login]'s design, private: check they may edit the UI Builder design
 * ([mayPublish]), turn it into a template ([templates]) for the library design it varies and for
 * that design in the other themes of its card style (light and dark; Classic in every app palette),
 * check each can stand in for its base ([userTemplateProblem]) and store them. One design id covers
 * them all, so a card switched to it keeps it when the dashboard changes mode or palette.
 */
internal suspend fun publish(
  library: DesignLibrary,
  store: UserDesignStore,
  uiBuilder: UiBuilderIntegration?,
  login: String,
  request: PublishRequest,
  /**
   * Whether the publication stays at this revision ([Publication.pinned]): when the request names
   * one. [LiveDesigns] publishes the latest revision without pinning it.
   */
  pin: Boolean = request.revision != null,
  /**
   * Checked with the store locked, just before it changes: when false nothing is stored. A live
   * publish passes [UserDesignStore.follows], so a restore or pinned publish made while it exported
   * isn't overwritten.
   */
  onlyIf: ((UserDesignStore) -> Boolean)? = null,
): Published {
  val integration =
    uiBuilder
      ?: return Published.Refused(
        HttpStatusCode.ServiceUnavailable,
        "This server has no UI Builder.",
      )
  val client = integration.client
  if (!VARIANT.matches(request.variant) || request.variant == DesignKey.DEFAULT_VARIANT) {
    return Published.Refused(
      HttpStatusCode.BadRequest,
      "A variant is 1-40 lowercase letters, digits and dashes, and not \"default\".",
    )
  }
  if (request.device != null && request.device.normalized().specificity == 0) {
    return Published.Refused(HttpStatusCode.BadRequest, "A device match needs at least one field.")
  }
  if (request.designId.isBlank()) {
    return Published.Refused(HttpStatusCode.BadRequest, "Name the UI Builder design to publish.")
  }
  val baseKey = request.key.copy(variant = DesignKey.DEFAULT_VARIANT)
  val base =
    library.designs.firstOrNull { it.key == baseKey }
      ?: return Published.Refused(
        HttpStatusCode.UnprocessableEntity,
        "No library design for that key to vary.",
      )
  mayPublish(client, store, login, request.designId)?.let {
    return Published.Refused(HttpStatusCode.Forbidden, it)
  }
  // The same card in each theme of its card style (light and dark; Classic in every app palette),
  // the requested one first: what a dashboard switches between without picking another style.
  val bases =
    listOf(base) +
      library.designs.filter {
        it !== base &&
          !it.entry.revoked &&
          it.key.cardStyle == baseKey.cardStyle &&
          it.key.copy(theme = baseKey.theme) == baseKey
      }
  val templates =
    templates(integration, request.designId, request.revision, bases.map { it.key }).getOrElse {
      // A design they made in UI Builder themselves is private to them: the operator this server
      // reads with can list it but not open it until they share it, which is one click for them.
      if (
        it is DesignUnreadableException &&
          client
            .ownerOf(request.designId)
            .getOrNull()
            .equals(UserDesignStore.authorOf(login), ignoreCase = true)
      ) {
        return Published.Refused(
          HttpStatusCode.Forbidden,
          "This server can't open ${request.designId} yet: it's private to you in UI Builder. " +
            "Share it with this server once, as a viewer, then publish again: " +
            integration.config.shareWithOperatorUrl(request.designId),
        )
      }
      return Published.Refused(HttpStatusCode.UnprocessableEntity, it.message ?: "Export failed.")
    }
  userTemplateProblem(
      templates.bytes.getValue(baseKey),
      library.decode(base),
      likeBase = templates.compiled,
      theme = paletteOf(baseKey),
    )
    ?.let {
      return Published.Refused(
        HttpStatusCode.UnprocessableEntity,
        "That design can't be published: $it",
        final = true,
      )
    }
  // Stored canonical, so a republish that only changes case replaces its earlier design.
  val device = request.device?.normalized()
  val title =
    templates.source?.get("title")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
  // Each theme's copy that can stand in for its base: the requested one first, which passed above.
  val copies = bases.mapNotNull { theme ->
    val bytes = templates.bytes[theme.key] ?: return@mapNotNull null
    // Another theme's base binds what the requested one does; one that doesn't is left out.
    if (
      theme !== base &&
        userTemplateProblem(
          bytes,
          library.decode(theme),
          likeBase = templates.compiled,
          theme = paletteOf(theme.key),
        ) != null
    ) {
      return@mapNotNull null
    }
    theme to bytes
  }
  // Its Wear widgets, from the same UI Builder revision. Best effort: a card that can't be a Wear
  // widget still publishes, and the watch draws the card's own design instead. Exported before
  // anything is stored, so the store changes all at once below.
  val wear =
    if (baseKey.surface != DesignSurface.MobileApp) emptyMap()
    else
      templates.source
        ?.let { wearWidgets(integration, request.designId, it, baseKey, library.decode(base)) }
        .orEmpty()
  // One change to the store, so nothing else (a restore, a pinned publish) lands in between: a
  // live publish checks under the same lock that the publication still follows this design.
  val design =
    synchronized(store) {
      if (onlyIf != null && !onlyIf(store)) {
        return Published.Refused(
          HttpStatusCode.Conflict,
          "That publication changed while ${request.designId} was exported.",
        )
      }
      val published = copies.map { (theme, bytes) ->
        store.publish(
          login = login,
          key = theme.key.copy(variant = request.variant),
          bytes = bytes,
          slots = theme.entry.slots,
          sourceDesignId = request.designId,
          revision = templates.revision,
          device = device,
          title = title,
          compilerVersion = UiBuilderDesignCompiler.COMPILER_VERSION,
        )
      }
      val design = published.first()
      store.publishWear(login, design, wear)
      store.record(login, design, pinned = pin)
      design
    }
  return Published.Done(design)
}

/**
 * Why [login] may not publish UI Builder design [designId], or null when they may: this server made
 * it for them (the app's card studio, a seeded schema or fork), or UI Builder says they own it or
 * edit it. The design server reads designs with UI Builder's operator token, which opens every
 * design, so this is what keeps one person's private design (their photos, say) out of another's
 * manifest.
 *
 * The owner comes from UI Builder's admin listing ([UiBuilderClient.ownerOf]), since UI Builder
 * answers `getDesignAccess` ([UiBuilderClient.editors]) only to a design's owner: asked as the
 * operator about a design a person made on ui.coo.ee, it refuses, and every such design failed
 * here. Editors still come from `getDesignAccess`, for the designs it will answer for.
 */
private suspend fun mayPublish(
  client: UiBuilderClient,
  store: UserDesignStore,
  login: String,
  designId: String,
): String? {
  if (store.madeFor(designId).equals(login, ignoreCase = true)) return null
  val actor = UserDesignStore.authorOf(login)
  val owner = client.ownerOf(designId).getOrNull()
  if (owner.equals(actor, ignoreCase = true)) return null
  val editors =
    client.editors(designId).getOrElse {
      return if (owner != null) "Only a design you own or edit in UI Builder can be published."
      else "UI Builder couldn't say who edits that design, so it can't be published."
    }
  if (editors.any { it.equals(actor, ignoreCase = true) }) return null
  return "Only a design you own or edit in UI Builder can be published."
}

/** One compile at a time: each is a composition, and a burst shouldn't starve requests. */
/** One compile at a time: a capture composes on its thread. */
internal val compiles = Executors.newSingleThreadExecutor().asCoroutineDispatcher()

/** A UI Builder design as templates by key, from one revision of it ([source]). */
private class Templates(
  val bytes: Map<DesignKey, ByteArray>,
  val revision: Long?,
  val source: JsonObject?,
  /** Captured here, as the library is, rather than exported by UI Builder. */
  val compiled: Boolean = false,
)

/**
 * [designId] as templates for [keys] (one card in each of its themes). For the phone, compiled here
 * ([UiBuilderDesignCompiler]) whenever it compiles: in dp, laid out for any width or launcher cell,
 * its pictures within the phone's budget and its buttons the card's own entity actions. UI
 * Builder's export is drawn at the pixel size it was designed at, with every picture at full size
 * (a garage photo's design exported at a megabyte), which a launcher widget refuses. Otherwise, and
 * for every other surface, UI Builder's own Remote Compose export when it serves one (the same
 * bytes for every key), else compiled here, once per key so each theme's colours are its own. A
 * failure says why, from UI Builder and from the compiler.
 */
private suspend fun templates(
  integration: UiBuilderIntegration,
  designId: String,
  revision: Long?,
  keys: List<DesignKey>,
): Result<Templates> {
  val client = integration.client
  val exported = client.exportRc(designId, revision)
  if (keys.isNotEmpty() && keys.all { it.surface == DesignSurface.MobileApp }) {
    // The revision the export is of, so both are the same design.
    compiled(integration, designId, exported.getOrNull()?.revision ?: revision, keys)
      .getOrNull()
      ?.let {
        return Result.success(it)
      }
  }
  exported.getOrNull()?.let { document ->
    // The document, for its title (what the app's design picker shows) and the Wear widgets. Best
    // effort: without it the design publishes untitled.
    val source = client.design(designId, document.revision).getOrNull()
    // One export for every theme: each theme's copy gets its own card theme colours.
    return Result.success(
      Templates(
        keys.associateWith { ThemeRoleColours.forTheme(document.bytes, it) },
        document.revision,
        source,
      ),
    )
  }
  return compiled(integration, designId, revision, keys, exported.exceptionOrNull())
}

/**
 * [designId] at [revision] compiled here for [keys] ([UiBuilderDesignCompiler]), or why it can't
 * be: what UI Builder's export failed with ([exportFailure]), when it did, and the compiler's
 * problems.
 */
private suspend fun compiled(
  integration: UiBuilderIntegration,
  designId: String,
  revision: Long?,
  keys: List<DesignKey>,
  exportFailure: Throwable? = null,
): Result<Templates> {
  val client = integration.client
  val source =
    client.design(designId, revision).getOrElse {
      return Result.failure(it)
    }
  val assets =
    source["assets"]?.jsonObject.orEmpty().keys.associateWith { key ->
      client.asset(designId, key).getOrElse {
        return Result.failure(it)
      }
    }
  val compiler = integration.compiler
  val problems = compiler.problems(source, assets.keys)
  if (problems.isNotEmpty()) {
    return Result.failure(
      IllegalStateException(
        "UI Builder couldn't export it (${exportFailure?.message}), and it can't be " +
          "built here: ${problems.joinToString("; ")}",
      ),
    )
  }
  val bytes =
    try {
      withContext(compiles) { keys.associateWith { compiler.compile(source, assets, it) } }
    } catch (e: Exception) {
      if (e is CancellationException) throw e
      return Result.failure(
        IllegalStateException("it couldn't be built here: ${e.message ?: e.javaClass.simpleName}"),
      )
    }
  return Result.success(
    Templates(
      bytes,
      source["revision"]?.jsonPrimitive?.longOrNull ?: revision,
      source,
      compiled = true,
    ),
  )
}

/**
 * The Wear widget designs of UI Builder design [source] (at the revision published), by container:
 * the design rooted on each container ([WearWidgetDesigns]), exported, and kept when it plays as a
 * Wear widget and binds what [base] does. A container whose design fails is left out.
 */
private suspend fun wearWidgets(
  integration: UiBuilderIntegration,
  designId: String,
  source: JsonObject,
  baseKey: DesignKey,
  base: DecodedTemplate,
): Map<String, ByteArray> {
  val client = integration.client
  // The UI Builder binary exporter does not handle every image scene. Fetch the same source's
  // pictures only when its export fails, then compile its fitted content without a card frame.
  var assets: Map<String, ByteArray>? = null
  return DesignKey.WEAR_CONTAINERS.mapNotNull { container ->
      val document = WearWidgetDesigns.document(source, container) ?: return@mapNotNull null
      val exported =
        client.exportRc(document).getOrNull()?.takeIf {
          userTemplateProblem(it, base, RcTargetProfiles.WEAR_WIDGETS) == null
        }
      val bytes =
        exported
          ?: run {
            val scene = WearWidgetDesigns.compilableScene(document) ?: return@mapNotNull null
            val pictures =
              assets
                ?: source["assets"]
                  ?.jsonObject
                  .orEmpty()
                  .keys
                  .associateWith { key ->
                    client.asset(designId, key).getOrNull() ?: return@mapNotNull null
                  }
                  .also { assets = it }
            try {
              withContext(compiles) {
                compileWearScene(integration.compiler, scene, pictures, baseKey)
              }
            } catch (e: CancellationException) {
              throw e
            } catch (_: Exception) {
              null
            }
          }
          ?: return@mapNotNull null
      bytes
        .takeIf { userTemplateProblem(it, base, RcTargetProfiles.WEAR_WIDGETS) == null }
        ?.let { container to it }
    }
    .toMap()
}

/** Compile fitted scene content, and refuse it if the widget player cannot play it. */
internal fun compileWearScene(
  compiler: UiBuilderDesignCompiler,
  scene: JsonObject,
  pictures: Map<String, ByteArray>,
  baseKey: DesignKey,
): ByteArray? {
  val captured =
    compiler.compile(
      scene,
      pictures,
      baseKey,
      imageBudgetBytes = UiBuilderDesignCompiler.imageBudget(DesignSurface.WearWidget),
      wearFrame = true,
    )
  val adapted =
    RcDocumentCodec.decode(captured, RcWireLimits())
      .adaptTo(
        RcTargetProfiles.WEAR_WIDGETS,
        setOf(RcApproximation.TEXT, RcApproximation.THEME_COLORS),
        RcDisplay(1f, 1f),
      )
  return if (adapted.isPlayable) RcDocumentCodec.encode(adapted.document) else null
}

/** The device match a form names (`integration`, `manufacturer`, `model`), or null for none. */
private fun deviceMatchOf(field: (String) -> String?): DeviceMatch? {
  fun value(name: String) = field(name)?.trim()?.takeIf { it.isNotEmpty() }
  return DeviceMatch(
      integration = value("integration"),
      manufacturer = value("manufacturer"),
      model = value("model"),
    )
    .takeIf { it.specificity > 0 }
}
