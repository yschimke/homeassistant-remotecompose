plugins {
  id("harc.base-conventions")
  id("harc.publishing")
  alias(libs.plugins.kotlin.multiplatform)
  alias(libs.plugins.testballoon)
  alias(libs.plugins.android.kmp.library)
  alias(libs.plugins.compose.multiplatform)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
}

// Cards are written once, in commonMain, against rc-players' Compose Multiplatform creation API
// (`ee.schimke.composeai.rccreation`), and captured with it on every target, Android included.
// AndroidX's own `remote-creation-compose` is not a dependency here: it stays where the platform
// needs it (Glance Wear, Wear `remote-material3`), in the modules that use those.
kotlin {
  jvmToolchain(libs.versions.java.get().toInt())
  android {
    namespace = "ee.schimke.ha.rc.components"
    compileSdk {
      version = release(libs.versions.android.compileSdk.get().toInt()) { minorApiLevel = 2 }
    }
    minSdk = libs.versions.android.minSdk.get().toInt()
    androidResources { enable = true }
    withHostTest {}
  }
  jvm()
  @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class) wasmJs { browser() }
  iosArm64()
  iosSimulatorArm64()
  // Skia encodes and decodes images on every target but Android: `nonAndroidMain`.
  @OptIn(org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi::class)
  applyDefaultHierarchyTemplate {
    common {
      group("nonAndroid") {
        withJvm()
        withWasmJs()
        withIosArm64()
        withIosSimulatorArm64()
      }
    }
  }
  sourceSets {
    commonMain.dependencies {
      api(project.dependencies.platform(libs.rc.players.bom))
      implementation(libs.rc.player.protocol)
      // The capture profiles (CaptureProfile.kt): rc-widget-creation's for the app's players and a
      // Wear widget, and a launcher's made from rc-player-edit's table of what it decodes.
      api(libs.rc.widget.creation)
      implementation(libs.rc.player.edit)
      api(project(":rc-material3-motion"))
      // Material Design Icons by name, for the icons Home Assistant draws inline.
      api(project(":rc-mdi-icons"))
      api(libs.rc.creation.compose)
      api(libs.rc.creation.compose.ui)
      api(libs.rc.creation.foundation)
      implementation(libs.cmp.runtime)
      implementation(libs.cmp.ui)
      implementation(libs.cmp.foundation)
      implementation(libs.cmp.material3)
      implementation(libs.cmp.material.icons.extended)
      api(libs.materialkolor)
      implementation(libs.kotlinx.serialization.json)
      implementation(libs.jetbrains.markdown)
    }
    androidMain.dependencies {
      implementation(project.dependencies.platform(libs.compose.bom))
      implementation(libs.compose.ui.text.google.fonts)
      // `Limits`, to let documents with URL images parse (RemoteImageSupport).
      implementation(libs.remote.core)
      // `Rc.AndroidColors`: the system colour resource ids a themed colour names (SystemHaTheme).
      implementation(libs.remote.creation.core)
    }
    getByName("androidHostTest").dependencies {
      implementation(libs.kotlin.test)
      implementation(libs.kotlin.test.junit5)
    }
  }
}

// CI runs `./gradlew test` across modules; a multiplatform module has no `test` of its own, so
// without this the card tests would silently stop running there.
tasks.register("test") { dependsOn("testAndroidHostTest") }

mavenPublishing {
  pom {
    name.set("Home Assistant Remote Compose components")
    description.set(
      "Remote Compose card components and themes for Home Assistant cards, independent of the Home Assistant model: Compose Multiplatform",
    )
  }
}
