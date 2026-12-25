package ee.schimke.ha.client.design

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.design.BuiltDesign
import ee.schimke.ha.design.BundledDesigns
import ee.schimke.ha.design.DesignEntry
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.design.DesignManifest
import ee.schimke.ha.design.DesignQuery
import ee.schimke.ha.design.DesignSourceKind
import ee.schimke.ha.design.DesignStore
import ee.schimke.ha.design.DesignSurface
import ee.schimke.ha.design.DeviceMatch
import ee.schimke.ha.design.InMemoryDesignStore
import ee.schimke.ha.design.InbuiltDesigns
import ee.schimke.ha.design.Sha256
import ee.schimke.ha.design.StoredManifest
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

val DesignRepositoryTest by testSuite {
  testFixture {
    object {
      var now = 1_000_000L

      fun published(serial: Long = 1, designs: List<BuiltDesign> = listOf(design())) =
        DesignPublisher.publish(designs, serial = serial, nowEpochMs = now)

      fun repo(host: FakeHost?, store: DesignStore = InMemoryDesignStore()) =
        DesignRepository(config, store, host?.client, clock = { now })

      fun twoStyles() =
        published(
          designs = listOf(design(), BuiltDesign(consoleKey, slots = 1, bytes = consoleTemplate)),
        )

      /** A store holding [entries] (bytes by entry) as its last good manifest. */
      suspend fun storeWith(vararg entries: Pair<DesignEntry, ByteArray>): InMemoryDesignStore {
        val store = InMemoryDesignStore()
        entries.forEach { (_, bytes) -> store.writeBlob(Sha256.hex(bytes), bytes) }
        store.writeManifest(
          StoredManifest(
            DesignManifest(
              serial = 1,
              generatedAtEpochMs = now,
              expiresAtEpochMs = now + 1_000_000,
              designs = entries.map { it.first },
            ),
            fetchedAtEpochMs = now,
          ),
        )
        return store
      }
    }
  } asContextForEach
    {
      test("sha256 matches known vectors") {
        assertEquals(
          "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
          Sha256.hex(ByteArray(0)),
        )
        assertEquals(
          "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
          Sha256.hex("abc".encodeToByteArray()),
        )
        assertEquals(
          "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1",
          Sha256.hex(
            "abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq".encodeToByteArray(),
          ),
        )
      }

      test("off by default never fetches and resolves nothing") { execution ->
        execution.testScope.run {
          val host = FakeHost(published().files)
          val repository =
            DesignRepository(DesignServerConfig.Off, InMemoryDesignStore(), host.client) { now }
          assertEquals(RefreshResult.Disabled, repository.refresh(force = true))
          assertNull(repository.resolve(key))
          assertEquals(emptyMap(), host.hits)
        }
      }

      test("the token is asked for each time and sent with every request") { execution ->
        execution.testScope.run {
          val files = published().files
          val sent = mutableListOf<String?>()
          val client =
            HttpClient(
              MockEngine { request ->
                sent += request.headers["Authorization"]
                val body =
                  files[request.url.encodedPath.removePrefix("/v1/")]
                    ?: return@MockEngine respondError(HttpStatusCode.NotFound)
                respond(body, HttpStatusCode.OK)
              },
            )
          var minted = 0
          val repository =
            DesignRepository(
              config.copy(token = { "token-${++minted}" }),
              InMemoryDesignStore(),
              client,
              clock = { now },
            )
          assertEquals(RefreshResult.Updated, repository.refresh())
          // A Home Assistant's token expires, so each request asks for a fresh one: manifest, then
          // blob.
          assertEquals(listOf<String?>("Bearer token-1", "Bearer token-2"), sent)
        }
      }

      test("refresh downloads verified blobs and resolves fresh") { execution ->
        execution.testScope.run {
          val host = FakeHost(published().files)
          val repository = repo(host)
          assertEquals(RefreshResult.Updated, repository.refresh())
          val blob = assertNotNull(repository.resolve(key))
          assertContentEquals(template, blob.bytes)
          assertEquals(DesignSourceKind.Fresh, blob.source)
        }
      }

      test("refresh is skipped within ttl and stale cache still resolves") { execution ->
        execution.testScope.run {
          val host = FakeHost(published().files)
          val repository = repo(host)
          repository.refresh()
          assertEquals(RefreshResult.NotDue, repository.refresh())
          assertEquals(1, host.hits["manifest.json"])

          // Past the TTL with the host gone: the stale design still renders.
          now += DesignManifest.DEFAULT_TTL_SECONDS * 1000 + 1
          host.files = emptyMap()
          assertEquals(RefreshResult.Failed, repository.refresh())
          assertEquals(DesignSourceKind.Stale, repository.resolve(key)?.source)
        }
      }

      test("tampered blob is never stored") { execution ->
        execution.testScope.run {
          val output = published()
          val files = output.files.toMutableMap()
          files[DesignManifest.blobPath(output.manifest.designs.single().sha256)] =
            "evil".encodeToByteArray()
          val repository = repo(FakeHost(files))
          repository.refresh()
          assertNull(repository.resolve(key))
        }
      }

      test("new manifest with a missing blob keeps the previous designs") { execution ->
        execution.testScope.run {
          val host = FakeHost(published(serial = 1).files)
          val store = InMemoryDesignStore()
          repo(host, store).refresh()

          val next = published(serial = 2, designs = listOf(design("newer".encodeToByteArray())))
          host.files = next.files - DesignManifest.blobPath(next.manifest.designs.single().sha256)
          assertEquals(RefreshResult.Failed, repo(host, store).refresh(force = true))
          assertContentEquals(template, repo(host, store).resolve(key)?.bytes)
        }
      }

      test("revocation applies even when another blob is missing") { execution ->
        execution.testScope.run {
          val host = FakeHost(published(serial = 1).files)
          val store = InMemoryDesignStore()
          repo(host, store).refresh()

          // Serial 2 revokes the cached design and adds another whose blob the host doesn't have.
          val otherKey = key.copy(shape = "domain=switch")
          val next =
            published(
              serial = 2,
              designs = listOf(design(), BuiltDesign(otherKey, 1, "other".encodeToByteArray())),
            )
          val revoked =
            next.manifest.copy(
              designs =
                next.manifest.designs.map { if (it.key == key) it.copy(revoked = true) else it },
            )
          host.files =
            mapOf(
              "manifest.json" to
                kotlinx.serialization.json.Json.encodeToString(DesignManifest.serializer(), revoked)
                  .encodeToByteArray(),
            )
          assertEquals(RefreshResult.Failed, repo(host, store).refresh(force = true))
          assertNull(repo(host, store).resolve(key))
        }
      }

      test("resolve all returns verified non revoked designs") { execution ->
        execution.testScope.run {
          val store = InMemoryDesignStore()
          repo(FakeHost(published().files), store).refresh()
          assertContentEquals(template, repo(null, store).resolveAll()[key])

          val stored = assertNotNull(store.readManifest())
          store.writeManifest(
            stored.copy(
              manifest =
                stored.manifest.copy(
                  designs = stored.manifest.designs.map { it.copy(revoked = true) },
                ),
            ),
          )
          assertEquals(emptyMap(), repo(null, store).resolveAll())
        }
      }

      test("older serial is rejected") { execution ->
        execution.testScope.run {
          val host = FakeHost(published(serial = 5).files)
          val store = InMemoryDesignStore()
          repo(host, store).refresh()

          host.files =
            published(serial = 4, designs = listOf(design("older".encodeToByteArray()))).files
          assertEquals(RefreshResult.Rejected, repo(host, store).refresh(force = true))
          assertContentEquals(template, repo(host, store).resolve(key)?.bytes)
        }
      }

      test("unsigned manifest is rejected unless allowed") { execution ->
        execution.testScope.run {
          val host = FakeHost(published().files)
          val strict =
            DesignRepository(
              config.copy(allowUnsigned = false),
              InMemoryDesignStore(),
              host.client,
            ) {
              now
            }
          assertEquals(RefreshResult.Rejected, strict.refresh())
        }
      }

      test("revoked entry falls through even with inbuilt copy") { execution ->
        execution.testScope.run {
          val output = published()
          val entry = output.manifest.designs.single()
          val revoked =
            output.manifest.copy(serial = 2, designs = listOf(entry.copy(revoked = true)))
          val store = InMemoryDesignStore()
          store.writeManifest(StoredManifest(revoked, fetchedAtEpochMs = now))
          val inbuilt = InbuiltDesigns { k -> if (k == key) entry to template else null }
          val repository = DesignRepository(config, store, null, inbuilt) { now }
          assertNull(repository.resolve(key))
        }
      }

      test("inbuilt is the last fallback") { execution ->
        execution.testScope.run {
          val entry = DesignEntry(key, Sha256.hex(template), template.size, slots = 1)
          val repository =
            DesignRepository(
              DesignServerConfig.Off,
              InMemoryDesignStore(),
              null,
              InbuiltDesigns { k -> if (k == key) entry to template else null },
            ) {
              now
            }
          assertEquals(DesignSourceKind.Inbuilt, repository.resolve(key)?.source)
        }
      }

      test("a choice downloads only the designs it matches") { execution ->
        execution.testScope.run {
          val host = FakeHost(twoStyles().files)
          val store = InMemoryDesignStore()
          val console =
            DesignRepository(
              config.copy(choice = listOf(DesignQuery(style = "console"))),
              store,
              host.client,
            ) {
              now
            }
          assertEquals(RefreshResult.Updated, console.refresh())
          assertEquals(setOf(consoleKey), console.resolveAll().keys)
          assertNull(host.hits["blobs/${Sha256.hex(template)}.rc"])
          // The manifest is whole, so the classic design is still listed, just not downloaded.
          assertEquals(2, assertNotNull(store.readManifest()).manifest.designs.size)
        }
      }

      test("a changed choice fills in its designs without refetching the manifest") { execution ->
        execution.testScope.run {
          val host = FakeHost(twoStyles().files)
          val store = InMemoryDesignStore()
          fun repo(style: String) =
            DesignRepository(
              config.copy(choice = listOf(DesignQuery(style = style))),
              store,
              host.client,
            ) {
              now
            }
          repo("console").refresh()
          assertEquals(RefreshResult.Filled, repo(DesignKey.CLASSIC_STYLE).refresh())
          assertEquals(RefreshResult.NotDue, repo(DesignKey.CLASSIC_STYLE).refresh())
          assertEquals(1, host.hits["manifest.json"])
          assertEquals(setOf(key, consoleKey), repo(DesignKey.CLASSIC_STYLE).resolveAll().keys)
        }
      }

      test("resolve all prefers the chosen author for a key") { execution ->
        execution.testScope.run {
          val theirs = "their rc document".encodeToByteArray()
          val store = InMemoryDesignStore()
          store.writeBlob(Sha256.hex(template), template)
          store.writeBlob(Sha256.hex(theirs), theirs)
          val entries =
            listOf(
              DesignEntry(key, Sha256.hex(template), template.size, slots = 1),
              DesignEntry(
                key,
                Sha256.hex(theirs),
                theirs.size,
                slots = 1,
                author = "github:someone",
              ),
            )
          store.writeManifest(
            StoredManifest(
              DesignManifest(
                serial = 1,
                generatedAtEpochMs = now,
                expiresAtEpochMs = now + 1_000_000,
                designs = entries,
              ),
              fetchedAtEpochMs = now,
            ),
          )
          val repository = repo(null, store)
          assertContentEquals(template, repository.resolveAll()[key])
          assertContentEquals(
            theirs,
            repository
              .resolveAll(
                prefer =
                  listOf(DesignQuery(author = "github:someone"), DesignQuery(author = "terrazzo")),
              )[key],
          )
          // An author outside the choice never resolves, though its blob is still cached.
          assertContentEquals(
            template,
            repository.resolveAll(prefer = listOf(DesignQuery(author = "terrazzo")))[key],
          )
          assertEquals(
            emptyMap(),
            repository.resolveAll(prefer = listOf(DesignQuery(author = "github:other"))),
          )
        }
      }

      test("an unchanged manifest past its ttl still fills in the choice") { execution ->
        execution.testScope.run {
          val host = FakeHost(twoStyles().files)
          val store = InMemoryDesignStore()
          fun repo(style: String) =
            DesignRepository(
              config.copy(choice = listOf(DesignQuery(style = style))),
              store,
              host.client,
            ) {
              now
            }
          repo("console").refresh()
          // Past the TTL the manifest is revalidated; the host answers 304 for the same ETag.
          now += DesignManifest.DEFAULT_TTL_SECONDS * 1000 + 1
          val notModified =
            HttpClient(
              MockEngine { request ->
                val path = request.url.encodedPath.removePrefix("/v1/")
                if (path == "manifest.json") respond(ByteArray(0), HttpStatusCode.NotModified)
                else respond(host.files.getValue(path), HttpStatusCode.OK)
              },
            )
          val classic =
            DesignRepository(
              config.copy(choice = listOf(DesignQuery(style = DesignKey.CLASSIC_STYLE))),
              store,
              notModified,
            ) {
              now
            }
          assertEquals(RefreshResult.Filled, classic.refresh())
          assertEquals(setOf(key, consoleKey), classic.resolveAll().keys)
        }
      }

      test("device designs resolve beside the generic one for their key") { execution ->
        execution.testScope.run {
          val boiler = "boiler dial".encodeToByteArray()
          val store = InMemoryDesignStore()
          store.writeBlob(Sha256.hex(template), template)
          store.writeBlob(Sha256.hex(boiler), boiler)
          val match = DeviceMatch(integration = "vaillant")
          store.writeManifest(
            StoredManifest(
              DesignManifest(
                serial = 1,
                generatedAtEpochMs = now,
                expiresAtEpochMs = now + 1_000_000,
                designs =
                  listOf(
                    DesignEntry(key, Sha256.hex(template), template.size, slots = 1),
                    DesignEntry(key, Sha256.hex(boiler), boiler.size, slots = 1, device = match),
                  ),
              ),
              fetchedAtEpochMs = now,
            ),
          )
          val repository = repo(null, store)
          // The generic design keeps its key; the device design never displaces it.
          assertContentEquals(template, repository.resolveAll()[key])
          val forDevices = repository.resolveDeviceDesigns()[key].orEmpty()
          assertEquals(listOf(match), forDevices.map { it.first })
          assertContentEquals(boiler, forDevices.single().second)
          // One manifest read resolves both the same way.
          val both = repository.resolveAllWithDevices()
          assertContentEquals(template, both.byKey[key])
          assertEquals(listOf(match), both.deviceByKey[key].orEmpty().map { it.first })
          assertContentEquals(boiler, both.deviceByKey[key].orEmpty().single().second)
        }
      }

      test("a device design never stands in for its keys generic one even when revoked") { execution
        ->
        execution.testScope.run {
          val match = DeviceMatch(integration = "vaillant")
          fun manifest(
            serial: Long,
            revokeDevice: Boolean,
            extra: List<BuiltDesign> = emptyList(),
          ) =
            published(serial = serial, designs = listOf(design()) + extra).let { out ->
              val generic = out.manifest.designs.first { it.key == key }
              // Listed first, so a lookup by key alone would find it before the generic design.
              val forDevice = generic.copy(device = match, revoked = revokeDevice)
              out.files +
                ("manifest.json" to
                  kotlinx.serialization.json.Json.encodeToString(
                      DesignManifest.serializer(),
                      out.manifest.copy(designs = listOf(forDevice) + out.manifest.designs),
                    )
                    .encodeToByteArray())
            }
          val host = FakeHost(manifest(serial = 1, revokeDevice = false))
          val store = InMemoryDesignStore()
          assertEquals(RefreshResult.Updated, repo(host, store).refresh())
          assertNull(repo(host, store).resolve(key)?.entry?.device)
          assertEquals(
            listOf(match),
            repo(host, store).resolveDeviceDesigns()[key]?.map { it.first },
          )

          // Serial 2 revokes the device design and lists a design whose blob is missing, so the old
          // manifest stays with the revocation applied: to the device design's slot alone.
          val missing =
            BuiltDesign(key.copy(shape = "domain=switch"), 1, "other".encodeToByteArray())
          host.files =
            manifest(serial = 2, revokeDevice = true, extra = listOf(missing)).filterKeys {
              it == "manifest.json"
            }
          assertEquals(RefreshResult.Failed, repo(host, store).refresh(force = true))
          assertContentEquals(template, repo(host, store).resolve(key)?.bytes)
          assertEquals(emptyMap(), repo(host, store).resolveDeviceDesigns())
        }
      }

      test("the library publishes one design id per card type") {
        val entry = published().manifest.designs.single()
        assertEquals("library:tile", entry.designId)
        assertEquals(DesignEntry.LIBRARY_TITLE, entry.title)
      }

      test("every entry of a chosen design stays addressable beside the collapsed ones") { execution
        ->
        execution.testScope.run {
          val library = "library".encodeToByteArray()
          val fork = "fork".encodeToByteArray()
          val forkForX1 = "fork x1".encodeToByteArray()
          val forkForBambu = "fork bambu".encodeToByteArray()
          val store =
            storeWith(
              entry(library, "library:tile"),
              entry(fork, "user:fork", author = "github:octocat", variant = "mine"),
              entry(
                forkForBambu,
                "user:fork",
                author = "github:octocat",
                variant = "mine",
                device = DeviceMatch(integration = "bambu_lab"),
              ),
              entry(
                forkForX1,
                "user:fork",
                author = "github:octocat",
                variant = "mine",
                device = DeviceMatch(integration = "bambu_lab", model = "X1*"),
              ),
            )
          val repository = repo(null, store)
          val resolved =
            repository.resolveAllWithDevices(
              prefer = listOf(DesignQuery(author = "terrazzo")),
              designIds = setOf("user:fork"),
            )
          // The collapsed resolution is as before: the preferred author's generic design.
          assertContentEquals(library, resolved.byKey[key])
          // The chosen design draws the key in its own variant, most specific device first.
          assertContentEquals(forkForX1, resolved.byDesign.find("user:fork", key, printer)?.second)
          assertContentEquals(
            forkForBambu,
            resolved.byDesign.find("user:fork", key, printer.copy(model = "P1S"))?.second,
          )
          assertContentEquals(fork, resolved.byDesign.find("user:fork", key, null)?.second)
          assertEquals("mine", resolved.byDesign.find("user:fork", key, null)?.first?.variant)
          // Only the ids asked for are held; another key isn't found.
          assertEquals(setOf("user:fork"), resolved.byDesign.ids)
          assertNull(resolved.byDesign.find("user:fork", key.copy(shape = "domain=switch"), null))
          assertContentEquals(library, repository.byDesign("library:tile", key, printer))
        }
      }

      test("a revoked or uncached chosen design resolves to nothing") { execution ->
        execution.testScope.run {
          val fork = "fork".encodeToByteArray()
          val store = storeWith(entry(fork, "user:fork", author = "github:octocat", revoked = true))
          assertNull(repo(null, store).byDesign("user:fork", key, null))
          val uncached = InMemoryDesignStore()
          storeWith(entry(fork, "user:fork")).readManifest()?.let { uncached.writeManifest(it) }
          assertNull(repo(null, uncached).byDesign("user:fork", key, null))
          // A library entry from before ids still answers to the library's id.
          val old = storeWith(entry(template, designId = null))
          assertContentEquals(template, repo(null, old).byDesign("library:tile", key, null))
        }
      }

      test("designs for lists every design that fits the cards device") { execution ->
        execution.testScope.run {
          val store =
            storeWith(
              entry("library".encodeToByteArray(), "library:tile", title = "Built-in"),
              entry(
                "printer".encodeToByteArray(),
                "user:printer",
                author = "github:octocat",
                variant = "printer",
                device = DeviceMatch(integration = "bambu_lab"),
                title = "Printer",
              ),
              entry(
                "x1".encodeToByteArray(),
                "user:printer",
                author = "github:octocat",
                variant = "printer",
                device = DeviceMatch(integration = "bambu_lab", model = "X1*"),
              ),
              entry(
                "boiler".encodeToByteArray(),
                "user:boiler",
                author = "github:octocat",
                device = DeviceMatch(integration = "vaillant"),
              ),
              entry("gone".encodeToByteArray(), "user:gone", author = "github:x", revoked = true),
              entry("anon".encodeToByteArray(), designId = null, author = "github:x"),
            )
          val repository = repo(null, store)
          val options = repository.designsFor(key, printer)
          assertEquals(listOf("library:tile", "user:printer"), options.map { it.designId })
          val forPrinter = options[1]
          assertEquals("Printer", forPrinter.title)
          assertEquals("github:octocat", forPrinter.author)
          assertEquals(DeviceMatch(integration = "bambu_lab", model = "X1*"), forPrinter.device)
          // A card with no known device sees the generic designs only.
          assertEquals(listOf("library:tile"), repository.designsFor(key, null).map { it.designId })
          // Another key lists nothing.
          assertEquals(emptyList(), repository.designsFor(key.copy(cardType = "gauge"), printer))
        }
      }

      test("a choice naming a design fetches its blobs") { execution ->
        execution.testScope.run {
          val fork = "fork".encodeToByteArray()
          val out = published()
          val forkEntry =
            DesignEntry(
              key,
              Sha256.hex(fork),
              fork.size,
              1,
              author = "github:octocat",
              designId = "user:fork",
            )
          val files =
            out.files +
              ("blobs/${Sha256.hex(fork)}.rc" to fork) +
              ("manifest.json" to
                kotlinx.serialization.json.Json.encodeToString(
                    DesignManifest.serializer(),
                    out.manifest.copy(designs = out.manifest.designs + forkEntry),
                  )
                  .encodeToByteArray())
          val host = FakeHost(files)
          val builtinOnly = listOf(DesignQuery(author = DesignEntry.BUILTIN_AUTHOR))
          val store = InMemoryDesignStore()
          DesignRepository(config.copy(choice = builtinOnly), store, host.client) { now }.refresh()
          assertNull(store.readBlob(Sha256.hex(fork)))
          val chosen = builtinOnly + DesignQuery(designId = "user:fork", theme = key.theme)
          assertEquals(
            RefreshResult.Filled,
            DesignRepository(config.copy(choice = chosen), store, host.client) { now }.refresh(),
          )
          assertContentEquals(fork, repo(null, store).byDesign("user:fork", key, null))
        }
      }

      test("a design is complete only once every entry it needs is cached") { execution ->
        execution.testScope.run {
          val light = "light".encodeToByteArray()
          val dark = "dark".encodeToByteArray()
          val darkKey = key.copy(theme = DesignKey.bakedTheme("TerrazzoHome", dark = true))
          val darkEntry =
            DesignEntry(
              darkKey,
              Sha256.hex(dark),
              dark.size,
              1,
              author = "github:x",
              designId = "user:fork",
            )
          val store = storeWith(entry(light, "user:fork", author = "github:x"))
          store.readManifest()?.let { stored ->
            store.writeManifest(
              stored.copy(
                manifest = stored.manifest.copy(designs = stored.manifest.designs + darkEntry),
              ),
            )
          }
          // The dark theme's blob is missing: only part of the design is on disk.
          assertEquals(false, repo(null, store).isComplete("user:fork"))
          // A choice that only draws the light theme needs nothing more.
          val lightOnly = listOf(DesignQuery(designId = "user:fork", theme = key.theme))
          assertEquals(
            true,
            DesignRepository(config.copy(choice = lightOnly), store, null) { now }
              .isComplete("user:fork"),
          )
          store.writeBlob(Sha256.hex(dark), dark)
          assertEquals(true, repo(null, store).isComplete("user:fork"))
          assertEquals(false, repo(null, store).isComplete("user:other"))
        }
      }

      test("a theme is complete only once every design in it is cached") { execution ->
        execution.testScope.run {
          val host = FakeHost(published().files)
          val store = InMemoryDesignStore()
          val repository = repo(host, store)
          // Nothing cached yet, and a theme no design draws in is never complete.
          assertEquals(false, repository.isCompleteIn(setOf(key.theme)))
          repository.refresh()
          assertEquals(true, repository.isCompleteIn(setOf(key.theme)))
          assertEquals(false, repository.isCompleteIn(setOf("style:nowhere:dark")))
        }
      }

      test("a bundle seeds an empty cache so it draws with no server") { execution ->
        execution.testScope.run {
          val store = InMemoryDesignStore()
          assertEquals(true, BundledDesigns.seed(store, bundle()::get))
          assertContentEquals(template, repo(null, store).resolveAll()[key])
          // Once seeded, it isn't seeded again.
          assertEquals(false, BundledDesigns.seed(store, bundle()::get))
        }
      }

      test("a cache a sync filled is never seeded") { execution ->
        execution.testScope.run {
          val store = InMemoryDesignStore()
          repo(FakeHost(published().files), store).refresh()
          assertEquals(
            false,
            BundledDesigns.seed(store, bundle("bundled".encodeToByteArray())::get),
          )
          assertContentEquals(template, repo(null, store).resolveAll()[key])
        }
      }

      test("the servers manifest replaces the bundle when it can be reached") { execution ->
        execution.testScope.run {
          val store = InMemoryDesignStore()
          BundledDesigns.seed(store, bundle("bundled".encodeToByteArray())::get)
          // Unreachable: the bundle keeps drawing.
          val down = FakeHost(emptyMap())
          repo(down, store).refresh()
          assertContentEquals("bundled".encodeToByteArray(), repo(null, store).resolveAll()[key])
          // Reached (after the failed attempt's backoff): whatever its serial, the server's library
          // replaces the bundle.
          now += 24 * 60 * 60 * 1000L
          assertEquals(
            RefreshResult.Updated,
            repo(FakeHost(published(serial = 1).files), store).refresh(),
          )
          assertContentEquals(template, repo(null, store).resolveAll()[key])
        }
      }

      test("a missing or broken bundle seeds nothing") { execution ->
        execution.testScope.run {
          val store = InMemoryDesignStore()
          assertEquals(false, BundledDesigns.seed(store) { null })
          assertEquals(false, BundledDesigns.seed(store) { "not json".encodeToByteArray() })
          assertNull(store.readManifest())
          // A blob that doesn't hash to its name is left out; the rest of the bundle still seeds.
          val tampered =
            bundle().mapValues { (path, bytes) ->
              if (path.startsWith("blobs/")) "evil".encodeToByteArray() else bytes
            }
          assertEquals(true, BundledDesigns.seed(store, tampered::get))
          assertNull(repo(null, store).resolveAll()[key])
        }
      }

      test("a key the manifest lacks is fetched by key and resolves") { execution ->
        execution.testScope.run {
          val host = FakeHost(withGenerated(published().files))
          val repository = repo(host)
          repository.refresh()
          assertNull(repository.resolveAll()[unlisted])

          assertEquals(true, repository.generate(unlisted))
          assertContentEquals(generatedBytes, repository.resolveAll()[unlisted])
          assertContentEquals(generatedBytes, repository.resolve(unlisted)?.bytes)
          // The manifest's own designs are unchanged, and a key already fetched isn't fetched
          // again.
          assertContentEquals(template, repository.resolveAll()[key])
          assertEquals(false, repository.generate(unlisted))
          assertEquals(1, host.hits["generate"])
        }
      }

      test("a key fetched by key sends the token") { execution ->
        execution.testScope.run {
          // Through Home Assistant (`/api/terrazzo/designs/designs/v1`) every call needs its token:
          // Core
          // refuses one without it as invalid authentication, and counts it toward an IP ban.
          val files = withGenerated(published().files)
          val sent = mutableMapOf<String, String?>()
          val client =
            HttpClient(
              MockEngine { request ->
                val path = request.url.encodedPath.removePrefix("/v1/")
                sent[path] = request.headers["Authorization"]
                val body = files[path] ?: return@MockEngine respondError(HttpStatusCode.NotFound)
                respond(body, HttpStatusCode.OK)
              },
            )
          val repository =
            DesignRepository(
              config.copy(token = { "ha-token" }),
              InMemoryDesignStore(),
              client,
              clock = { now },
            )
          repository.refresh()
          assertEquals(true, repository.generate(unlisted))
          assertEquals("Bearer ha-token", sent["generate"])
          assertEquals("Bearer ha-token", sent[DesignManifest.blobPath(Sha256.hex(generatedBytes))])
        }
      }

      test("a key the manifest lists is never fetched by key") { execution ->
        execution.testScope.run {
          val host = FakeHost(withGenerated(published().files))
          val repository = repo(host)
          repository.refresh()
          assertEquals(false, repository.generate(key))
          assertNull(host.hits["generate"])
        }
      }

      test("a key the manifest holds only for a device is fetched by key and resolves") { execution
        ->
        execution.testScope.run {
          val host = FakeHost(withGenerated(published().files))
          val store = InMemoryDesignStore()
          val repository = repo(host, store)
          repository.refresh()
          // The manifest holds a design for the key only for one integration's devices.
          val forDevice =
            DesignEntry(
              unlisted,
              Sha256.hex(template),
              template.size,
              1,
              device = DeviceMatch(integration = "bambu_lab"),
            )
          store.readManifest()?.let { stored ->
            store.writeManifest(
              stored.copy(
                manifest = stored.manifest.copy(designs = stored.manifest.designs + forDevice),
              ),
            )
          }
          assertEquals(true, repository.generate(unlisted))
          assertContentEquals(generatedBytes, repository.resolve(unlisted)?.bytes)
          assertContentEquals(generatedBytes, repository.resolveAll()[unlisted])
        }
      }

      test("a design fetched by key that doesnt hash to its name is never stored") { execution ->
        execution.testScope.run {
          val host = FakeHost(withGenerated(published().files, bytes = "evil".encodeToByteArray()))
          val repository = repo(host)
          repository.refresh()
          assertEquals(false, repository.generate(unlisted))
          assertNull(repository.resolveAll()[unlisted])
        }
      }

      test("a new manifest drops the designs fetched by key") { execution ->
        execution.testScope.run {
          val host = FakeHost(withGenerated(published(serial = 1).files))
          val repository = repo(host)
          repository.refresh()
          repository.generate(unlisted)
          assertNotNull(repository.resolveAll()[unlisted])

          host.files = withGenerated(published(serial = 2).files)
          assertEquals(RefreshResult.Updated, repository.refresh(force = true))
          // The server's library changed: its design for the key may have too.
          assertNull(repository.resolveAll()[unlisted])
        }
      }

      test("with no server nothing is fetched by key") { execution ->
        execution.testScope.run {
          val repository =
            DesignRepository(DesignServerConfig.Off, InMemoryDesignStore(), null) { now }
          assertEquals(false, repository.generate(unlisted))
        }
      }

      test("info reads what the server serves and a static host has none") { execution ->
        execution.testScope.run {
          val server =
            FakeHost(
              mapOf(
                "info" to
                  """{"protocol":1,"min_client":1,"capabilities":
              {"manifest":1,"generate":1,"channels":{"publish":false},"later":3}}"""
                    .encodeToByteArray(),
              ),
            )
          assertEquals(
            DesignLibraryCapabilities(
              manifest = 1,
              generate = 1,
              channels = DesignChannelsCapability(publish = false),
            ),
            assertNotNull(repo(server).info()).capabilities,
          )
          // manifest.json and blobs only, as a static host serves them.
          assertNull(repo(FakeHost(published().files)).info())
          assertNull(repo(null).info())
        }
      }
    }
}

