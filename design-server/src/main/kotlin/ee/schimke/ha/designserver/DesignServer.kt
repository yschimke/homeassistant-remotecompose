package ee.schimke.ha.designserver

import ee.schimke.ha.design.DesignCatalog
import ee.schimke.ha.designs.UiBuilderDesignCompiler
import io.ktor.http.ContentDisposition
import io.ktor.http.ContentType
import io.ktor.http.Cookie
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationStopping
import io.ktor.server.application.install
import io.ktor.server.plugins.PayloadTooLargeException
import io.ktor.server.plugins.autohead.AutoHeadResponse
import io.ktor.server.plugins.bodylimit.RequestBodyLimit
import io.ktor.server.plugins.defaultheaders.DefaultHeaders
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.header
import io.ktor.server.request.path
import io.ktor.server.request.queryString
import io.ktor.server.request.receiveParameters
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondRedirect
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.options
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import java.io.File
import java.net.URI
import java.security.MessageDigest
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * The library a running server serves: reloaded when `manifest.json` changes on disk (checked at
 * most every [checkIntervalMs]), so a regenerated library goes live without a restart. A library
 * that fails to load keeps the previous one serving.
 */
class LibraryHolder(
  val dir: File,
  private val checkIntervalMs: Long = 5_000,
  private val clock: () -> Long = System::currentTimeMillis,
  /** The channel this library is served on ([LibraryChannels]). */
  val paths: LibraryPaths = LibraryPaths.Main,
) {
  @Volatile private var library: DesignLibrary = DesignLibrary.load(dir, paths)
  @Volatile private var loadedModified = manifestModified()
  @Volatile private var checkedAt = clock()

  /** Designs captured on request beside this library ([DesignGenerators]). */
  val generator: DesignGenerator by lazy { DesignGenerator(this) }

  fun current(): DesignLibrary {
    val now = clock()
    if (now - checkedAt >= checkIntervalMs) {
      checkedAt = now
      reloadIfChanged()
    }
    return library
  }

  /**
   * Loads the library on disk now if it changed, rather than at the next check: a publish
   * ([LibraryChannels.install]) answers with what it serves.
   */
  @Synchronized
  fun reloadIfChanged() {
    val modified = manifestModified()
    if (modified == loadedModified) return
    runCatching { DesignLibrary.load(dir, paths) }
      .onSuccess {
        library = it
        loadedModified = modified
      }
      .onFailure {
        System.err.println("design library reload failed, keeping the old one: ${it.message}")
      }
  }

  /**
   * The library's version on disk: the manifest's and the catalog's times, so a catalog written
   * after its manifest is still picked up. The generator replaces the whole directory at once.
   */
  private fun manifestModified(): Long =
    maxOf(
      File(dir, DesignLibrary.MANIFEST).lastModified(),
      File(dir, DesignCatalog.PATH).lastModified(),
    )
}

/**
 * Routes:
 * - `/designs/v1/manifest.json`, `/designs/v1/blobs/<sha256>.rc` — the client protocol
 *   (`DesignRepository`): point the app's design server URL at `<host>/designs/v1`. The manifest
 *   revalidates by ETag; blobs are content-addressed and immutable.
 * - `/designs/v1/designs?cardType=&style=&variant=&author=` (and `surface`, `shape`, `theme`) — the
 *   designs matching those tags ([DesignQuery]) and every tag's values, so a client can fetch what
 *   it needs instead of the whole manifest.
 * - `POST /designs/v1/generate` with a `DesignKey` — the design for that key: the library's, or
 *   captured on the JVM now ([DesignGenerator]), its blob then served beside the library's.
 * - `/designs/v1/catalog.json`, `/designs/v1/previews/...` — the browser's data.
 * - `/designs/v1/fonts/fonts.json`, `/designs/v1/fonts/<file>` — the fonts designs name
 * - `POST /designs/v1/filters/bitmap-fonts?host=…` — a document with its card fonts drawn from
 *   embedded bitmap fonts, for a widget host that can't load fonts (WidgetFilters) ([CardFonts]),
 *   which the app fetches with its designs.
 * - `/` — the app's front page ([Landing]); `/site/<name>` — its pictures.
 * - `/designs`, `/designs/<id>` — the template browser; `/api/designs[/<id>]` — the same as JSON.
 * - `/designs/v1/channels/<channel>/...` — the same protocol for a pull request's preview, and
 *   `/api/library/channels[/<channel>]` to list, publish and drop channels ([LibraryChannels]);
 *   `/designs?channel=<channel>` browses one.
 * - `/embed/v1/ha-card.js`, `/embed/v1/rc-player.js` — the card embed and its player;
 *   `/embed/v1/demo.html` — its demo page (docs/architecture/card-embedding.md). The embed reads
 *   the manifest and blobs from other origins, so those, like the scripts, allow any origin: they
 *   hold no user data.
 * - `/designs/v1/info` (and each channel's) — what this server serves ([ServerInfo]).
 * - `/healthz`.
 */
