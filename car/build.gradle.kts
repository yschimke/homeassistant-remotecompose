plugins {
  id("harc.base-conventions")
  alias(libs.plugins.android.library)
  alias(libs.plugins.testballoon)
  alias(libs.plugins.metro)
}

// Terrazzo's screens for a car's display, on the Android for Cars App Library: `:app` shows them
// through Android Auto and `:automotive` in cars that run Android (docs/architecture/car.md).
android {
  namespace = "ee.schimke.terrazzo.car"
  compileSdk {
    version = release(libs.versions.android.compileSdk.get().toInt()) { minorApiLevel = 2 }
  }
  defaultConfig {
    minSdk = libs.versions.android.minSdk.get().toInt()
    // For the tests' manifest: AppAuth (:terrazzo-core) declares its redirect receiver through it.
    manifestPlaceholders["appAuthRedirectScheme"] = "rcha"
  }
  compileOptions {
    sourceCompatibility = JavaVersion.toVersion(libs.versions.java.get())
    targetCompatibility = JavaVersion.toVersion(libs.versions.java.get())
  }
  kotlin { jvmToolchain(libs.versions.java.get().toInt()) }
  testOptions { unitTests.isIncludeAndroidResources = true }
}

// Its tests run on the JVM. An empty device test would only get in the way of the other modules'
// tests, which share one emulator.
androidComponents { beforeVariants { it.androidTest.enable = false } }

dependencies {
  api(project(":terrazzo-core"))
  api(libs.androidx.car.app)
  implementation(project(":ha-model"))
  implementation(project(":ha-client"))
  // The icons, and which controls open the house (HaIconMap, HighRiskActions).
  implementation(project(":rc-converter"))
  implementation(platform(libs.compose.bom))
  implementation(libs.compose.ui)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.kotlinx.serialization.json)

  testImplementation(libs.kotlin.test)
  testImplementation(libs.kotlin.test.junit5)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.androidx.car.app.testing)
  testImplementation(libs.robolectric)
  testImplementation(libs.testballoon.integration.robolectric)
}

// Robolectric's SDK jar, resolved by Gradle (offline at test time), as in `:rc-converter`.
val robolectricSdk by configurations.creating {
  isCanBeConsumed = false
  isTransitive = false
}
val prepareRobolectricSdk by
  tasks.registering(Sync::class) {
    from(robolectricSdk)
    into(layout.buildDirectory.dir("robolectric-sdk"))
  }

tasks.withType<Test>().configureEach {
  inputs.files(robolectricSdk)
  dependsOn(prepareRobolectricSdk)
  systemProperty("robolectric.offline", "true")
  systemProperty(
    "robolectric.dependency.dir",
    layout.buildDirectory.dir("robolectric-sdk").get().asFile.absolutePath,
  )
}

dependencies { robolectricSdk(libs.robolectric.sdk35) }
