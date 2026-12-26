import com.ncorti.ktfmt.gradle.FormattingOptionsBean
import com.ncorti.ktfmt.gradle.KtfmtExtension
import com.ncorti.ktfmt.gradle.tasks.KtfmtCheckTask
import com.ncorti.ktfmt.gradle.tasks.KtfmtFormatTask
import org.gradle.api.tasks.testing.logging.TestExceptionFormat

// Shared ktfmt + dependency-hygiene conventions, applied per-project via
// `plugins { id("harc.base-conventions") }`. This replaces the former root
// `allprojects {}` block with a single per-project convention plugin. It lives
// in an included `build-logic` build (not the build scripts themselves or a
// `buildSrc`/applied-script) so the ktfmt config is written once; see
// `build-logic/build.gradle.kts` for the classloader reasoning that makes
// hosting ktfmt here work.

// Applied imperatively rather than via a `plugins {}` block to skip precompiled
// accessor generation for it; the typed `KtfmtExtension` API is still available
// because the plugin is on this build's classpath.
pluginManager.apply("com.ncorti.ktfmt.gradle")

extensions.configure<KtfmtExtension> { googleStyle() }

// ktfmt-gradle 0.26 wires its Android source-set tasks through the legacy
// AGP `BaseExtension` / `AndroidSourceSet` API, which AGP 9 removed. The
// failure is swallowed inside a `runCatching`, so `com.android.*` modules end
// up with only their `*.kts` scripts validated and every `src/**/*.kt` file
// silently unchecked (the lifecycle `ktfmtCheck` passes while formatting has
// actually drifted). Until the plugin gains AGP-9 support, register the
// missing Kotlin source-set tasks ourselves and hang them off the lifecycle
// `ktfmtCheck` / `ktfmtFormat` tasks. KMP-Android modules already get their
// common/jvm source sets from the multiplatform path, so only their
// `android*` source sets need patching here.
run {
  val project = project
  val ktfmtExt = extensions.getByType<KtfmtExtension>()

  fun registerAndroidKtfmt(taskSuffix: String, vararg includes: String) {
    if (project.tasks.findByName("ktfmtCheck$taskSuffix") != null) return
    val ktSources =
      project.fileTree("src") {
        includes.forEach { include(it) }
        exclude("**/build/**")
      }
    // Mirror whatever style the extension resolved to (currently googleStyle).
    // FormattingOptionsBean is Serializable, so build it eagerly to stay
    // configuration-cache friendly rather than capturing the extension.
    val options =
      FormattingOptionsBean(
        ktfmtExt.maxWidth.get(),
        ktfmtExt.blockIndent.get(),
        ktfmtExt.continuationIndent.get(),
        ktfmtExt.trailingCommaManagementStrategy.get(),
        ktfmtExt.removeUnusedImports.get(),
        ktfmtExt.debuggingPrintOpsAfterFormatting.get(),
      )
    val classpath = ktfmtExt.useClassloaderIsolation.get()
    val ktfmtClasspathCfg = project.configurations.named("ktfmt")
    val check =
      project.tasks.register<KtfmtCheckTask>("ktfmtCheck$taskSuffix") {
        setSource(ktSources)
        ktfmtClasspath.from(ktfmtClasspathCfg)
        formattingOptionsBean.set(options)
        includeOnly.set("")
        useClassloaderIsolation.set(classpath)
      }
    val format =
      project.tasks.register<KtfmtFormatTask>("ktfmtFormat$taskSuffix") {
        setSource(ktSources)
        ktfmtClasspath.from(ktfmtClasspathCfg)
        formattingOptionsBean.set(options)
        includeOnly.set("")
        useClassloaderIsolation.set(classpath)
      }
    project.tasks.named("ktfmtCheck") { dependsOn(check) }
    project.tasks.named("ktfmtFormat") { dependsOn(format) }
  }

  pluginManager.withPlugin("com.android.application") {
    registerAndroidKtfmt("AndroidSources", "**/*.kt")
  }
  pluginManager.withPlugin("com.android.library") {
    registerAndroidKtfmt("AndroidSources", "**/*.kt")
  }
  pluginManager.withPlugin("com.android.kotlin.multiplatform.library") {
    registerAndroidKtfmt("AndroidSources", "android*/**/*.kt")
  }
}

