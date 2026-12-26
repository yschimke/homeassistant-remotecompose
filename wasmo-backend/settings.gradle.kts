// A build of its own, not a module of the main one: it needs Wasmo's source, a JVM 25 and Wasmo's
// `wkg` tool, which nothing else in this repository does. See README.md.
pluginManagement {
  repositories {
    gradlePluginPortal()
    mavenCentral()
  }
}

val wasmoDir =
  requireNotNull(providers.gradleProperty("wasmoDir").orNull) {
    "Pass -PwasmoDir=<checkout of Wasmo at the commit in wasmo-commit.txt>; see README.md"
  }

dependencyResolutionManagement {
  repositories { mavenCentral() }
  versionCatalogs {
    create("libs") { from(files("../gradle/libs.versions.toml")) }
    // Libraries shared with Wasmo take its versions, because it is what runs this code.
    create("wasmo") { from(files("$wasmoDir/gradle/libs.versions.toml")) }
  }
}

rootProject.name = "wasmo-backend"

// Wasmo doesn't publish its app interfaces, so they are built from source.
includeBuild(wasmoDir) {
  dependencySubstitution {
    substitute(module("wasmo:platform-api")).using(project(":platform:api"))
    substitute(module("wasmo:platform-testing")).using(project(":platform:testing"))
    substitute(module("wasmo:wasmox-sql")).using(project(":wasmox:wasmox-sql"))
  }
}
