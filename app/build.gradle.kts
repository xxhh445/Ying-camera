import java.io.FileInputStream
import java.util.Properties

val keystorePropertiesFile = rootProject.file("keystore.properties")
val useKeystoreProperties = keystorePropertiesFile.canRead()
val keystoreProperties = Properties()
if (useKeystoreProperties) {
    keystoreProperties.load(FileInputStream(keystorePropertiesFile))
}

plugins {
    alias(libs.plugins.android.application)
    // v1.36.0 相册：Room 注解处理用 KSP。插件已在根 buildscript 的 classpath 上
    // （libs.ksp.gradle.plugin），这里不带版本号申请，带版本号会报
    // "already on the classpath with an unknown version"。
    id("com.google.devtools.ksp")
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(17))
    }
}

android {
    if (useKeystoreProperties) {
        signingConfigs {
            create("release") {
                storeFile = rootProject.file(keystoreProperties["storeFile"]!!)
                storePassword = keystoreProperties["storePassword"] as String
                keyAlias = keystoreProperties["keyAlias"] as String
                keyPassword = keystoreProperties["keyPassword"] as String
                enableV4Signing = true
            }

            create("play") {
                storeFile = rootProject.file(keystoreProperties["storeFile"]!!)
                storePassword = keystoreProperties["storePassword"] as String
                keyAlias = keystoreProperties["uploadKeyAlias"] as String
                keyPassword = keystoreProperties["uploadKeyPassword"] as String
            }
        }
    }

    // v1 fork: SDK 37 was installed from the canary channel (see docs/BASE.md);
    // keep upstream values so core-ktx 1.19.1's compileSdk-37 requirement is met.
    compileSdk = 37
    buildToolsVersion = "37.0.0"
    ndkVersion = "30.0.16248370"

    namespace = "app.grapheneos.camera"

    defaultConfig {
        applicationId = "com.lin.filmcam"
        minSdk = 29
        targetSdk = 37
        versionCode = 91
        versionName = "1.72.2"

        // 1.6.0：只打包 arm64-v8a 的 native 库。ML Kit 人脸检测的 bundled 模型
        // 带了 4 套 ABI 的 .so，不裁会让 APK 从 28MB 胀到 65MB；现在主流手机
        // （包括 lin 的小米 15 Pro）全是 arm64，只留这一套就够了。
        ndk {
            abiFilters += "arm64-v8a"
        }

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        getByName("release") {
            isShrinkResources = true
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (useKeystoreProperties) {
                signingConfig = signingConfigs.getByName("release")
            }
            resValue("string", "app_name", "影")
        }

        getByName("debug") {
            // v1 fork: no ".dev" suffix — the debug APK is the product itself.
            resValue("string", "app_name", "影")
            // isDebuggable = false
        }

        create("play") {
            initWith(getByName("release"))
            applicationIdSuffix = ".play"
            if (useKeystoreProperties) {
                signingConfig = signingConfigs.getByName("play")
            }
        }
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
        resValues = true
    }

    androidResources {
        localeFilters += listOf("en")
    }
}

dependencies {
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.core.ktx)

    implementation(libs.bundles.camerax)

    implementation(libs.zxing.core)

    // 人像提亮：ML Kit 人脸检测（bundled 模型，本地离线、免费）
    implementation(libs.mlkit.face.detection)

    // AI 修图：端侧 LUTwithBGrid 模型（ONNX Runtime，CPU 推理；照片不出手机）
    implementation(libs.onnxruntime.android)

    // v1.36.0 相册：Room 数据库（Photo 实体 + DAO）
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // v1.36.0 相册详情页：ViewPager2 左右滑
    implementation(libs.androidx.viewpager2)

    androidTestImplementation(libs.androidx.test.core.ktx)
    androidTestImplementation(libs.androidx.test.ext.junit.ktx)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.runner)
}
