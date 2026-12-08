plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Release signing comes from GitHub Actions secrets (never stored in this repository).
val keystorePath: String? = System.getenv("SIGNING_KEYSTORE_PATH")

android {
    namespace = "com.sahl.tasks"
    buildFeatures { buildConfig = true }
    compileSdk = 35

    defaultConfig {
        applicationId = "com.sahl.tasks"
        minSdk = 26
        targetSdk = 35
        val run = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionCode = run
        versionName = "1.$run"
    }

    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("SIGNING_STORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (keystorePath != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { it.maxHeapSize = "2g" }
    }
    lint {
        // Pure-platform app: no AndroidX, so the "use AndroidX / Material" style suggestions do not apply.
        disable += setOf("GradleDependency", "OldTargetApi", "NewerVersionAvailable", "AndroidGradlePluginVersion")
        abortOnError = true
    }
}

// Zero runtime libraries: everything (UI, SQLite, SAF, JSON) uses the Android platform.
dependencies {
    testImplementation("junit:junit:4.13.2")
    // Real org.json for pure-JVM tests (android.jar only ships stubs).
    testImplementation("org.json:json:20240303")
    testImplementation("org.robolectric:robolectric:4.14.1")
}

// Pinned SahlTV packaged fonts are staged at build time; installed apps stay offline.
val thmanyahAssets = layout.buildDirectory.dir("generated/thmanyah/assets")
val prepareThmanyah = tasks.register<Exec>("prepareThmanyah") {
    workingDir(rootProject.projectDir)
    commandLine(if (System.getProperty("os.name").lowercase().contains("windows")) "python" else "python3",
        "tools/prepare_thmanyah.py", "--output", thmanyahAssets.get().asFile.absolutePath)
    inputs.file(rootProject.file("tools/prepare_thmanyah.py"))
    outputs.files(listOf("r", "m", "b").map { thmanyahAssets.get().file("thmanyah/$it.bin") })
}
android.sourceSets.getByName("main").assets.srcDir(thmanyahAssets)
tasks.matching { it.name == "preBuild" || it.name.matches(Regex("merge.*Assets")) }.configureEach {
    dependsOn(prepareThmanyah)
}
