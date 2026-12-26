plugins {
    alias(libs.plugins.android.application) apply false
    // AGP 9 compiles Kotlin itself (built-in Kotlin) with whichever Kotlin Gradle plugin is on the
    // build classpath; declaring it here pins that to the Compose compiler's version instead of
    // the older one AGP depends on. It is never applied to a module.
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
