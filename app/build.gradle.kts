plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val keys = File(System.getenv("MYSIM_KEYS") ?: "/root/android-dev/keys")

abstract class PrepareLicenseAssets : DefaultTask() {
    @get:InputFile abstract val license: RegularFileProperty
    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction fun prepare() {
        license.get().asFile.copyTo(output.file("LICENSE").get().asFile, overwrite = true)
    }
}

androidComponents.onVariants { variant ->
    val prepare = tasks.register<PrepareLicenseAssets>("prepare${variant.name.replaceFirstChar { it.uppercase() }}LicenseAssets") {
        license.set(rootProject.layout.projectDirectory.file("LICENSE"))
    }
    variant.sources.assets?.addGeneratedSourceDirectory(prepare, PrepareLicenseAssets::output)
}

android {
    namespace = "top.isld.mysim"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    buildToolsVersion = "37.0.0"
    defaultConfig {
        applicationId = "top.isld.mysim"
        minSdk = 26
        targetSdk = 36
        versionCode = 20600
        versionName = "2.6.0"
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_21; targetCompatibility = JavaVersion.VERSION_21 }
    signingConfigs {
        create("release") {
            val pass = File(keys, "mysim.pass")
            if (pass.exists()) {
                storeFile = File(keys, "mysim.p12"); storeType = "PKCS12"
                storePassword = pass.readText().trim(); keyAlias = "mysim"; keyPassword = storePassword
            }
        }
    }
    buildTypes {
        debug { applicationIdSuffix = ".qa"; manifestPlaceholders["label"] = "mySIM QA" }
        release { isMinifyEnabled = true; isShrinkResources = true; manifestPlaceholders["label"] = "mySIM"
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // 没有签名密钥时打出未签名的包
            signingConfig = signingConfigs.getByName("release").takeIf { it.storeFile != null } }
        // 独立的优化预览版，避免覆盖已有 QA。
        create("preview") { initWith(getByName("release")); applicationIdSuffix = ".preview"; manifestPlaceholders["label"] = "mySIM 预览"
            versionNameSuffix = "-preview.2"; signingConfig = signingConfigs.getByName("debug"); matchingFallbacks += "release" }
        // 与正式版同样优化，但沿用测试版的包名和签名，用来试流畅度。
        create("qa") { initWith(getByName("release")); applicationIdSuffix = ".qa"; manifestPlaceholders["label"] = "mySIM QA"
            signingConfig = signingConfigs.getByName("debug"); matchingFallbacks += "release" }
    }
    packaging { resources.excludes += listOf("META-INF/*.version", "DebugProbesKt.bin") }
}

dependencies {
    val miuix = "0.9.5-rc06"
    for (m in listOf("ui", "preference", "icons-symbol", "nav", "blur", "glass", "squircle")) implementation("top.yukonga.miuix.kmp:miuix-$m:$miuix")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.foundation:foundation:1.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    implementation("androidx.camera:camera-camera2:1.7.0")
    implementation("androidx.camera:camera-lifecycle:1.7.0")
    implementation("androidx.camera:camera-view:1.7.0")
    implementation("com.google.zxing:core:3.5.3")
    testImplementation(kotlin("test-junit"))
}
