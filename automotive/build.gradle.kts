val automotiveVersionName = "1.12.0" // x-release-please-version

// The phone app's package id and version, in a version code lane of its own: `:app` ends in 0,
// `:wear` in 2, this in 4.
val automotiveVersionCode: Int = run {
  val parts = automotiveVersionName.split(".", "-").mapNotNull { it.toIntOrNull() }
  val major = parts.getOrNull(0) ?: 0
  val minor = parts.getOrNull(1) ?: 0
  val patch = parts.getOrNull(2) ?: 0
  (major * 10_000 + minor * 100 + patch) * 10 + 4
}

plugins {
  id("harc.base-conventions")
  alias(libs.plugins.android.application)
  alias(libs.plugins.testballoon)
  alias(libs.plugins.metro)
}

// Terrazzo installed in a car that runs Android Automotive: the screens of `:car`, with the
// sign-in such a car needs, having no phone to do it on (docs/architecture/car.md). Android Auto,
// where the phone's own app shows on the car's display, is `:app`.
android {
  namespace = "ee.schimke.terrazzo.automotive"
  compileSdk {
    version = release(libs.versions.android.compileSdk.get().toInt()) { minorApiLevel = 2 }
  }
  defaultConfig {
    applicationId = "ee.schimke.harc"
    minSdk = libs.versions.android.minSdk.get().toInt()
    targetSdk = libs.versions.android.targetSdk.get().toInt()
    versionCode = automotiveVersionCode
    versionName = automotiveVersionName
    // AppAuth declares its redirect receiver through this manifest placeholder.
    manifestPlaceholders["appAuthRedirectScheme"] = "rcha"
  }
  compileOptions {
    sourceCompatibility = JavaVersion.toVersion(libs.versions.java.get())
    targetCompatibility = JavaVersion.toVersion(libs.versions.java.get())
  }
  kotlin { jvmToolchain(libs.versions.java.get().toInt()) }
}

// A phone emulator can't install this app, whose package id is the phone app's too: nothing of it
// may go to the device where that app's tests run.
androidComponents { beforeVariants { it.androidTest.enable = false } }

dependencies {
  implementation(project(":car"))
  implementation(project(":terrazzo-core"))
  implementation(libs.androidx.car.app.automotive)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.kotlinx.coroutines.core)

  testImplementation(libs.kotlin.test)
  testImplementation(libs.kotlin.test.junit5)
}
