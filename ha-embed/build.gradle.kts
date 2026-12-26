plugins {
  id("harc.base-conventions")
  id("harc.publishing")
  alias(libs.plugins.kotlin.multiplatform)
  alias(libs.plugins.testballoon)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.android.kmp.library)
  alias(libs.plugins.compose.multiplatform)
  alias(libs.plugins.compose.compiler)
}

// What an app embeds to show part of a person's home as live cards: sign-in, a scoped connection,
// a template for which cards, and the composables that draw them. See docs/embedding.md.
kotlin {
  jvmToolchain(libs.versions.java.get().toInt())
  android {
    namespace = "ee.schimke.ha.embed"
    compileSdk {
      version = release(libs.versions.android.compileSdk.get().toInt()) { minorApiLevel = 2 }
    }
    minSdk = libs.versions.android.minSdk.get().toInt()
    withHostTest {}
  }
  jvm()
  @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class) wasmJs { browser() }
  iosArm64()
  iosSimulatorArm64()
  sourceSets {
    // Files, which Android and the desktop keep alike.
    androidMain { kotlin.srcDir("src/jdkMain/kotlin") }
    jvmMain { kotlin.srcDir("src/jdkMain/kotlin") }
    commonMain.dependencies {
      api(project.dependencies.platform(libs.rc.players.bom))
      // Public API: `HaSnapshot`, `CardConfig`, `HaClient`, `HaAction`.
      api(project(":ha-model"))
      api(project(":ha-client"))
      api(project(":rc-converter"))
      implementation(project(":rc-player-ui"))
      implementation(libs.rc.player.compose)
      implementation(libs.cmp.runtime)
      implementation(libs.cmp.ui)
      implementation(libs.cmp.foundation)
      implementation(libs.cmp.material3)
      implementation(libs.androidx.lifecycle.runtime.compose)
      implementation(libs.kotlinx.coroutines.core)
      implementation(libs.kotlinx.serialization.json)
    }
    commonTest.dependencies {
      implementation(libs.kotlin.test)
      implementation(libs.kotlinx.coroutines.test)
      implementation(libs.ktor.client.mock)
    }
    androidMain.dependencies {
      implementation(libs.activity.compose)
      implementation(libs.androidx.browser)
    }
    jvmMain.dependencies { implementation(libs.desktop.keyring) }
    jvmTest.dependencies {
      implementation(compose.desktop.currentOs)
      implementation(libs.ktor.server.cio)
      implementation(libs.ktor.server.websockets)
    }
  }
}

mavenPublishing {
  pom {
    name.set("Home Assistant cards for apps")
    description.set(
      "Sign an app in to a person's Home Assistant, find its devices there and show them as live cards: Compose Multiplatform",
    )
  }
}
