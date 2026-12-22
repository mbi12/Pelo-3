import java.net.URI
import java.security.MessageDigest
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.adetkov.droid"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.adetkov.droid"
        minSdk = 34
        targetSdk = 37
        versionCode = 5
        versionName = "0.11"
        externalNativeBuild { ndkBuild { abiFilters += listOf("arm64-v8a", "x86_64") } }  // the CPUs the APKs are split by
    }

    // Huawei P40 port: the P40 (Kirin 990, EMUI 11 / Android 11, API 30) is four API levels below the Android 14
    // floor above, so it gets its own flavor instead of dragging the modern build down. The P40 flavor targets
    // Android 10+ (minSdk 29 / targetSdk 30) and stays arm64-v8a-only at install time (see P40-README.md); the code guards
    // every API 31+ call site by SDK level, and the manifest overlay in src/p40 uses the dataSync foreground-service
    // type that Android 11 understands instead of the Android 14+ specialUse type. The `.p40` applicationId suffix
    // keeps a P40 install from clobbering a modern one on the same phone. `modern` is byte-for-byte the upstream
    // configuration. Install the P40 flavor's arm64-v8a APK: `app-p40-arm64-v8a-*.apk`.
    flavorDimensions += "device"
    productFlavors {
        create("modern") {
            dimension = "device"
            buildConfigField("boolean", "P40_BUILD", "false")
        }
        create("p40") {
            dimension = "device"
            applicationIdSuffix = ".p40"
            // minSdk 29 (Android 10): the floor for the dataSync foreground-service
            // type the P40 overlay declares, and the last SDK with no
            // exported-component requirement. targetSdk stays 30 (Android 11):
            // lower than 31 keeps background-service starts permissive on EMUI,
            // where helper restarts depend on it. The code guards every API 31+
            // call site, so the floor costs nothing.
            minSdk = 29
            targetSdk = 30
            versionCode = 6
            versionName = "0.11-p40"
            buildConfigField("boolean", "P40_BUILD", "true")
        }
    }

    // Release signing from keystore.properties (storeFile, storePassword, keyAlias, keyPassword), kept out of git.
    val keystore = rootProject.file("keystore.properties").takeIf { it.exists() }?.let { f -> Properties().apply { f.inputStream().use(::load) } }
    signingConfigs {
        if (keystore != null) create("release") {
            storeFile = rootProject.file(keystore.getProperty("storeFile"))
            storePassword = keystore.getProperty("storePassword")
            keyAlias = keystore.getProperty("keyAlias")
            keyPassword = keystore.getProperty("keyPassword")
        }
        // Debug builds: sign with JAR (v1) in addition to APK Signature Scheme v2.
        // AGP's default debug signing is v2-only, which some EMUI 12 PackageInstaller
        // builds reject with "parsing the package"; v1+v2 is the most widely
        // accepted combination. v3/v4 are off: the debug certificate's 30-year
        // validity makes AGP emit a zero-filled v3 placeholder block, and EMUI 12
        // has no need for either. Release builds keep their own signing config.
        getByName("debug") {
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = false
            enableV4Signing = false
        }
    }
    // Settings → Apps → Droid → Language lists the languages res/values-* has (English is res/values: resources.properties)
    androidResources { generateLocaleConfig = true }
    buildTypes {
        // Debug builds also have Android's pseudolocales (Developer options → Languages: English (XA), AR (XB)): text
        // still typed into the code shows unaccented, and longer, mirrored text shows what would overflow
        debug { isPseudoLocalesEnabled = true }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // libturn.so (src/main/cpp): Smart Turn on sherpa-onnx's own onnxruntime
    ndkVersion = "30.0.16248370"  // r30, as on GitHub's runners
    externalNativeBuild { ndkBuild { path = file("src/main/cpp/Android.mk") } }
    packaging {
        jniLibs.excludes += listOf("**/libsherpa-onnx-c-api.so", "**/libsherpa-onnx-cxx-api.so")  // the JNI library doesn't use them
    }
    buildFeatures {
        compose = true
        buildConfig = true  // BuildConfig.P40_BUILD, read by the foreground-service type helper
    }
    testOptions {
        unitTests.isReturnDefaultValues = true  // android.util.Log in Runner
    }
    // One APK per CPU: phones, and x86_64 emulators and Chromebooks (a universal APK would carry both native libraries).
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "x86_64")
            isUniversalApk = false
        }
    }
}

// sherpa-onnx isn't on Maven: fetch its release AAR once, checked against this SHA-256.
abstract class Download : DefaultTask() {
    @get:Input abstract val url: Property<String>
    @get:Input abstract val sha256: Property<String>
    @get:OutputFile abstract val output: RegularFileProperty

    @TaskAction
    fun run() {
        val out = output.get().asFile
        val bytes = URI(url.get()).toURL().readBytes()
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        check(sha == sha256.get()) { "${url.get()}: SHA-256 is $sha, expected ${sha256.get()}" }
        out.writeBytes(bytes)
    }
}

val sherpaOnnx = tasks.register<Download>("downloadSherpaOnnx") {
    val version = "2.0.2"
    url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$version/sherpa-onnx-$version.aar"
    sha256 = "6420cfb86c2ef8462dadd77b2202b7430487bdfb2bc715e9ce2864871209a80e"
    output = layout.projectDirectory.file("libs/sherpa-onnx-$version.aar")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.material3)
    implementation(files(sherpaOnnx))  // on-device speech; Setup downloads the models
    implementation(libs.commons.compress)  // unpacks the voice models (tar.bz2)
    implementation(libs.androidx.webkit)  // pages the agent makes: a message channel only Droid's pages can use

    testImplementation(libs.junit)
    testImplementation(libs.json)
}
