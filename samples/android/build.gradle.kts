plugins {
  id("harc.base-conventions")
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
}

// The five samples as Android apps, one flavour each: `:samples:android:installWledDebug`.
val apps =
  mapOf(
    "wled" to "WLED",
    "print-watch" to "Print Watch",
    "front-door" to "Front Door",
    "now-playing" to "Now Playing",
    "battery-check" to "Battery Check",
  )

android {
  namespace = "ee.schimke.ha.samples"
  compileSdk {
    version = release(libs.versions.android.compileSdk.get().toInt()) { minorApiLevel = 2 }
  }
  defaultConfig {
    minSdk = libs.versions.android.minSdk.get().toInt()
    targetSdk = libs.versions.android.targetSdk.get().toInt()
    versionCode = 1
    versionName = "0.1.0"
  }
  flavorDimensions += "app"
  productFlavors {
    for ((id, label) in apps) {
      val word = id.replace("-", "")
      create(word) {
        dimension = "app"
        applicationId = "ee.schimke.ha.samples.$word"
        // The application id is the redirect's scheme too: no other app on the phone has it.
        manifestPlaceholders += mapOf("sampleId" to id, "sampleName" to label)
      }
    }
  }
  buildTypes {
    // Shrunk as an app in a store would be, and signed so that it installs: these are samples.
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
      signingConfig = signingConfigs.getByName("debug")
    }
  }
  buildFeatures { compose = true }
  compileOptions {
    sourceCompatibility = JavaVersion.toVersion(libs.versions.java.get())
    targetCompatibility = JavaVersion.toVersion(libs.versions.java.get())
  }
  kotlin { jvmToolchain(libs.versions.java.get().toInt()) }
}

dependencies {
  implementation(project(":samples:shared"))
  implementation(platform(libs.compose.bom))
  implementation(libs.activity.compose)
  // compose-preview's discovery fails on a Compose module without it; see :demo-app.
  implementation(libs.compose.ui.tooling.preview)
}
