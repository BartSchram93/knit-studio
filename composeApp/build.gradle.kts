// :composeApp — the shared Compose Multiplatform user interface.
plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKmpLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
}

kotlin {
    androidLibrary {
        namespace = "studio.knit.ui"
        compileSdk = libs.versions.androidCompileSdk.get().toInt()
        minSdk = libs.versions.androidMinSdk.get().toInt()
        // Needed so the bundled fonts (Compose resources) are packaged into the APK.
        androidResources { enable = true }
    }
    jvm()
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "ComposeApp"
            isStatic = true
        }
        // The SQLite driver needs the system SQLite library. The Xcode app links it itself
        // (-lsqlite3); the test executables built by Gradle need it here.
        target.binaries.all { linkerOpts("-lsqlite3") }
    }
    // The web version: the same app in the browser, added to the iPhone's Home Screen.
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs {
        outputModuleName.set("composeApp")
        browser {
            commonWebpackConfig { outputFileName = "composeApp.js" }
        }
        binaries.executable()
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":shared"))
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            // Bundled fonts (Fraunces for headings, SIL Open Font License: licenses/Fraunces-OFL.txt).
            implementation(compose.components.resources)
            implementation(libs.navigation.compose)
            implementation(libs.lifecycle.viewmodel.compose)
            implementation(libs.lifecycle.runtime.compose)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.datetime)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
        androidMain.dependencies {
            implementation(libs.androidx.activity.compose)
            // Reads the text of pattern PDFs. Bouncy Castle is only needed for certificate-encrypted
            // PDFs, which knitting patterns are not; leaving it out keeps the APK ~8 MB smaller.
            val pdfbox = libs.pdfbox.android.get()
            implementation("${pdfbox.module}:${pdfbox.versionConstraint.requiredVersion}") {
                exclude(group = "org.bouncycastle")
            }
        }
        jvmMain.dependencies {
            implementation(compose.desktop.currentOs)
            implementation(libs.pdfbox)
            implementation(libs.kotlinx.coroutines.swing)
        }
        wasmJsMain.dependencies {
            // Not bundled by webpack: copied next to the page by copyWebLibraries below.
            // SQLite for the browser (MIT) and Mozilla's PDF reader (Apache 2.0).
            implementation(npm("sql.js", "1.17.0"))
            implementation(npm("pdfjs-dist", "5.4.296"))
        }
        jvmTest.dependencies {
            // Headless UI tests and screenshots of the shared interface.
            @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
            implementation(compose.uiTest)
            implementation(compose.desktop.currentOs)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.sqldelight.jvm)
        }
    }
}

compose.resources {
    packageOfResClass = "studio.knit.ui.res"
    generateResClass = always
}

// --- Web version -----------------------------------------------------------------------------

/** Version shown in Settings › About of the web app; CI passes -PwebVersion=1.0.<build>. */
val webVersion = (findProperty("webVersion") as String?) ?: "development build"

/** sql.js and pdf.js are loaded by knit-web.js from files next to the page, so they work offline. */
val copyWebLibraries by tasks.registering(Copy::class) {
    dependsOn(rootProject.tasks.named("kotlinWasmNpmInstall"))
    val modules = rootProject.layout.buildDirectory.dir("wasm/node_modules")
    from(modules.map { it.file("sql.js/dist/sql-wasm.js") })
    from(modules.map { it.file("sql.js/dist/sql-wasm.wasm") })
    from(modules.map { it.file("pdfjs-dist/build/pdf.min.mjs") })
    from(modules.map { it.file("pdfjs-dist/build/pdf.worker.min.mjs") })
    // Their licences are published with the site.
    from(modules.map { it.file("sql.js/LICENSE") }) { rename { "licenses/sql.js-LICENSE.txt" } }
    from(modules.map { it.file("pdfjs-dist/LICENSE") }) { rename { "licenses/pdf.js-LICENSE.txt" } }
    into(layout.buildDirectory.dir("generated/webLibraries"))
}

kotlin.sourceSets.named("wasmJsMain") { resources.srcDir(copyWebLibraries) }

tasks.named<ProcessResources>("wasmJsProcessResources") {
    // The version also names the offline cache, so each new build replaces the old files.
    val version = webVersion
    inputs.property("webVersion", version)
    filesMatching(listOf("index.html", "sw.js")) {
        filter { line -> line.replace("@KNIT_VERSION@", version) }
    }
}