fun Application.designServer(
  holder: LibraryHolder,
  uiBuilder: UiBuilderIntegration? = null,
  github: GithubAuth? = null,
  site: SiteConfig = SiteConfig(),
  /** Designs people published; with GitHub sign-in it also serves `/my` and `/api/my/...`. */
  userDesigns: UserDesignStore? = null,
  /** Anonymous template usage: counts fetches and takes reports ([UsageStats]). */
  usage: UsageStats? = null,
  /** GitHub logins that may read `/stats/templates`; empty serves it to nobody. */
  statsUsers: Set<String> = emptySet(),
  /** GitHub logins that may edit the library's card designs ([LibrarySources]). */
  libraryEditors: Set<String> = emptySet(),
  /** Every channel's library ([LibraryChannels]); by default only [holder], read-only. */
  channels: LibraryChannels = LibraryChannels(null, holder.dir, readOnlyMain = holder),
  /** The bearer token that may publish libraries to [channels]; null turns publishing off. */
  publishToken: String? = null,
  /**
   * How often edits to the library's designs in UI Builder are published to `main`
   * ([LibraryEditPublisher]); 0 never. Needs UI Builder and a library store.
   */
  editPollMs: Long = 0,
  /** Keeps `main` a copy of another server's library ([LibraryMirror]), every [mirrorPollMs]. */
  mirror: LibraryMirror? = null,
  mirrorPollMs: Long = 60 * 60 * 1000,
  /**
   * Where a `google:` family's glyphs come from ([GlyphRanges]); null serves only its own faces.
   */
  googleFonts: GoogleFonts? = null,
  /** Draws `watchface` cards from published Wear OS faces ([WatchFaces]); null refuses them. */
  watchFaces: WatchFaces? = null,
  /** This build's release, for `<base>/info`; null when it wasn't built with one. */
  version: String? = null,
  /** The Android apps that may open [PREVIEW_LINK_PATH] links ([previewLinkRoutes]). */
  appLinks: List<AppLinkTarget> = emptyList(),
  /**
   * Where agents' `put_card_asset` fetches pictures named by digest ([AgentAssetSources]); null
   * reads only from [uiBuilder], fetching no URLs.
   */
  agentAssets: AgentAssetSources? = null,
  /**
   * Keep each signed-in person's published UI Builder designs at UI Builder's latest revision as
   * their manifest and design list are read ([LiveDesigns]). Needs UI Builder and the user store.
   */
  liveDesigns: Boolean = false,
  /** How often one person's live designs are checked against UI Builder ([LiveDesigns]). */
  liveDesignsCheckMs: Long = LiveDesigns.CHECK_EVERY_MS,
) {
  val live =
    if (liveDesigns && uiBuilder != null && userDesigns != null && github != null)
      LiveDesigns(holder, userDesigns, uiBuilder, this, checkEveryMs = liveDesignsCheckMs)
    else null
  install(DefaultHeaders)
  install(AutoHeadResponse)
  // Refuses a body over the cap before it is buffered: by its Content-Length up front, or while it
  // streams in. Routes still apply their own, smaller caps.
  install(RequestBodyLimit) {
    bodyLimit { call ->
      // A published library bundle (LibraryChannels) is the one large upload.
      if (call.request.path().startsWith(LIBRARY_CHANNELS_PATH)) LibraryChannels.MAX_LIBRARY_BYTES
      else MAX_REQUEST_BODY_BYTES
    }
  }
  install(StatusPages) {
    exception<PayloadTooLargeException> { call, _ ->
      call.respondText("request body too large", status = HttpStatusCode.PayloadTooLarge)
    }
    exception<Throwable> { call, cause ->
      call.application.environment.log.error("request failed", cause)
      call.respondText("internal error", status = HttpStatusCode.InternalServerError)
    }
  }
  if (usage != null) {
    val flusher = launch {
      while (true) {
        delay(USAGE_FLUSH_MS)
        runCatching { usage.flush() }
      }
    }
    monitor.subscribe(ApplicationStopping) {
      flusher.cancel()
      runCatching { usage.flush() }
    }
  }
  val librarySources = LibrarySources(holder, uiBuilder, libraryEditors)
  val generators = DesignGenerators()
  val generator = generators.of(holder)
  if (uiBuilder != null && channels.publishable && editPollMs > 0) {
    val edits = LibraryEditPublisher(channels, librarySources).start(this, editPollMs)
    monitor.subscribe(ApplicationStopping) { edits.cancel() }
  }
  if (mirror != null) {
    val mirroring = mirror.start(this, mirrorPollMs)
    monitor.subscribe(ApplicationStopping) { mirroring.cancel() }
  }
  routing {
    if (usage != null) usageRoutes(usage, github, statsUsers)
    librarySourceRoutes(librarySources, uiBuilder, github)
    dashboardStudioRoutes(uiBuilder, github)
    demoSite(File(System.getenv("WASM_SITE_DIR") ?: "/app/wasm"))
    val guide = AgentGuide(holder, uiBuilder?.compiler ?: previewCompiler, generator)
    val agentRelay =
      AgentRelay(
        AgentDesignSessions(),
        DashboardAgentSessions(),
        guide = guide,
        assets = agentAssets ?: AgentAssetSources(uiBuilder?.client),
      )
    agentSessionsDir()?.let { dir ->
      val saved = AgentSessionFile(File(dir, "sessions.json"), agentRelay)
      saved.load()
      val saving = saved.start(this@designServer)
      monitor.subscribe(ApplicationStopping) {
        saving.cancel()
        runCatching { saved.save() }
      }
    }
    cardStudioRoutes(holder, uiBuilder, github, made = userDesigns, relay = agentRelay)
    dashboardAgentRoutes(agentRelay)
    // A draft drawn with sample states, for Home Assistant when no app has drawn it yet.
    dashboardRenderRoutes(guide)
    agentRelayRoutes(agentRelay)
    if (userDesigns != null && github != null) {
      userDesignRoutes(holder, userDesigns, uiBuilder, github, live)
      AppSignIn(github).routes(this)
    }
    // Only on a home's own server: a card's config and its integration's data stay in the home.
    if (github != null && github.isHomesOwn) customCardRoutes(github)
    get("/healthz") { call.respondText("ok") }

    // The client protocol, for the library every app syncs and for each channel's
    // (LibraryChannels): a pull request's preview is the same protocol under its own base.
    libraryProtocolRoutes(API_BASE, generators, userDesigns, github, usage, live) { channels.main }
    libraryProtocolRoutes("$API_BASE/channels/{channel}", generators, null, null, null) { call ->
      call.parameters["channel"]?.takeIf { it != LibraryPaths.MAIN }?.let(channels::holder)
    }
    libraryChannelRoutes(channels, generators, publishToken)
    previewLinkRoutes(channels, appLinks)
    draftLinkRoutes()
    val info =
      ServerInfo.of(
        version = version,
        privateDesigns = userDesigns != null && github != null,
        publish = publishToken != null && channels.publishable,
        watchFaces = watchFaces != null,
      )
    serverInfoRoutes(API_BASE, info) { channels.main }
    // A channel's protocol routes serve no private designs (no user store, no sign-in).
    val channelInfo = info.copy(capabilities = info.capabilities.copy(privateDesigns = null))
    serverInfoRoutes("$API_BASE/channels/{channel}", channelInfo) { call ->
      call.parameters["channel"]?.takeIf { it != LibraryPaths.MAIN }?.let(channels::holder)
    }
    // The fonts designs name, beside the designs: the same for `main` and every channel.
    val fonts = CardFonts.fromClasspath()
    cardFontRoutes(API_BASE, fonts)
    cardFontRoutes("$API_BASE/channels/{channel}", fonts)
    // One text stack for everything that rasterises glyphs: it draws on one thread.
    val serverText = ServerText(fonts)
    val filters = WidgetFilters(serverText)
    widgetFilterRoutes(API_BASE, filters)
    widgetFilterRoutes("$API_BASE/channels/{channel}", filters)
    val glyphs = GlyphRanges(serverText, googleFonts)
    glyphRangeRoutes(API_BASE, glyphs)
    glyphRangeRoutes("$API_BASE/channels/{channel}", glyphs)

    get("/embed/v1/{name}") {
      val name = call.parameters["name"].orEmpty()
      val type = EMBED_FILES[name] ?: return@get call.notFound()
      val bytes = embedResource("embed/v1/$name") ?: return@get call.notFound()
      call.allowAnyOrigin()
      // Not content-addressed: a page keeps loading the same URL across releases.
      call.response.header(HttpHeaders.CacheControl, "public, max-age=300")
      call.respondBytes(bytes, type)
    }

    get("/api/designs") {
      val library = call.libraryOf(channels)?.current() ?: return@get call.notFound()
      val filter = BrowserFilter.from(call.request.queryParameters, library, defaults = false)
      call.respondText(
        Api.list(library, filter.apply(library, channels.diffOf(library))),
        ContentType.Application.Json,
      )
    }

    get("/api/designs/{id}") {
      val library = call.libraryOf(channels)?.current() ?: return@get call.notFound()
      val design = library.design(call.parameters["id"].orEmpty()) ?: return@get call.notFound()
      call.respondText(Api.detail(library, design), ContentType.Application.Json)
    }

    get("/") {
      // The browser lived here, and its filter links still arrive with its query keys; any other
      // query (`?utm_source=…`) is the front page's.
      if (call.request.queryParameters.names().any { it in BrowserFilter.KEYS }) {
        return@get call.respondRedirect("/designs?${call.request.queryString()}", permanent = true)
      }
      call.respondText(Landing.page(holder.current(), site), ContentType.Text.Html)
    }

    get("/site/{name}") {
      val name = call.parameters["name"].orEmpty()
      if (name !in Landing.SCREENSHOTS.map { it.file }) return@get call.notFound()
      val bytes = embedResource("site/$name") ?: return@get call.notFound()
      call.response.header(HttpHeaders.CacheControl, "public, max-age=3600")
      call.respondBytes(bytes, ContentType.Image.PNG)
    }

    get("/designs") {
      val library = call.libraryOf(channels)?.current() ?: return@get call.notFound()
      val filter = BrowserFilter.from(call.request.queryParameters, library, defaults = true)
      call.respondText(
        Pages.browser(
          library,
          filter,
          channels.list(),
          channels.diffOf(library),
          uiBuilderUrl = uiBuilder?.config?.catalogUrl(),
        ),
        ContentType.Text.Html,
      )
    }

    get("/designs/{id}") {
      val library = call.libraryOf(channels)?.current() ?: return@get call.notFound()
      val design = library.design(call.parameters["id"].orEmpty()) ?: return@get call.notFound()
      call.respondText(
        call.editor(uiBuilder, github).let { editor ->
          Pages.detail(
            library,
            design,
            editor,
            librarySources.mayEdit(editor),
            wear = call.request.queryParameters["wear"] == "1",
            diff = channels.diffOf(library),
          )
        },
        ContentType.Text.Html,
      )
    }

    get("/api/designs/{id}/schema") {
      val library = call.libraryOf(channels)?.current() ?: return@get call.notFound()
      val design = library.design(call.parameters["id"].orEmpty()) ?: return@get call.notFound()
      call.respondText(
        json.encodeToString(CardSchema.serializer(), CardSchema.fromDesign(library, design)),
        ContentType.Application.Json,
      )
    }

    // A library design's editable source, to fork in UI Builder: its card type's real design when
    // it has one (LibrarySources), else HaCardsSeed's reconstruction.
    get("/api/designs/{id}/source.uid") {
      val library = call.libraryOf(channels)?.current() ?: return@get call.notFound()
      val design = library.design(call.parameters["id"].orEmpty()) ?: return@get call.notFound()
      call.response.header(
        HttpHeaders.ContentDisposition,
        ContentDisposition.Attachment.withParameter(
            ContentDisposition.Parameters.FileName,
            "${design.id}.uid",
          )
          .toString(),
      )
      call.respondText(
        json.encodeToString(
          JsonObject.serializer(),
          library.sources[design.key.cardType]?.let { LibrarySources.forkOf(it, design) }
            ?: HaCardsSeed.source(library, design),
        ) + "\n",
        ContentType.Application.Json,
      )
    }

    // The library design a card renders as, and the values to push into it (CardResolve). Called
    // cross-origin by players that have no card converters: UI Builder's canvas, the embed.
    options("/api/cards/resolve") {
      call.allowAnyOrigin()
      call.response.header(HttpHeaders.AccessControlAllowMethods, "POST, OPTIONS")
      call.response.header(HttpHeaders.AccessControlAllowHeaders, "Content-Type")
      call.respondText("", status = HttpStatusCode.NoContent)
    }
    post("/api/cards/resolve") {
      call.allowAnyOrigin()
      val request = runCatching {
        ResolveRequest.parse(Json.parseToJsonElement(call.receiveText()))
      }
        .getOrElse {
          return@post call.respondText(
            "not a card: ${it.message}",
            status = HttpStatusCode.BadRequest,
          )
        }
      // A published watch face (WatchFaces): not a Lovelace card, so neither resolve knows it.
      val face =
        if (
          request.card["type"]?.let { (it as? JsonPrimitive)?.contentOrNull } !=
            WatchFaces.CARD_TYPE
        ) {
          null
        } else if (watchFaces == null) {
          return@post call.respondText(
            "this server doesn't draw watch faces",
            status = HttpStatusCode.NotFound,
          )
        } else {
          try {
            watchFaces.resolve(request.card, smallPlayer = request.player != null)
          } catch (problem: WatchFaces.Problem) {
            return@post call.respondText(problem.message.orEmpty(), status = problem.status)
          } catch (problem: IllegalArgumentException) {
            return@post call.respondText(
              problem.message.orEmpty(),
              status = HttpStatusCode.BadRequest,
            )
          }
        }
      // Cards that name a design of the host's own account, on whatever screen they are.
      val own =
        if (face != null) null
        else
          OwnDesigns.resolve(
            generator,
            request,
            stored = { sha -> userDesigns?.blob(sha) },
            // A public server has its accounts' designs, and keeps nobody else's.
            keepsSent = userDesigns == null,
          )
      if (own is OwnDesigns.Outcome.Missing) {
        return@post call.respondText(
          buildJsonObject { put("missing", JsonArray(own.sha256.map(::JsonPrimitive))) }.toString(),
          ContentType.Application.Json,
          HttpStatusCode.Conflict,
        )
      }
      val drawn = own as? OwnDesigns.Outcome.Drawn
      // A person's own design by its id alone, for the person whose it is (or anyone, once shared).
      val chosen =
        request.designId
          ?.takeIf { face == null && drawn == null && userDesigns != null && CardResolve.isOwn(it) }
          ?.let { id ->
            val login = github?.user(call)
            login?.let { live?.refresh(it) }
            val designs = userDesigns!!.shared() + login?.let(userDesigns::designs).orEmpty()
            val entries = designs.map { it.served }.filter { it.stableDesignId == id }.distinct()
            entries.takeIf { it.isNotEmpty() }?.let { holder.current().of(it, userDesigns::blob) }
          }
      // The card's exact design when its states say what it is; the closest library one if not.
      val match =
        face
          ?: drawn?.match
          // A design the card was set to, ahead of the one its config would pick.
          ?: chosen?.let { CardResolve.resolveChosen(it, request) }
          ?: CardResolve.resolveChosen(holder.current(), request)
          ?: runCatching { CardResolve.resolveExact(generator, request) }.getOrNull()
          ?: CardResolve.resolve(holder.current(), request)
          ?: return@post call.respondText(
            "no library design draws this card in ${request.cardStyle}",
            status = HttpStatusCode.NotFound,
          )
      // A small player gets the design made for it (PlayerFolding), served under its own sha.
      val served =
        request.player?.let { player ->
          val bytes =
            drawn?.bytes
              ?: holder.current().blob(match.sha256)
              ?: generator.blob(match.sha256)
              ?: WatchFaceBlobs.blob(match.sha256)
              ?: chosen?.blob(match.sha256)
          val folded = bytes?.let {
            PlayerFolding.forPlayer(match.sha256, it, player, match.bindings.keys)
          }
          if (folded == null) {
            match.copy(notes = match.notes + "Couldn't simplify this design for a small player.")
          } else {
            match.copy(
              sha256 = folded.sha256,
              blob = match.blob.replace(match.sha256, folded.sha256),
              notes = match.notes + folded.notes,
            )
          }
        } ?: match
      call.respondText(
        json.encodeToString(CardMatch.serializer(), served),
        ContentType.Application.Json,
      )
    }

    // Any card's schema, from its Lovelace config (and optionally its entities' states).
    post("/api/schema") {
      val schema = runCatching {
        val (card, states) = CardSchema.parseRequest(Json.parseToJsonElement(call.receiveText()))
        CardSchema.fromCard(card, states, holder.current())
      }
        .getOrElse {
          return@post call.respondText(
            "not a card: ${it.message}",
            status = HttpStatusCode.BadRequest,
          )
        }
      call.respondText(
        json.encodeToString(CardSchema.serializer(), schema),
        ContentType.Application.Json,
      )
    }

    get("/schema") {
      call.respondText(
        Pages.schema(null, null, null, call.editor(uiBuilder, github)),
        ContentType.Text.Html,
      )
    }

    post("/schema") {
      val text = call.receiveParameters()["card"].orEmpty()
      val result = runCatching {
        val (card, states) = CardSchema.parseRequest(Json.parseToJsonElement(text))
        CardSchema.fromCard(card, states, holder.current())
      }
      call.respondText(
        Pages.schema(
          text,
          result.getOrNull(),
          result.exceptionOrNull()?.let { it.message ?: "not a card" },
          call.editor(uiBuilder, github),
        ),
        ContentType.Text.Html,
        status = if (result.isSuccess) HttpStatusCode.OK else HttpStatusCode.BadRequest,
      )
    }

    github?.routes(this)

    // Unlocks editing for this browser: the link the server prints at startup. Only without
    // GitHub sign-in: with it, editing is per person, and a shared link would be nobody.
    get("/edit") {
      val integration = uiBuilder ?: return@get call.notFound()
      if (github != null) return@get call.notFound()
      if (!tokensMatch(call.request.queryParameters["token"], integration.config.token)) {
        return@get call.respondText("wrong edit token", status = HttpStatusCode.Forbidden)
      }
      call.response.cookies.append(
        Cookie(
          EDIT_COOKIE,
          integration.config.token,
          httpOnly = true,
          path = "/",
          extensions = mapOf("SameSite" to "Lax"),
        ),
      )
      call.respondRedirect("/designs")
    }

    // Seeds a UI Builder design from a library design (`design`, a fork of its source) or a card's
    // JSON (`card`), then opens it in the editor.
    post(SEED_PATH) {
      val integration = uiBuilder ?: return@post call.notFound()
      val editor = call.editor(uiBuilder, github)
      if (!editor.authorized) {
        return@post call.respondText(
          if (github != null) "sign in with GitHub to design cards"
          else "editing needs the edit link the server printed at startup",
          status = HttpStatusCode.Forbidden,
        )
      }
      val params = call.receiveParameters()
      val library = holder.current()
      // A library design forks from its source (HaCardsSeed.source), in the served `ha-cards`
      // catalog; a pasted card gets the bound starting layout.
      var cardType: String? = null
      val (document, resolveCatalog) =
        params["design"]?.let { id ->
          val design = library.design(id) ?: return@post call.notFound()
          cardType = design.key.cardType
          // A migrated card type forks its real design, the one the library is drawn from;
          // the others still fork HaCardsSeed's reconstruction of the converter's card.
          val source =
            library.sources[design.key.cardType]?.let { LibrarySources.forkOf(it, design) }
              ?: HaCardsSeed.source(library, design)
          JsonObject(source + ("id" to JsonPrimitive(HaCardsSeed.forkId(design)))) to true
        }
          ?: params["card"]?.let { text ->
            val (card, states) =
              runCatching { CardSchema.parseRequest(Json.parseToJsonElement(text)) }
                .getOrElse {
                  return@post call.respondText(
                    "not a card: ${it.message}",
                    status = HttpStatusCode.BadRequest,
                  )
                }
            val schema = CardSchema.fromCard(card, states, holder.current())
            cardType = schema.cardType
            UiBuilderSeed.document(schema, UiBuilderSeed.designId(schema), schema.cardType) to false
          }
          ?: return@post call.respondText(
            "needs design or card",
            status = HttpStatusCode.BadRequest,
          )
      val location = runCatching {
        val designId = integration.client.create(document, resolveCatalog)
        val login = editor.login
        if (login == null) integration.config.editorUrl(designId)
        else {
          // Created by the server, then handed to the person who asked: they edit it signed in to
          // UI Builder as themselves, and nobody else sees it.
          integration.client.share(designId, "github:$login", editor = true)
          // Theirs to publish: UI Builder records the server as its owner.
          userDesigns?.recordMade(login, designId, cardType)
          integration.config.designUrl(designId)
        }
      }
        .getOrElse {
          return@post call.respondText(
            "UI Builder: ${it.message}",
            status = HttpStatusCode.BadGateway,
          )
        }
      call.respondRedirect(location)
    }
  }
}

