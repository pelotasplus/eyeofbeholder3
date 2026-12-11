plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.kotlinSerialization)
    application
}

kotlin {
    jvmToolchain(21)
}

application {
    mainClass.set("dev.pelotasplus.eob3.probe.MainKt")
}

dependencies {
    implementation(project(":engine"))
    implementation(libs.kotlinx.serializationJson)
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutinesCore)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.launcher)
}

// The game data and the fixtures are found by paths relative to the repository root ("../EOB3",
// "fixtures/eob3"). From probe/ they would not resolve and every test would skip as "not staged".
// Gradle cannot see those files as inputs, so a run that skipped for want of them must never be
// reused once they appear: the tests always run.
tasks.test {
    useJUnitPlatform()
    workingDir = rootProject.projectDir
    outputs.upToDateWhen { false }
    outputs.cacheIf { false }
    testLogging {
        events("passed", "skipped", "failed")
    }
}

tasks.named<JavaExec>("run") {
    workingDir = rootProject.projectDir
}
