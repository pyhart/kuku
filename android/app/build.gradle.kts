import java.net.URL

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.ryanjr.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.ryanjr.app"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "1.0." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
        // Embedded Node.js runtime (nodejs-mobile) ships only the phone's ABI.
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild { cmake { arguments += "-DANDROID_STL=c++_shared" } }
    }
    // The permanent release key. Its path and passwords come from the environment (GitHub secrets in CI, the ryanjr-signing folder on a PC).
    val keystorePath = System.getenv("RYANJR_KEYSTORE")
    if (keystorePath != null && file(keystorePath).exists()) {
        signingConfigs {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("RYANJR_STORE_PASSWORD")
                keyAlias = System.getenv("RYANJR_KEY_ALIAS") ?: "ryanjr"
                keyPassword = System.getenv("RYANJR_KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }
    lint { checkReleaseBuilds = false }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }
    // libnode.so must be extracted on disk so the runtime can dlopen its pieces.
    packaging { jniLibs { useLegacyPackaging = true } }
}

// ---- Embedded Node.js runtime + server bundle -------------------------------
// The phone runs the real LIWOO server in-process. These tasks pull the
// prebuilt nodejs-mobile runtime and stage the server (code + prod deps) into
// assets/nodejs-project, which NodeService copies out and runs on first launch.
val nodeMobileVersion = "18.20.4"
val nodeMobileAbi = "arm64-v8a"

val fetchNodeMobile by tasks.registering {
    val lib = file("src/main/jniLibs/$nodeMobileAbi/libnode.so")
    val headers = file("src/main/cpp/nodejs-headers")
    outputs.dir(headers)
    outputs.file(lib)
    onlyIf { !lib.exists() || !headers.exists() }
    doLast {
        val zip = layout.buildDirectory.file("nodejs-mobile-$nodeMobileVersion.zip").get().asFile
        zip.parentFile.mkdirs()
        if (!zip.exists()) {
            val url = "https://github.com/nodejs-mobile/nodejs-mobile/releases/download/v$nodeMobileVersion/nodejs-mobile-v$nodeMobileVersion-android.zip"
            logger.lifecycle("Downloading nodejs-mobile $nodeMobileVersion ...")
            zip.outputStream().use { out -> URL(url).openStream().use { inp -> inp.copyTo(out) } }
        }
        lib.parentFile.mkdirs()
        copy {
            from(zipTree(zip)) { include("bin/$nodeMobileAbi/libnode.so"); eachFile { path = name } }
            into(lib.parentFile)
            includeEmptyDirs = false
        }
        copy { from(zipTree(zip)) { include("include/**") }; into(headers) }
    }
}

// Assemble the server into assets/nodejs-project: all top-level .js, package.json,
// defaults, public/ and cloud/, then install production deps (mongodb, resvg).
val stageNodeProject by tasks.registering(Copy::class) {
    val repoRoot = rootProject.projectDir.parentFile   // android/.. == repo root
    val dest = file("src/main/assets/nodejs-project")
    from(repoRoot) {
        include("*.js", "package.json", "package-lock.json", "defaults.json")
        include("public/**", "cloud/**", "instaddr/**")
        exclude("**/node_modules/**")
    }
    into(dest)
    doLast {
        val npm = if (System.getProperty("os.name").lowercase().contains("win")) "npm.cmd" else "npm"
        if (!file("$dest/node_modules").exists()) {
            logger.lifecycle("Installing server production deps into the app bundle ...")
            exec { workingDir = dest; commandLine(npm, "install", "--omit=dev", "--no-audit", "--no-fund") }
        }
    }
}

tasks.named("preBuild") { dependsOn(fetchNodeMobile, stageNodeProject) }

dependencies {
    val bom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(bom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
}
