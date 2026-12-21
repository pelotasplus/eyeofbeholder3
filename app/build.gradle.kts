import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.targets.js.webpack.KotlinWebpackConfig

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKmpLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    applyDefaultHierarchyTemplate {
        common {
            group("skia") {
                withJvm()
                withWasmJs()
                withIos()
            }
        }
    }

    jvm()

    android {
        namespace = "dev.pelotasplus.eob3.app"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        androidResources {
            enable = true
        }
    }

    listOf(
        iosArm64(),
        iosSimulatorArm64(),
    ).forEach { iosTarget ->
        iosTarget.binaries.framework {
            baseName = "Eob3App"
            isStatic = true
        }
    }

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        browser {
            commonWebpackConfig {
                devServer = (devServer ?: KotlinWebpackConfig.DevServer()).copy(open = false)
            }
        }
        binaries.executable()
    }

    sourceSets {
        commonMain.dependencies {
            implementation(project(":engine"))
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation(compose.components.resources)
            implementation(libs.kotlinx.coroutinesCore)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        jvmMain.dependencies {
            implementation(compose.desktop.currentOs)
            implementation(libs.kotlinx.coroutinesSwing)
        }
    }
}

compose.resources {
    packageOfResClass = "dev.pelotasplus.eob3.app.generated.resources"
}

compose.desktop {
    application {
        mainClass = "dev.pelotasplus.eob3.app.MainKt"
    }
}

val stagedGameDataDir = layout.projectDirectory.dir("src/commonMain/composeResources/files/eob3")

val stageGameData by tasks.registering(Copy::class) {
    val sourceDir = providers.gradleProperty("eobGame")
        .map { rootProject.file(it) }
        .orElse(rootProject.file("../EOB3"))
    from(sourceDir) {
        include(
            "EYE.RES",
            "SAVEGAME/SAVEGAME.DIR", "SAVEGAME/ITEMS_*.BIN", "SAVEGAME/LVL*_*.BIN",
            "CHARGEN/CREATE.SAV", "TRANSFER.SAV",
            "INTRO.GFF", "LICH.GFF", "DARK.GFF", "FINALE.GFF",
        )
    }
    into(stagedGameDataDir)
    doLast {
        val root = stagedGameDataDir.asFile
        val manifest = root.walkTopDown()
            .filter { it.isFile && it.name != "files.txt" }
            .map { it.relativeTo(root).invariantSeparatorsPath }
            .sorted()
            .joinToString("\n", postfix = "\n")
        root.resolve("files.txt").writeText(manifest)
    }
}

tasks.matching { it.name.startsWith("copyNonXmlValueResources") || it.name.startsWith("prepareComposeResources") }
    .configureEach { mustRunAfter(stageGameData) }