// compose-preview renders at the module's compileSdk, capped at its highest supported level: 36
// through plugin 2.60, 37 from 2.66. Under Robolectric's SDK 37 sandbox most RemoteCompose card
// previews capture before their player draws and come out blank, so render at 36 unless a module
// pins its own `composePreview.sdkVersion`. The plugin is usually injected by the CLI's init script
// rather than declared here, so its extension type isn't on this classpath.
pluginManager.withPlugin("ee.schimke.composeai.preview") {
  @Suppress("UNCHECKED_CAST")
  val sdkVersion =
    extensions.getByName("composePreview").withGroovyBuilder { getProperty("sdkVersion") }
      as Property<Int>
  sdkVersion.convention(36)
}

// Unify every `org.hamcrest:*` coord on the 2.x unified jar. JUnit 4 and
// Espresso still pull `hamcrest-core:1.3` (and the split `-library` /
// `-integration` jars) transitively; their classes overlap with the
// unified `org.hamcrest:hamcrest:2.2` that newer test deps resolve to,
// tripping a duplicate-class check at android-test build time.
//
// Align `androidx.concurrent:*` on 1.2.0. AGP resolves the androidTest
// runtime classpath consistently with the app's main runtime classpath, so
// main's resolved `concurrent-futures` version is injected as a `strictly`
// constraint on `debugAndroidTestRuntimeClasspath`. Main resolves it to
// 1.1.0, but that same test classpath pulls `androidx.test.ext:junit:1.3.0`,
// which needs 1.2.0 — the strict-1.1.0 vs 1.2.0 pair is unresolvable and
// fails the lint-model / android-test tasks. Forcing 1.2.0 (a compatible
// minor bump) makes both classpaths agree.
configurations.all {
  resolutionStrategy.eachDependency {
    if (requested.group == "org.hamcrest") {
      useTarget("org.hamcrest:hamcrest:3.0")
      because("Unify hamcrest split 1.3 jars with the 2.x unified jar")
    }
    if (requested.group == "androidx.concurrent") {
      useVersion("1.2.0")
      because(
        "Align concurrent-futures across the main + androidTest classpaths (consistent resolution)"
      )
    }
  }
}

/**
 * Aligns the whole `org.bouncycastle:*` family — `bcprov` / `bcutil` / `bcpkix` / `bcmail` /
 * `bctls` — on one version.
 *
 * BouncyCastle publishes those as separate module coordinates with no Gradle platform or BOM, so
 * nothing tells Gradle they're one release train. It will happily resolve `bcprov-jdk18on` to 1.85
 * (Robolectric's floor, reached through the compose-preview renderer) while leaving `bcutil` /
 * `bcpkix` at 1.84 (this repo's own `mockserver` test dependency). Mixed provider and asn1 classes
 * are how `compositekem.KeyFactorySpi.<clinit>` ends up referencing an `IANAObjectIdentifiers`
 * field the other jar's version doesn't define — `NoSuchFieldError`, and every a11y preview fails
 * (#495).
 *
 * This replaces the `useVersion("1.84")` force that #495 landed. Two reasons a virtual platform is
 * the better shape:
 * - The force had become a **downgrade** — Robolectric wants 1.85 — and every upstream BC bump
 *   meant editing this file again, with nothing failing loudly when it went stale.
 * - `belongsTo` states the actual fact (these modules are one unit) and lets Gradle's normal
 *   conflict resolution pick the highest version any member asks for, so the family stays coherent
 *   with no hardcoded number to maintain.
 *
 * The *other* half of #495 — the same module arriving at two versions because the render classpath
 * concatenated several independently-resolved graphs — is fixed upstream in compose-ai-tools#2739
 * (shipped in 0.17.21), so this rule only has to keep the family internally consistent.
 */