/**
 * The library a browser page or API call asks for: `?channel=` names a pull request's preview
 * ([LibraryChannels]); without it, `main`. Null for a channel nothing was published to.
 */
/** How [library], a pull request's channel, differs from the published one; null on main. */
internal fun LibraryChannels.diffOf(library: DesignLibrary): LibraryDiff? =
  if (library.paths.isMain) null else LibraryDiff.of(library, main.current())

internal fun ApplicationCall.libraryOf(channels: LibraryChannels): LibraryHolder? =
  channels.holder(
    request.queryParameters["channel"]?.takeIf { it.isNotBlank() } ?: LibraryPaths.MAIN,
  )

/** UI Builder for the server: where it is, and the client that creates designs there. */
class UiBuilderIntegration(
  val config: UiBuilderConfig,
  val client: UiBuilderClient,
  /** Builds a person's design into a template when UI Builder can't export one. */
  val compiler: UiBuilderDesignCompiler = UiBuilderDesignCompiler(),
)

/**
 * Whether pages offer editing, and whether this browser may use it.
 * - [login]: the GitHub login it is signed in as, with GitHub sign-in.
 * - [signInPath]: where to sign in, with GitHub sign-in and nobody signed in.
 * - [signOutPath]: where a sign-out form posts, with a sign-in of the server's own.
 */
