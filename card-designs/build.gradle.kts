plugins {
  id("harc.base-conventions")
  alias(libs.plugins.kotlin.multiplatform)
  alias(libs.plugins.testballoon)
  alias(libs.plugins.android.kmp.library)
  alias(libs.plugins.compose.multiplatform)
  alias(libs.plugins.compose.compiler)
}

// Generates the card design library the design server hosts: every template shape the bundled demo
// dashboards produce, for each theme, with preview renders and a browsable catalog
// (CardDesignLibrary), in either of two ways:
// - `generateCardDesigns`, on the JVM with no Android: the Compose Multiplatform creation fork and
//   player, into `build/card-designs/` (`-PcardDesignsOut=<dir>`). This is the library the design
//   server publishes, captured as it captures a key its library lacks (DesignGenerator);
// - `generateCardDesignsAndroid`, on Android: a Robolectric test capturing as the app does, into
//   `build/card-designs-android/` (`-PcardDesignsAndroidOut=<dir>`), to check the JVM's against
//   (`checkCardDesignParity`).
// JvmLibraryAndroidPlaybackTest plays a sample of the published library in the app's own player:
// `./gradlew :card-designs:generateCardDesigns` then
// `./gradlew :card-designs:testAndroidHostTest --tests '*JvmLibraryAndroidPlaybackTest*'`.
// See docs/architecture/card-design-server.md.
kotlin {
  jvmToolchain(libs.versions.java.get().toInt())
  android {
    namespace = "ee.schimke.ha.designs"
    compileSdk {
      version = release(libs.versions.android.compileSdk.get().toInt()) { minorApiLevel = 2 }
    }
    minSdk = libs.versions.android.minSdk.get().toInt()
    withHostTest { isIncludeAndroidResources = true }
  }
  jvm()
  sourceSets {
    // The demo dashboards the app bundles (`dashboards/<name>/`): the library's source cards.
    commonMain {
      resources.srcDir(
        rootProject.layout.projectDirectory.dir("terrazzo-core/src/androidMain/resources"),
      )
    }
    commonMain.dependencies {
      implementation(project.dependencies.platform(libs.rc.players.bom))
      implementation(project(":ha-model"))
      implementation(project(":ha-client"))
      implementation(project(":rc-converter"))
      implementation(project(":rc-components"))
      // Card designs authored in UI Builder (`ui-builder/designs/*.uid`), drawn by the catalog's
      // own components: CardDesignDocument.
      implementation(project(":ha-cards-catalog"))
      implementation(libs.cmp.runtime)
      implementation(libs.kotlinx.serialization.json)
    }
    jvmMain.dependencies {
      implementation(libs.rc.creation.compose)
      implementation(libs.rc.creation.compose.ui)
      implementation(libs.rc.player.compose)
      implementation(libs.cmp.ui)
      implementation(libs.cmp.foundation)
      implementation(compose.desktop.currentOs)
    }
    jvmTest.dependencies {
      implementation(libs.kotlin.test)
    }
    getByName("androidHostTest").dependencies {
      implementation(project(":rc-player-ui"))
      // CommunityFamilyEvidenceTest renders the sticker sheet's community previews.
      implementation(project(":previews"))
      implementation(project.dependencies.platform(libs.compose.bom))
      implementation(libs.compose.ui)
      implementation(libs.compose.foundation)
      implementation(libs.remote.creation.core)
      implementation(libs.remote.creation)
      implementation(libs.compose.ui.test.junit4)
      implementation(libs.compose.ui.test.manifest)
      implementation(libs.kotlin.test)
      implementation(libs.robolectric)
      implementation(libs.testballoon.integration.robolectric)
    }
  }
}

// Robolectric's SDK jar, resolved by Gradle (offline at test time) — same setup as `:rc-converter`.
val robolectricSdk by configurations.creating {
  isCanBeConsumed = false
  isTransitive = false
}
val prepareRobolectricSdk by
  tasks.registering(Sync::class) {
    from(robolectricSdk)
    into(layout.buildDirectory.dir("robolectric-sdk"))
  }

