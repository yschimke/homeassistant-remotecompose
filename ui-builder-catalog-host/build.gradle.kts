plugins {
  id("harc.base-conventions")
  alias(libs.plugins.android.library)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.testballoon)
}

android {
  namespace = "ee.schimke.catalog.host"
  compileSdk {
    version = release(libs.versions.android.compileSdk.get().toInt()) { minorApiLevel = 2 }
  }
  defaultConfig { minSdk = libs.versions.android.minSdk.get().toInt() }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
  }
  kotlin { jvmToolchain(21) }
  testOptions { unitTests.isIncludeAndroidResources = true }
}

val robolectricSdk by configurations.creating {
  isCanBeConsumed = false
  isTransitive = false
}
val prepareRobolectricSdk by
  tasks.registering(Sync::class) {
    from(robolectricSdk)
    into(layout.buildDirectory.dir("robolectric-sdk"))
  }

dependencies {
  implementation(platform(libs.rc.players.bom))
  // Matches Robolectric 4.17's SDK 35 provider; resolve with Gradle, not a hidden test download.
  robolectricSdk(libs.robolectric.sdk35)
  // SDK bytecode is portable Compose; use this app's Android Compose runtime, not Desktop jars.
  implementation("ee.schimke.composeai:ui-builder-renderer-sdk:0.0.0") {
    exclude(group = "org.jetbrains.compose.runtime")
    exclude(group = "org.jetbrains.compose.foundation")
    exclude(group = "org.jetbrains.compose.ui")
    exclude(group = "org.jetbrains.compose.material")
  }
  implementation(platform(libs.compose.bom))
  implementation(libs.compose.ui)
  implementation(libs.compose.foundation)
  implementation(libs.compose.material3)
  // A standard Compose library, like the engines: the catalog's icon keys resolve to its glyphs.
  implementation(libs.compose.material.icons.extended)
  implementation(libs.kotlinx.serialization.json)
  // Runtime engines are supplied by the host. No Home Assistant classes enter this classpath.
  implementation(libs.remote.creation.compose)
  implementation(libs.remote.creation)
  implementation(libs.remote.creation.core)
  implementation(libs.remote.core)
  implementation(libs.remote.material3)
  implementation(libs.remote.player.core)
  implementation(libs.remote.player.compose)
  implementation(libs.remote.tooling.preview)
  // The Compose Multiplatform Remote Compose engine the packaged card players render through.
  implementation(libs.rc.player.compose)
  // The creation API the packaged cards are written against and captured with.
  implementation(libs.rc.creation.compose)
  implementation(libs.rc.creation.compose.ui)
  implementation(libs.rc.creation.foundation)
  implementation(libs.rc.widget.creation)
  implementation(libs.rc.player.edit)
  implementation(libs.rc.player.protocol)
  implementation(libs.materialkolor)
  testImplementation(libs.kotlin.test.junit5)
  testImplementation(libs.robolectric)
  testImplementation(libs.testballoon.integration.robolectric)
  testImplementation(libs.compose.ui.test.junit4)
  debugImplementation(libs.compose.ui.test.manifest)
}

tasks.withType<Test>().configureEach {
  outputs.dir(layout.buildDirectory.dir("renders/$name"))
  inputs.files(robolectricSdk)
  systemProperty(
    "typedCatalogRenders",
    layout.buildDirectory.dir("renders/$name").get().asFile.absolutePath,
  )
  dependsOn(prepareRobolectricSdk)
  systemProperty("robolectric.offline", "true")
  systemProperty(
    "robolectric.dependency.dir",
    layout.buildDirectory.dir("robolectric-sdk").get().asFile.absolutePath,
  )
}

val installedBundle =
  providers.gradleProperty("typedCatalogAndroidBundle").orNull?.let { rootProject.file(it) }
    ?: rootProject.file("ui-builder-catalog/build/installed-android-catalog")

tasks.withType<Test>().configureEach {
  if (!providers.gradleProperty("typedCatalogAndroidBundle").isPresent) {
    mustRunAfter(":ui-builder-catalog:unpackAndroidCatalogBundle")
  }
  inputs.dir(installedBundle)
  systemProperty("typedCatalogAndroidBundle", installedBundle.absolutePath)
}