/** A static host serving [files]; counts requests per path. */
private class FakeHost(var files: Map<String, ByteArray>) {
  val hits = HashMap<String, Int>()

  val client =
    HttpClient(
      MockEngine { request ->
        val path = request.url.encodedPath.removePrefix("/v1/")
        hits[path] = (hits[path] ?: 0) + 1
        val body = files[path] ?: return@MockEngine respondError(HttpStatusCode.NotFound)
        respond(body, HttpStatusCode.OK, headersOf("ETag", "\"${body.size}\""))
      },
    )
}

private val key =
  DesignKey(
    cardType = "tile",
    surface = DesignSurface.MobileApp,
    rcApiLevel = 7,
    shape = "domain=light",
    theme = DesignKey.bakedTheme("TerrazzoHome", dark = false),
  )

private val template = "fake rc document".encodeToByteArray()

private val config = DesignServerConfig(baseUrl = "https://designs.test/v1", allowUnsigned = true)

private fun design(bytes: ByteArray = template) = BuiltDesign(key, slots = 1, bytes = bytes)

private val consoleKey = key.copy(theme = DesignKey.styledTheme("console", dark = true))

private val consoleTemplate = "console rc document".encodeToByteArray()

private fun entry(
  bytes: ByteArray,
  designId: String?,
  author: String = DesignEntry.BUILTIN_AUTHOR,
  device: DeviceMatch? = null,
  variant: String = DesignKey.DEFAULT_VARIANT,
  revoked: Boolean = false,
  title: String? = null,
) =
  DesignEntry(
    key.copy(variant = variant),
    Sha256.hex(bytes),
    bytes.size,
    slots = 1,
    author = author,
    device = device,
    designId = designId,
    title = title,
    revoked = revoked,
  ) to bytes

private val printer = ee.schimke.ha.design.DeviceInfo(integration = "bambu_lab", model = "X1C")

/** The files of a bundle an app ships: [bytes] for [key], serial 0, already expired. */
private fun bundle(bytes: ByteArray = template): Map<String, ByteArray> =
  DesignPublisher.publish(listOf(design(bytes)), serial = 0, nowEpochMs = 0).files

/** A key the published manifest doesn't list, and the design the server generates for it. */
private val unlisted = key.copy(shape = "domain=switch")

private val generatedBytes = "generated rc document".encodeToByteArray()

private fun withGenerated(
  files: Map<String, ByteArray>,
  bytes: ByteArray = generatedBytes,
  sha: String = Sha256.hex(generatedBytes),
): Map<String, ByteArray> =
  files +
    mapOf(
      "generate" to
        kotlinx.serialization.json.Json.encodeToString(
            ee.schimke.ha.design.GeneratedDesign.serializer(),
            ee.schimke.ha.design.GeneratedDesign(
              sha,
              "/v1/${DesignManifest.blobPath(sha)}",
              unlisted,
              slots = 1,
              generated = true,
            ),
          )
          .encodeToByteArray(),
      DesignManifest.blobPath(sha) to bytes,
    )