// The published library, generated on the JVM.
val cardDesignsOut: File =
  providers.gradleProperty("cardDesignsOut").orNull?.let { file(it) }
    ?: layout.buildDirectory.dir("card-designs").get().asFile

// Android's library, apart from the JVM's so the two can be compared (CardDesignLibraryParity).
val cardDesignsAndroidOut: File =
  providers.gradleProperty("cardDesignsAndroidOut").orNull?.let { file(it) }
    ?: layout.buildDirectory.dir("card-designs-android").get().asFile

// GenerateCardDesignLibrary is a test only so it can capture on Robolectric: it takes eight minutes
// and asserts nothing, and only checkCardDesignParity reads what it writes. So testAndroidHostTest
// runs it only when a build asks for the Android library, and `test` stays the checks.
val androidLibraryRequested: Boolean =
  gradle.startParameter.taskNames.any { name ->
    name.substringAfterLast(':') in setOf("generateCardDesignsAndroid", "checkCardDesignParity")
  }

// The parity checks are some 17,000 captures, so four test tasks take a share each and run side by
// side, a JVM and a 2g heap each: TestBalloon runs a module's Android suites as one JUnit class,
// which `maxParallelForks` can't split. CardDesignPart reads what a task is for.
val parityShards = 4
val parityTests =
  List(parityShards) { shard ->
    tasks.register<Test>("testAndroidHostTestParity$shard") {
      group = "verification"
      description = "Checks a share of the card designs against their converters, on Android."
      val hostTest = tasks.named<Test>("testAndroidHostTest").get()
      testClassesDirs = hostTest.testClassesDirs
      classpath = hostTest.classpath
      useJUnitPlatform()
      systemProperty("cardDesigns.part", "parity-$shard")
    }
  }

tasks
  .withType<Test>()
  .matching { it.name.startsWith("testAndroidHostTest") }
  .configureEach {
    inputs.files(robolectricSdk)
    // The published sticker-sheet selection is part of the preview discovery contract.
    inputs.file(rootProject.file("catalog.spec.json"))
    inputs.dir(layout.projectDirectory.dir("ui-builder/designs"))
    dependsOn(prepareRobolectricSdk)
    systemProperty("robolectric.offline", "true")
    systemProperty(
      "robolectric.dependency.dir",
      layout.buildDirectory.dir("robolectric-sdk").get().asFile.absolutePath,
    )
    maxHeapSize = "2g"
    systemProperty("cardDesigns.parityShards", parityShards)
  }

tasks
  .withType<Test>()
  .matching { it.name == "testAndroidHostTest" }
  .configureEach {
    systemProperty("cardDesigns.part", if (androidLibraryRequested) "library" else "checks")
    systemProperty("cardDesignsAndroidOut", cardDesignsAndroidOut.absolutePath)
    outputs.dir(cardDesignsAndroidOut)
    // The published library JvmLibraryAndroidPlaybackTest plays, when it has been generated.
    systemProperty("cardDesignsJvmDir", cardDesignsOut.absolutePath)
    inputs.files(fileTree(cardDesignsOut) { include("manifest.json") }).optional()
    mustRunAfter("generateCardDesigns")
  }

tasks.register("generateCardDesignsAndroid") {
  group = "card designs"
  description =
    "Generates the card design library into $cardDesignsAndroidOut, on Android (Robolectric)."
  dependsOn("testAndroidHostTest")
}

tasks.register<JavaExec>("generateCardDesigns") {
  group = "card designs"
  description = "Generates the card design library into $cardDesignsOut, on the JVM."
  val main = kotlin.jvm().compilations.getByName("main")
  classpath(main.output.allOutputs, main.runtimeDependencyFiles)
  mainClass.set("ee.schimke.ha.designs.JvmCardDesignLibraryKt")
  // CheckedInCardDesigns reads ui-builder/designs relative to the module.
  workingDir = layout.projectDirectory.asFile
  inputs.dir(layout.projectDirectory.dir("ui-builder/designs"))
  outputs.dir(cardDesignsOut)
  args(cardDesignsOut.absolutePath)
  maxHeapSize = "2g"
}