data class EditorState(
  val enabled: Boolean,
  val authorized: Boolean,
  val login: String? = null,
  val signInPath: String? = null,
  val signOutPath: String? = null,
) {
  companion object {
    val Off = EditorState(enabled = false, authorized = false)
  }
}

private const val EDIT_COOKIE = "design-server-edit"

internal suspend fun ApplicationCall.editor(
  uiBuilder: UiBuilderIntegration?,
  github: GithubAuth?,
): EditorState =
  when {
    uiBuilder == null -> EditorState.Off
    github != null -> {
      val login = github.login(this)
      EditorState(
        enabled = true,
        authorized = login != null,
        login = login,
        signInPath = if (login == null) github.signInPath(request.local.uri) else null,
        signOutPath = github.signOutPath,
      )
    }
    else ->
      EditorState(
        enabled = true,
        authorized = tokensMatch(request.cookies[EDIT_COOKIE], uiBuilder.config.token),
      )
  }

/**
 * Whether the request's `Origin` names another host than the one it was sent to. A browser sends
 * `Origin` with every POST, and its `SameSite=Lax` cookies still go along from sibling hosts of the
 * same site (any other `*.coo.ee`), so a route a cookie authorizes to change something checks this
 * too. No `Origin` passes: that is the app or curl, which hold no browser's cookies.
 */