abstract class BouncyCastleAlignmentRule : ComponentMetadataRule {
  override fun execute(context: ComponentMetadataContext) {
    val id = context.details.id
    if (id.group == "org.bouncycastle") {
      context.details.belongsTo("org.bouncycastle:bouncycastle-virtual-platform:${id.version}")
    }
  }
}

dependencies { components.all(BouncyCastleAlignmentRule::class.java) }

// test-only: begin
// A failure prints its message and whole stack trace: CI keeps the log, not the HTML report.
tasks.withType<Test>().configureEach { testLogging { exceptionFormat = TestExceptionFormat.FULL } }

// Unit tests run on JUnit 6: a Kotlin/JVM module's `test`, a multiplatform module's `jvmTest` and
// `testAndroidHostTest`, and an Android module's `test<Variant>UnitTest`. Matched by name, because the
// compose-preview plugin adds render tasks of the same type with a classpath of their own.
// Tests are TestBalloon suites; a JUnit class that needs `@RunWith` imports `org.junit.Test`, which the
// vintage engine runs, because `kotlin.test.Test` is a Jupiter test here and ignores the runner.
fun runOnJUnitPlatform(testTasks: Regex, runtimeOnly: String) {
  tasks.withType<Test>().configureEach { if (testTasks.matches(name)) useJUnitPlatform() }
  configurations.configureEach {
    if (name == runtimeOnly) {
      val libs = project.extensions.getByType<VersionCatalogsExtension>().named("libs")
      val handler = project.dependencies
      handler.add(name, handler.platform(libs.findLibrary("junit-bom").get()))
      handler.add(name, libs.findLibrary("junit-jupiter-engine").get())
      handler.add(name, libs.findLibrary("junit-platform-launcher").get())
    }
  }
}

pluginManager.withPlugin("org.jetbrains.kotlin.jvm") {
  runOnJUnitPlatform(Regex("test"), "testRuntimeOnly")
}

pluginManager.withPlugin("org.jetbrains.kotlin.multiplatform") {
  runOnJUnitPlatform(Regex("jvmTest"), "jvmTestRuntimeOnly")
  runOnJUnitPlatform(Regex("testAndroidHostTest"), "androidHostTestRuntimeOnly")
}

for (plugin in listOf("com.android.application", "com.android.library")) {
  pluginManager.withPlugin(plugin) {
    runOnJUnitPlatform(Regex("test\\w+UnitTest"), "testRuntimeOnly")
  }
}
// test-only: end

// test-only: begin
// A module that applies the TestBalloon plugin writes its tests as suites, beside any JUnit classes it
// has. Android's unit tests run it through JUnit 4, so they need the vintage
// engine: without it the suites are silently skipped. Device tests are here because the compiler
// plugin runs on them too, and stops the build if it can't find the framework. Graphics mode is a
// property of the task because a `robolectricTestSuite` has no setting for it.
pluginManager.withPlugin("de.infix.testBalloon") {
  tasks.withType<Test>().configureEach { systemProperty("robolectric.graphicsMode", "NATIVE") }
  val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
  val androidApp =
    pluginManager.hasPlugin("com.android.application") ||
      pluginManager.hasPlugin("com.android.library")
  val unitTest = if (androidApp) "test" else "androidHostTest"
  fun add(configuration: String, library: String) {
    dependencies.add(configuration, libs.findLibrary(library).get())
  }
  configurations.configureEach {
    when (name) {
      "testImplementation",
      "commonTestImplementation" -> add(name, "testballoon-framework-core")
      // AGP warns about these dependencies in a module without device tests.
      "androidTestImplementation" ->
        if (file("src/androidTest").isDirectory) add(name, "testballoon-framework-core")
    }
    when (name) {
      "${unitTest}Implementation" -> add(name, "junit")
      "${unitTest}RuntimeOnly" -> add(name, "junit-vintage-engine")
    }
  }
}
// test-only: end
