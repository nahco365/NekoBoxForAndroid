plugins {
    `java-gradle-plugin`
    `kotlin-dsl`
}

apply(from = "../repositories.gradle.kts")

dependencies {
    // Gradle Plugins
    implementation("com.android.tools.build:gradle:9.3.0")
    // Match the Kotlin Gradle plugin bundled with AGP.
    implementation("org.jetbrains.kotlin:compose-compiler-gradle-plugin:2.2.10")
}
