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
            if (peopleGrouping) {
                applicationIdSuffix = ".preview"
                manifestPlaceholders["appLabel"] = "@string/app_name_preview"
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
        if (peopleGrouping) assets.srcDir("src/peopleEnabled/assets")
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
    testImplementation("junit:junit:4.13.2")
    // UI tooling is IDE-only and not required inside the installed APK.
}

if (peopleGrouping) {
    val prepareFaceModel = tasks.register<PrepareFaceModel>("prepareFaceModel") {
        modelUrl.set(
            "https://media.githubusercontent.com/media/opencv/opencv_zoo/" +
                "48b10fa505aeb51fbd127fc60a5c660040e823b7/models/face_recognition_sface/" +
                "face_recognition_sface_2021dec_int8.onnx"
        )
        sha256.set("2b0e941e6f16cc048c20aee0c8e31f569118f65d702914540f7bfdc14048d78a")
        outputDirectory.set(layout.buildDirectory.dir("generated/assets/people"))
    }
    androidComponents.onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(prepareFaceModel, PrepareFaceModel::outputDirectory)
    }
}

abstract class PrepareFaceModel : DefaultTask() {
    @get:Input abstract val modelUrl: Property<String>
    @get:Input abstract val sha256: Property<String>
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun downloadModel() {
        val connection = URI.create(modelUrl.get()).toURL().openConnection().apply {
            connectTimeout = 20_000
            readTimeout = 60_000
        }
        val bytes = connection.getInputStream().use { it.readNBytes(9_896_934) }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
        check(digest == sha256.get()) { "SFace download failed its SHA-256 check" }
        val directory = outputDirectory.get().asFile
        directory.mkdirs()
        directory.resolve("sface-int8.onnx").writeBytes(bytes)
    }
}
