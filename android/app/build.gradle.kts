import java.net.URI
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val peopleGrouping = providers.fileContents(
    layout.projectDirectory.file("src/main/java/com/aetherexa/photoflow/core/PhotoZestFeatureFlags.kt")
).asText.map { source ->
    val flag = Regex("""(?m)^    const val peopleGrouping = (true|false)$""").find(source)
        ?: error("Generate the Android feature flags before building")
    flag.groupValues[1].toBooleanStrict()
}.get()

val libraryGallery = providers.fileContents(
    layout.projectDirectory.file("src/main/java/com/aetherexa/photoflow/core/PhotoZestFeatureFlags.kt")
).asText.map { source ->
    val flag = Regex("""(?m)^    const val libraryGallery = (true|false)$""").find(source)
        ?: error("Generate the Android feature flags before building")
    flag.groupValues[1].toBooleanStrict()
}.get()

// Opt-in local side-by-side preview for a fresh debug signing key.
val performancePreview = providers.gradleProperty("performancePreview")
    .map(String::toBooleanStrict).orElse(false).get()

// A separate debug install is useful when the previous preview's signing key is unavailable.
val searchPreview = providers.gradleProperty("searchPreview")
    .map(String::toBooleanStrict).orElse(false).get()

android {
    namespace = "com.aetherexa.photoflow"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.aetherexa.photozest"
        minSdk = 28
        targetSdk = 36
        versionCode = 8
        versionName = "0.8.0"
        manifestPlaceholders["appLabel"] = "@string/app_name"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Per-architecture APKs avoid shipping four copies of ML Kit's native libraries.
    splits {
        abi {
            isEnable = true
            reset()
            include("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
            isUniversalApk = false
        }
    }
    buildTypes {
        debug {
            if (libraryGallery) {
                applicationIdSuffix = if (searchPreview) ".searchpreview" else ".gallerypreview"
                manifestPlaceholders["appLabel"] = if (searchPreview)
                    "@string/app_name_search_preview" else "@string/app_name_gallery_preview"
                versionNameSuffix = if (searchPreview) "-search-preview" else "-gallery-preview"
            } else if (peopleGrouping) {
                applicationIdSuffix = if (performancePreview) ".perfpreview" else ".peoplepreview"
                manifestPlaceholders["appLabel"] = if (performancePreview)
                    "@string/app_name_performance_preview" else "@string/app_name_preview"
                if (performancePreview) versionNameSuffix = "-performance-preview"
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    sourceSets.getByName("main") {
        java.srcDir(if (peopleGrouping) "src/peopleEnabled/java" else "src/peopleDisabled/java")
        java.srcDir(if (libraryGallery) "src/galleryEnabled/java" else "src/galleryDisabled/java")
        if (peopleGrouping) assets.srcDir("src/peopleEnabled/assets")
    }
    if (libraryGallery) {
        sourceSets.getByName("debug").manifest.srcFile("src/galleryEnabled/AndroidManifest.xml")
        sourceSets.getByName("release").manifest.srcFile("src/galleryEnabled/AndroidManifest.xml")
    }
    packaging {
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
        // Compress bundled native ML Kit .so files in the APK while preserving
        // offline inference. The OS extracts them at install time.
        jniLibs { useLegacyPackaging = true }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.exifinterface:exifinterface:1.4.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")
    // Preserve bundled offline ML Kit face, label and OCR functionality.
    implementation("com.google.mlkit:image-labeling:17.0.9")
    implementation("com.google.mlkit:face-detection:16.1.7")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    if (peopleGrouping) implementation("com.microsoft.onnxruntime:onnxruntime-android:1.27.0")
    if (libraryGallery) implementation("com.google.mlkit:genai-prompt:1.0.0")
    testImplementation("junit:junit:4.13.2")
    // UI tooling is IDE-only and not required inside the installed APK.
}

if (peopleGrouping) {
    val zoo = "https://media.githubusercontent.com/media/opencv/opencv_zoo/" +
        "47534e27c9851bb1128ccc0102f1145e27f23f98/models"
    val prepareFaceModels = tasks.register<PrepareFaceModels>("prepareFaceModels") {
        modelUrls.set(mapOf(
            "yunet.onnx" to "$zoo/face_detection_yunet/face_detection_yunet_2026may.onnx",
            "sface-block.onnx" to "$zoo/face_recognition_sface/face_recognition_sface_2021dec_int8bq.onnx"
        ))
        checksums.set(mapOf(
            "yunet.onnx" to "ebafce4e3c118d6554634be5c27ab333b4c047a9a8c3faf1d7cf93101c22f0f0",
            "sface-block.onnx" to "fb143eea07838aa532d1c95df5f69899974ea0140e1fba05e94204be13ed74ee"
        ))
        outputDirectory.set(layout.buildDirectory.dir("generated/assets/peopleModels"))
    }
    androidComponents.onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(prepareFaceModels, PrepareFaceModels::outputDirectory)
    }
}

abstract class PrepareFaceModels : DefaultTask() {
    @get:Input abstract val modelUrls: MapProperty<String, String>
    @get:Input abstract val checksums: MapProperty<String, String>
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun downloadModels() {
        val directory = outputDirectory.get().asFile
        directory.mkdirs()
        for ((filename, url) in modelUrls.get()) {
            val connection = URI.create(url).toURL().openConnection().apply {
                connectTimeout = 20_000
                readTimeout = 60_000
            }
            val bytes = connection.getInputStream().use { it.readNBytes(12_000_001) }
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }
            check(digest == checksums.get().getValue(filename)) {
                "$filename download failed its SHA-256 check"
            }
            directory.resolve(filename).writeBytes(bytes)
        }
    }
}
