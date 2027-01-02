import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
  id("harc.base-conventions")
  alias(libs.plugins.kotlin.multiplatform)
  alias(libs.plugins.testballoon)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.android.kmp.library)
  alias(libs.plugins.compose.multiplatform)
  alias(libs.plugins.compose.compiler)
}

/** The webrtc-java native jar (its Maven classifier) for the system this build runs on. */
val webRtcNatives = run {
  val os = System.getProperty("os.name").lowercase()
  val system =
    when {
      os.startsWith("mac") -> "macos"
      os.startsWith("windows") -> "windows"
      else -> "linux"
    }
  val arm = System.getProperty("os.arch") in setOf("aarch64", "arm64")
  "$system-${if (arm) "aarch64" else "x86_64"}"
}

kotlin {
  jvmToolchain(21)
  android {
    namespace = "ee.schimke.terrazzo.ui.shared"
    compileSdk {
      version = release(libs.versions.android.compileSdk.get().toInt()) { minorApiLevel = 2 }
    }
    minSdk = libs.versions.android.minSdk.get().toInt()
    withHostTest {}
  }
  jvm()
  @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
  wasmJs {
    outputModuleName = "terrazzo"
    browser { commonWebpackConfig { outputFileName = "terrazzo.js" } }
    binaries.executable()
  }
  sourceSets {
    commonMain.dependencies {
      api(project(":ha-model"))
      api(project(":ha-client"))
      api(libs.cmp.runtime)
      api(libs.cmp.foundation)
      api(libs.cmp.ui)
      api(libs.cmp.material3)
      implementation(compose.components.resources)
      implementation(libs.cmp.navigation3.runtime)
      implementation(libs.cmp.navigation3.ui)
      implementation(libs.cmp.adaptive)
      implementation(project(":rc-player-ui"))
      // The cards' design keys and template bindings, computed here the way the phone app does, so
      // the design server is asked by key (`/designs/v1/generate`) and no card config leaves.
      implementation(project(":rc-converter"))
      implementation(libs.kotlinx.coroutines.core)
      implementation(libs.ktor.client.core)
      implementation(libs.cmp.material.icons.core)
      implementation(libs.cmp.material.icons.extended)
      // @-mention autocomplete in the agent chat's message box.
      implementation(libs.prompt.bar)
    }
    // The agent chat's transcript draws with agent-render where it is published (Android and
    // desktop); the Wasm panel keeps the shared rows until it ships a Wasm build. Both compile the
    // same `src/agentRenderMain` (no dependsOn edge, so the default hierarchy template still
    // holds).
    listOf(androidMain, jvmMain).forEach {
      it.get().kotlin.srcDir("src/agentRenderMain/kotlin")
      it.dependencies { implementation(libs.agent.render) }
    }
    androidMain.dependencies { implementation(libs.play.app.update) }
    wasmJsMain.dependencies {
      // The generated Wasm module imports this directly. Match the version used by
      // kotlinx-datetime without relying on its transitive npm metadata.
      implementation(npm("@js-joda/core", "3.2.0"))
    }
    jvmMain.dependencies {
      implementation(libs.desktop.keyring)
      implementation(libs.kotlinx.serialization.json)
      implementation(libs.compose.multiplatform.ui.tooling.preview)
      implementation(compose.desktop.currentOs)
      implementation(libs.kotlinx.coroutines.swing)
      implementation(libs.compose.webview)
      runtimeOnly(libs.jogl.runtime)
      runtimeOnly(libs.gluegen.runtime)
      // Its POM picks the native jar with Maven profiles, which Gradle ignores, so name it here:
      // each installer is built on its own system, as `currentOs` above.
      implementation(libs.webrtc.java.get().toString()) { isTransitive = false }
      runtimeOnly("${libs.webrtc.java.get()}:$webRtcNatives")
    }
    jvmTest.dependencies {
      implementation(libs.compose.multiplatform.ui.test)
      // Captures designs by key as the design server does (ExactDesignKeyTest).
      implementation(project(":card-designs"))
      // The device packs those designs include (LibraryCardDevicePackTest).
      implementation(project(":ha-cards-catalog"))
      // A fake Home Assistant on a real socket (FakeHomeAssistant).
      implementation(libs.ktor.server.cio)
      implementation(libs.ktor.server.websockets)
      // Cards over the player's experimental extensions (CardExtensionsTest).
      implementation(project.dependencies.platform(libs.rc.players.bom))
      implementation(libs.rc.creation.bridge)
      implementation(libs.rc.player.editstream)
      implementation(libs.rc.reactive.data)
      implementation(libs.rc.structured.data.compose)
      implementation(libs.rc.structured.data.creation)
      implementation(libs.rc.time.series.compose)
      implementation(libs.rc.time.series.creation)
    }
    commonTest.dependencies {
      implementation(libs.kotlin.test)
      implementation(libs.kotlinx.coroutines.test)
      implementation(libs.ktor.client.mock)
    }
  }
}