internal fun ApplicationCall.isCrossOrigin(): Boolean {
  val origin = request.header(HttpHeaders.Origin) ?: return false
  return runCatching { URI(origin).rawAuthority != request.header(HttpHeaders.Host) }
    .getOrDefault(true)
}

/**
 * Whether [presented] is [expected], in time that doesn't depend on where they differ: a secret
 * compared with `==` leaks its prefix to someone timing the answers.
 */
internal fun tokensMatch(presented: String?, expected: String): Boolean =
  presented != null &&
    MessageDigest.isEqual(presented.encodeToByteArray(), expected.encodeToByteArray())

/**
 * The largest request body any route reads. The biggest legitimate ones are a card's JSON with its
 * entities' states (`/api/schema`, `/schema`, `/api/cards/resolve`): a large Home Assistant's whole
 * state snapshot is a few hundred KB to ~1 MB. Studio drafts are capped lower still (128-256 KB),
 * and publishing sends only ids. 4 MiB leaves headroom for those without letting a client make the
 * server buffer an arbitrary body.
 */
internal const val MAX_REQUEST_BODY_BYTES: Long = 4L * 1024 * 1024

/** How often counted usage is written to disk. */
private const val USAGE_FLUSH_MS: Long = 60_000

/**
 * Where a page's "Design in UI Builder" form posts. Under `/designs`, never `/ui-builder`: where
 * the server shares an origin with UI Builder (ha.coo.ee, the Home Assistant add-on), the builder's
 * own New design form owns `/ui-builder/designs`.
 */
