import java.util.Properties
import java.io.FileInputStream
val ksProps = Properties()
val ksFile = rootProject.file("keystore.properties")
if (ksFile.exists()) { ksProps.load(FileInputStream(ksFile)) }

plugins {
    id("com.android.application")
}

android {
    namespace = "com.subx.studio"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.subx.studio"
        minSdk = 24
        targetSdk = 34
        versionCode = 256
        versionName = "2.5.6"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    signingConfigs {
        create("release") {
            if (ksFile.exists()) {
                storeFile = file(ksProps.getProperty("storeFile"))
                storePassword = ksProps.getProperty("storePassword")
                keyAlias = ksProps.getProperty("keyAlias")
                keyPassword = ksProps.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        release {
            if (ksFile.exists()) signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(files("libs/sherpa-onnx-1.12.23.aar"))
    implementation("org.jetbrains.kotlin:kotlin-stdlib:1.9.24")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.fragment:fragment:1.8.2")
    implementation("androidx.core:core:1.13.1")
    testImplementation("junit:junit:4.13.2")
}
