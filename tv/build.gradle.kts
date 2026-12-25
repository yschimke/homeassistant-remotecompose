plugins {
  id("harc.base-conventions")
  alias(libs.plugins.android.application)
  alias(libs.plugins.testballoon)
  alias(libs.plugins.compose.compiler)
}

android {
  namespace = "ee.schimke.terrazzo.tv"
  compileSdk {
    version = release(libs.versions.android.compileSdk.get().toInt()) { minorApiLevel = 2 }
  }
  defaultConfig {
    applicationId = "ee.schimke.terrazzo.tv"
    // Match rc-components' minSdk (29). Android TV 10 (API 29) is
    // a reasonable floor for HA dashboards; dropping lower would
    // need a tools:overrideLibrary escape hatch.
    minSdk = libs.versions.android.minSdk.get().toInt()
    targetSdk = libs.versions.android.targetSdk.get().toInt()
    versionCode = 1
    versionName = "0.1.0"
    // AppAuth (in terrazzo-core) declares its redirect receiver through this manifest placeholder.
    // The TV has no browser to use it with: it signs in through a phone's (signin/Pairing.kt).
    manifestPlaceholders["appAuthRedirectScheme"] = "rcha"
  }
  buildFeatures { compose = true }
  compileOptions {
    sourceCompatibility = JavaVersion.toVersion(libs.versions.java.get())
    targetCompatibility = JavaVersion.toVersion(libs.versions.java.get())
  }
  kotlin { jvmToolchain(libs.versions.java.get().toInt()) }
  testOptions { unitTests.isIncludeAndroidResources = true }
}

dependencies {
  implementation(project(":app-ui"))
  implementation(project(":rc-components"))
  // The kiosk's headline cards are real HA cards, converted and played like the dashboard's.
  implementation(project(":rc-converter"))
  implementation(project(":ha-model"))
  implementation(project(":ha-client"))
  // The session, sign-in, tokens and offline cache, as the phone has them.
  implementation(project(":terrazzo-core"))
  implementation(project(":rc-image-coil"))
  implementation(libs.kotlinx.serialization.json)

  implementation(platform(libs.compose.bom))
  implementation(libs.compose.ui)
  implementation(libs.compose.foundation)
  implementation(libs.compose.material3)
  implementation(libs.compose.ui.text.google.fonts)
  implementation(libs.compose.ui.tooling.preview)
  debugImplementation(libs.compose.ui.tooling)
  implementation(libs.activity.compose)

  implementation(libs.tv.material)

  implementation(libs.androidx.datastore.preferences)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.androidx.lifecycle.runtime.compose)

  implementation(libs.coil)
  implementation(libs.coil.network.okhttp)

  // Sign-in: the page a phone opens, and the QR code that points at it.
  implementation(libs.ktor.client.core)
  implementation(libs.ktor.server.core)
  implementation(libs.ktor.server.cio)
  implementation(libs.zxing.core)

  testImplementation(libs.kotlin.test)
  testImplementation(libs.kotlin.test.junit5)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.ktor.server.test.host)
}