const val SEED_PATH = "/designs/seed"

/** The client protocol's base path: the app's design server URL is `<host>$API_BASE`. */
const val API_BASE = "/designs/v1"

/** Design keys as clients write them: fields this server doesn't know yet are ignored. */
private val keyJson = Json { ignoreUnknownKeys = true }

/** The embed's files, served from the classpath (`:design-server:embedResources`). */
private val EMBED_FILES =
  mapOf(
    "ha-card.js" to ContentType.Text.JavaScript,
    "rc-player.js" to ContentType.Text.JavaScript,
    "demo.html" to ContentType.Text.Html,
  )

private fun embedResource(path: String): ByteArray? =
  LibraryHolder::class.java.classLoader.getResourceAsStream(path)?.use { it.readBytes() }

internal fun ApplicationCall.allowAnyOrigin() {
  response.header(HttpHeaders.AccessControlAllowOrigin, "*")
}

internal val BLOB_NAME = Regex("([0-9a-f]{64})\\.rc")
private val PREVIEW_NAME = Regex("[0-9a-f]{16}-(example|template)\\.png")

private val json = Json { prettyPrint = true }

internal suspend fun ApplicationCall.notFound() =
  respondText("not found", status = HttpStatusCode.NotFound)

/**
 * Where agent sessions survive a restart ([AgentSessionFile]): `AGENT_SESSIONS_DIR`, else
 * `agent-sessions` under `UI_BUILDER_STATE_DIR`. Without either they last until a restart.
 */
private fun agentSessionsDir(): File? =
  System.getenv("AGENT_SESSIONS_DIR")?.takeIf { it.isNotBlank() }?.let(::File)
    ?: System.getenv("UI_BUILDER_STATE_DIR")
      ?.takeIf { it.isNotBlank() }
      ?.let { File(it, "agent-sessions") }
