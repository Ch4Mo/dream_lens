import java.net.URI
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.dreamlens.finder"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.dreamlens.finder"
        minSdk = 30
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += "arm64-v8a" }
    }

    androidResources { noCompress += "tflite" }

    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/model"))

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

// Modèle de profondeur MiDaS v2.1 small (licence MIT) : téléchargé à la compilation, pas versionné.
val downloadModel by tasks.registering {
    val url = "https://github.com/isl-org/MiDaS/releases/download/v2_1/model_opt.tflite"
    val sha256 = "93d871071edff1218973ce25ee27ce95ccd20450c70a55e1b89efa3f5a772cdd"
    val target = layout.buildDirectory.file("generated/model/midas.tflite")
    outputs.file(target)
    inputs.property("sha256", sha256)
    doLast {
        val file = target.get().asFile
        file.parentFile.mkdirs()
        URI(url).toURL().openStream().use { input -> file.outputStream().use { input.copyTo(it) } }
        val actual = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
            .joinToString("") { "%02x".format(it) }
        check(actual == sha256) { "Empreinte du modèle inattendue : $actual" }
    }
}
tasks.named("preBuild") { dependsOn(downloadModel) }

dependencies {
    val camerax = "1.4.2"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("com.google.ai.edge.litert:litert:1.4.0")

    testImplementation("junit:junit:4.13.2")
}
