plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.kotlinSerialization)
    application
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":engine"))
    implementation(libs.kotlinx.coroutinesCore)
    implementation(libs.kotlinx.serializationJson)
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutinesTest)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.launcher)
}

application {
    mainClass.set("dev.pelotasplus.eob3.agentserver.MainKt")
    applicationName = "eob3-agent"
}

tasks.test {
    useJUnitPlatform()
    workingDir = rootProject.projectDir
}
