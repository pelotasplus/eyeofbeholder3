plugins {
    base
    alias(libs.plugins.kotlinJvm) apply false
    alias(libs.plugins.kotlinMultiplatform) apply false
    alias(libs.plugins.androidApplication) apply false
    alias(libs.plugins.androidKmpLibrary) apply false
    alias(libs.plugins.kotlinSerialization) apply false
    alias(libs.plugins.composeMultiplatform) apply false
    alias(libs.plugins.composeCompiler) apply false
}

val checkNoGameData by tasks.registering(CheckNoGameDataTask::class) {
    repoRoot.set(layout.projectDirectory)
}

tasks.named("check") {
    dependsOn(checkNoGameData)
}
