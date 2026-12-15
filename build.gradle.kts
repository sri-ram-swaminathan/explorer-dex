plugins {
    id("com.android.application") version "9.5.3" apply false
    // AGP 9 compiles Kotlin itself; this plugin's version also pins the Kotlin compiler.
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.20" apply false
}
