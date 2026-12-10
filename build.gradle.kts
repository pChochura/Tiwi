// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
  alias(libs.plugins.android.application) apply false
  alias(libs.plugins.compose.compiler) apply false
  alias(libs.plugins.kotlin.serialization) apply false
  alias(libs.plugins.kotlin.parcelize) apply false
  alias(libs.plugins.androidx.baselineprofile) apply false
  alias(libs.plugins.android.test) apply false
}

// Opt-in Compose compiler reports: ./gradlew assembleRelease -PcomposeReports=true
// Output: <module>/build/compose_reports/ (see docs/PERFORMANCE_BASELINE.md).
if (providers.gradleProperty("composeReports").orNull == "true") {
  subprojects {
    plugins.withId("org.jetbrains.kotlin.plugin.compose") {
      extensions.configure<org.jetbrains.kotlin.compose.compiler.gradle.ComposeCompilerGradlePluginExtension> {
        reportsDestination.set(layout.buildDirectory.dir("compose_reports"))
        metricsDestination.set(layout.buildDirectory.dir("compose_reports"))
      }
    }
  }
}