// Release jobs pass the tag version; local builds follow Android's release-please version.
val desktopVersion =
  providers
    .gradleProperty("desktopVersion")
    .orElse(
      providers
        .fileContents(rootProject.layout.projectDirectory.file("app/build.gradle.kts"))
        .asText
        .map { Regex("""val appVersionName = "([^"]+)"""").find(it)!!.groupValues[1] },
    )
    .get()

// One version source for installed desktop builds and the web app, including tagged releases.
val feedbackBuildInfo =
  tasks.register("generateFeedbackBuildInfo") {
    val output = layout.buildDirectory.dir("generated/feedback/commonMain")
    val version = desktopVersion
    inputs.property("version", version)
    outputs.dir(output)
    doLast {
      output.get().file("ee/schimke/terrazzo/shared/FeedbackBuildInfo.kt").asFile.apply {
        parentFile.mkdirs()
        writeText(
          "package ee.schimke.terrazzo.shared\n\n" +
            "internal object FeedbackBuildInfo {\n  const val VERSION = \"$version\"\n}\n",
        )
      }
    }
  }

kotlin.sourceSets.commonMain { kotlin.srcDir(feedbackBuildInfo) }

// The phone's Roboto, which `preview` draws a dashboard in (PreviewFonts.kt).
tasks.named<ProcessResources>("jvmProcessResources") {
  from(rootProject.file("design-server/src/main/resources")) { include("wall-fonts/*") }
}

require(Regex("[0-9]+\\.[0-9]+\\.[0-9]+").matches(desktopVersion)) {
  "desktopVersion must be MAJOR.MINOR.PATCH"
}

// The Wasm web build as a Wasmo app (static resources only); see docs/architecture/wasmo-app.md.
// The directory form installs in Wasmo's dev mode; the archive is the distributable .wasmo file.
val wasmoVersion =
  desktopVersion.split(".").map(String::toLong).let { (major, minor, patch) ->
    major * 1_000_000 + minor * 1_000 + patch
  }
val wasmoAppDirectory =
  tasks.register<Sync>("wasmoAppDirectory") {
    val version = wasmoVersion
    inputs.property("version", version)
    into(layout.buildDirectory.dir("wasmo/dir/terrazzo.wasmo"))
    from("wasmo/wasmo-manifest.toml") { expand("version" to version) }
    // The app page is www/app.html, not index.html: www-public/index.html answers "/" for every
    // visitor (Wasmo serves www-public/ first) and sends the owner on to app.html.
    into("www") {
      from(tasks.named("wasmJsBrowserDistribution"))
      from("wasmo/wasm-mime-fallback.js")
      filesMatching("index.html") {
        filter { line ->
          line
            .replace(
              "<script src=\"bootstrap.js\" defer></script>",
              "<script src=\"wasm-mime-fallback.js\"></script>\n  <script src=\"bootstrap.js\" defer></script>",
            )
            .replace(
              "<title>Terrazzo</title>",
              "<title>Terrazzo</title>\n" +
                "  <link rel=\"manifest\" href=\"/manifest.webmanifest\">\n" +
                "  <link rel=\"icon\" href=\"/icon-192.png\">\n" +
                "  <link rel=\"apple-touch-icon\" href=\"/apple-touch-icon.png\">\n" +
                "  <meta name=\"theme-color\" content=\"#faf6ec\">\n" +
                "  <meta name=\"mobile-web-app-capable\" content=\"yes\">\n" +
                "  <meta name=\"apple-mobile-web-app-title\" content=\"Terrazzo\">\n" +
                // terrazzo-backend.js tells a Wasmo owner when this page fell back to browser
                // storage; static hosts carry no marker and stay silent.
                "  <meta name=\"terrazzo-host\" content=\"wasmo\">",
            )
        }
        name = "app.html"
      }
    }
    into("www/assets") { from(rootProject.file("custom_components/terrazzo/brand/icon.png")) }
    // Public: the landing page, the web app manifest and its icons. The browser fetches a manifest
    // without credentials, so it must not sit behind the owner-only www/.
    into("www-public") {
      from("wasmo/www-public")
      from(rootProject.file("custom_components/terrazzo/brand/icon.png")) {
        rename { "icon-512.png" }
      }
    }
  }

// A plain Zip task writes a directory entry for every folder ("www/", "www/assets/", …). Wasmo's
// installer writes each zip entry to its object store as-is, so a directory entry lands as a file
// that blocks the files beneath it ("www/app.wasm" -> "Not a directory") and the install fails.
// Write only file entries, as Wasmo's own packager does, so the archive installs on any Wasmo —
// not just one carrying the server-side skip-directory-entries fix.
tasks.register("wasmoApp") {
  description = "Packages the Wasm web build as an installable .wasmo archive."
  // Locals, not top-level script vals: a doLast action that captures a top-level `val` pulls in the
  // build-script object, which the configuration cache cannot serialize.
  val inputDir = layout.buildDirectory.dir("wasmo/dir/terrazzo.wasmo")
  val archiveFile = layout.buildDirectory.file("wasmo/terrazzo.wasmo")
  dependsOn(wasmoAppDirectory)
  inputs.dir(inputDir)
  outputs.file(archiveFile)
  doLast {
    val root = inputDir.get().asFile
    val archive = archiveFile.get().asFile
    archive.parentFile.mkdirs()
    ZipOutputStream(archive.outputStream().buffered()).use { zip ->
      root
        .walkTopDown()
        .filter { it.isFile }
        .sortedBy { it.relativeTo(root).invariantSeparatorsPath }
        .forEach { file ->
          // A fixed timestamp keeps the archive byte-for-byte reproducible across builds.
          val entry = ZipEntry(file.relativeTo(root).invariantSeparatorsPath)
          entry.time = 0L
          zip.putNextEntry(entry)
          file.inputStream().use { it.copyTo(zip) }
          zip.closeEntry()
        }
    }
  }
}

// jpackage requires a positive major on macOS. Offset the major on every OS
// to keep installer upgrades monotonic, including the eventual 1.0 release.
val installerVersion = desktopVersion.split(".").let { "${it[0].toInt() + 1}.${it[1]}.${it[2]}" }

compose.desktop {
  application {
    mainClass = "ee.schimke.terrazzo.desktop.MainKt"
    jvmArgs +=
      listOf(
        "--add-opens=java.desktop/sun.awt=ALL-UNNAMED",
        "--add-opens=java.desktop/java.awt.peer=ALL-UNNAMED",
      )
    if (System.getProperty("os.name").contains("Linux")) {
      // Main.kt names the X11 window class (WM_CLASS) so docks match it to terrazzo.desktop.
      jvmArgs += "--add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED"
    }
    if (System.getProperty("os.name").contains("Mac")) {
      jvmArgs +=
        listOf(
          "--add-opens=java.desktop/sun.lwawt=ALL-UNNAMED",
          "--add-opens=java.desktop/sun.lwawt.macosx=ALL-UNNAMED",
        )
    }
    nativeDistributions {
      targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
      packageName = "Terrazzo"
      packageVersion = installerVersion
      includeAllModules = true
      description = "Terrazzo desktop client"
      vendor = "Yuri Schimke"
      // Icons come from scripts/generate-desktop-icons.sh; never hand-edit them.
      macOS {
        bundleID = "ee.schimke.terrazzo.desktop"
        iconFile.set(project.file("icons/terrazzo.icns"))
        // macOS asks the person with these words, and refuses the microphone without them.
        infoPlist {
          extraKeysRawXml =
            """
            <key>NSMicrophoneUsageDescription</key>
            <string>Terrazzo listens when you talk to your home in the chat.</string>
            """
              .trimIndent()
        }
      }
      windows {
        iconFile.set(project.file("icons/terrazzo.ico"))
        menu = true
        shortcut = true
        upgradeUuid = "6e4c949a-3f8d-4259-bdf4-fbb042453817"
      }
      linux {
        iconFile.set(project.file("src/jvmMain/resources/terrazzo.png"))
        menuGroup = "Network"
      }
    }
  }
}