// The designs the phone app ships (CardDesignLibrary.BUILT_IN_THEMES): Classic in Material 3 and
// the Home Assistant card style, so the app draws them with no design server. Captured on the JVM
// as the published library is, so each is the same file the server serves for its key. The app
// bundles them as assets (`builtInCardDesigns`) and seeds its design cache from them.
val builtInCardDesignsOut = layout.buildDirectory.dir("built-in-card-designs")
val generateBuiltInCardDesigns by
  tasks.registering(JavaExec::class) {
    group = "card designs"
    description = "Generates the card designs the phone app ships, on the JVM."
    val main = kotlin.jvm().compilations.getByName("main")
    classpath(main.output.allOutputs, main.runtimeDependencyFiles)
    mainClass.set("ee.schimke.ha.designs.BuiltInCardDesignLibraryKt")
    workingDir = layout.projectDirectory.asFile
    inputs.dir(layout.projectDirectory.dir("ui-builder/designs"))
    outputs.dir(builtInCardDesignsOut)
    // Serial 0 and a fixed clock: the same inputs write the same files, so a cached run serves.
    outputs.cacheIf { true }
    args(builtInCardDesignsOut.get().asFile.absolutePath)
    maxHeapSize = "2g"
  }

configurations.consumable("builtInCardDesigns") {
  outgoing.artifact(builtInCardDesignsOut) { builtBy(generateBuiltInCardDesigns) }
}

// Whether the two libraries draw the same, key by key (CardDesignLibraryParity): both drawings of
// any difference land in build/card-design-parity/.
tasks.register<JavaExec>("checkCardDesignParity") {
  group = "card designs"
  description = "Checks the Android and JVM card design libraries draw the same."
  dependsOn("generateCardDesignsAndroid", "generateCardDesigns")
  val main = kotlin.jvm().compilations.getByName("main")
  classpath(main.output.allOutputs, main.runtimeDependencyFiles)
  mainClass.set("ee.schimke.ha.designs.CardDesignLibraryParityKt")
  args(
    cardDesignsAndroidOut.absolutePath,
    cardDesignsOut.absolutePath,
    layout.buildDirectory.dir("card-design-parity").get().asFile.absolutePath,
  )
  maxHeapSize = "2g"
}

dependencies { robolectricSdk(libs.robolectric.sdk35) }

// RemoteJsonThemeColoursTest reads the ha-cards catalog's policy from disk: declared, so a change
// to it re-runs the test rather than reusing a cached result.
tasks
  .withType<Test>()
  .matching { it.name == "jvmTest" }
  .configureEach {
    inputs
      .file(rootProject.file("ha-cards-catalog/ui-builder.policy.json"))
      .withPropertyName("haCardsPolicy")
    // PhotoWithControlsTest and DevicePackLibraryTest compare the app's widget fixtures with a
    // fresh compile; `-PupdateFixtures=true` rewrites them instead.
    inputs
      .dir(rootProject.file("app/src/test/resources/designs"))
      .withPropertyName("appWidgetFixtures")
    inputs
      .file(rootProject.file("home-assistant/test/thermostat-controls-round.rc"))
      .withPropertyName("webCardFixture")
    systemProperty(
      "updateFixtures",
      providers.gradleProperty("updateFixtures").getOrElse("false"),
    )
  }

// CI runs `./gradlew test` across modules; a multiplatform module has no `test` of its own, so
// without this the library's tests (and its generation) would silently stop running there: the
// Android host tests and the JVM ones (UiBuilderDesignCompilerTest, RemoteJsonThemeColoursTest).
tasks.register("test") { dependsOn("testAndroidHostTest", parityTests, "jvmTest") }
