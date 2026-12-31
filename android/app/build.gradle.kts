import java.net.URI

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "io.github.mcmahobt.golfswing"
    // GitHub test builds pass the PC's debug key file here, so their APKs carry
    // the same signature as the PC's and install over the app on the phone.
    System.getenv("DEBUG_KEYSTORE")?.let { path ->
        signingConfigs.getByName("debug") { storeFile = file(path) }
    }
    // Compose 1.13 needs Android 37.1 or later to compile against.
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "io.github.mcmahobt.golfswing"
        minSdk = 29
        targetSdk = 36
        // Number of commits, so every build from a newer commit (here or on GitHub)
        // installs as an update. 1 if git is not available.
        val commits = runCatching {
            providers.exec { commandLine("git", "rev-list", "--count", "HEAD") }
                .standardOutput.asText.get().trim().toInt()
        }.getOrDefault(1)
        versionCode = commits
        versionName = "0.1.$commits"
        // Galaxy S22 Ultra and every recent phone are arm64. Keeps the app small.
        ndk { abiFilters += "arm64-v8a" }
    }

    buildFeatures {
        compose = true
    }

    // MediaPipe memory-maps its model files, so they must stay uncompressed.
    androidResources {
        noCompress += "task"
    }

    // PC checks of the pure-Kotlin parts (3D cleanup, club tracking) on pulled swing.json files.
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.mediapipe.tasks.vision)
    implementation(libs.onnxruntime.android)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}

// Pose models are downloaded at build time (Apache 2.0, from Google) and kept
// out of Git so the repo stays small.
val poseModels = mapOf(
    "pose_landmarker_full.task" to
        "https://storage.googleapis.com/mediapipe-models/pose_landmarker/pose_landmarker_full/float16/latest/pose_landmarker_full.task",
    "pose_landmarker_heavy.task" to
        "https://storage.googleapis.com/mediapipe-models/pose_landmarker/pose_landmarker_heavy/float16/latest/pose_landmarker_heavy.task",
)
val assetsDir = layout.projectDirectory.dir("src/main/assets")

val downloadPoseModels by tasks.registering {
    outputs.files(poseModels.keys.map { assetsDir.file(it) })
    doLast {
        poseModels.forEach { (name, url) ->
            val file = assetsDir.file(name).asFile
            if (!file.exists()) {
                file.parentFile.mkdirs()
                val tmp = File(file.path + ".part")
                URI(url).toURL().openStream().use { input ->
                    tmp.outputStream().use { input.copyTo(it) }
                }
                tmp.renameTo(file)
            }
        }
    }
}

tasks.named("preBuild") { dependsOn(downloadPoseModels) }
