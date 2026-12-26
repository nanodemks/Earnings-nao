plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

val build = System.getenv("GITHUB_RUN_NUMBER")?.toInt() ?: 1
val dropboxAppKey = (System.getenv("DROPBOX_APP_KEY") ?: "")
    .replace("\\", "\\\\")
    .replace("\"", "\\\"")

android {
    namespace = "az.pdr.earning"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "az.pdr.earning"
        minSdk = 36
        targetSdk = 36
        versionCode = build
        versionName = "0.$build"
        ndk { abiFilters += "arm64-v8a" }
        buildConfigField("String", "DROPBOX_APP_KEY", "\"$dropboxAppKey\"")
    }
    signingConfigs {
        create("debugConfig") {
            storeFile = file("${rootDir}/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debugConfig")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.room3:room3-runtime:3.0.3")
    implementation("androidx.sqlite:sqlite-framework:2.7.1")
    ksp("androidx.room3:room3-compiler:3.0.3")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

val roomSchemaDir = layout.projectDirectory.dir("schemas").asFile
tasks.matching { it.name.startsWith("ksp") && it.name.endsWith("Kotlin") }.configureEach {
    doFirst {
        if (roomSchemaDir.exists()) {
            roomSchemaDir.walkTopDown()
                .filter { it.isFile && it.extension == "json" && it.length() == 0L }
                .forEach { it.delete() }
        }
    }
}
tasks.matching { it.name == "kspReleaseKotlin" }.configureEach {
    mustRunAfter("kspDebugKotlin")
}
