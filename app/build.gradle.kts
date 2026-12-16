import java.text.SimpleDateFormat
import java.util.Date

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.luma.local"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.luma.local"
        minSdk = 26
        targetSdk = 36
        versionCode = 30
        versionName = "0.11.3"

        // 构建标识：验收报告与「关于」页用于确认安装包批次。
        buildConfigField(
            "String",
            "BUILD_TIME",
            "\"" + SimpleDateFormat("yyyy-MM-dd HH:mm").format(Date()) + "\"",
        )

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }

        // libluma_llama.so（llama.cpp + JNI）以预编译形式放在 src/main/jniLibs，
        // 覆盖手机（arm64）与模拟器（x86_64）两种 ABI。
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    // 版本维度：standard = 原版（恋爱陪伴），competition = 挑战杯竞赛版（通用智能体平台）。
    // 两个版本包名不同，可在同一台设备上并存且数据空间互相隔离；main 源码两版共用，
    // 竞赛版通过 src/competition/ 覆盖资源，并通过 BuildConfig.COMPETITION_EDITION 控制入口显隐。
    flavorDimensions += "edition"
    productFlavors {
        create("standard") {
            dimension = "edition"
            buildConfigField("boolean", "COMPETITION_EDITION", "false")
        }
        create("competition") {
            dimension = "edition"
            applicationIdSuffix = ".competition"
            versionNameSuffix = "-challenge-cup"
            buildConfigField("boolean", "COMPETITION_EDITION", "true")
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    buildTypes.create("optimized") {
        initWith(buildTypes.getByName("release"))
        isDebuggable = false
        signingConfig = signingConfigs.getByName("debug")
        matchingFallbacks += listOf("release")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources.noCompress += "onnx"

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

ksp {
    arg("room.generateKotlin", "true")
    // 导出 Room schema：MigrationTestHelper 与 JVM 迁移测试都依赖历史版本 DDL，
    // 仅靠手写 SQL 无法证明 v17→v18 的索引迁移与真实数据库一致。
    arg("room.schemaLocation", "$projectDir/schemas")
}

// MigrationTestHelper 从 assets 读 schemas/*.json 建历史库；不做这一步设备侧迁移测试会找不到 schema。
android {
    sourceSets {
        getByName("androidTest").assets.srcDir("$projectDir/schemas")
    }
}

// 项目路径包含非 ASCII 字符时，测试进程需要显式使用 UTF-8 才能正确解析类路径。
tasks.withType<Test>().configureEach {
    jvmArgs("-Dfile.encoding=UTF-8", "-Dsun.jnu.encoding=UTF-8")
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.06.01")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("dev.chrisbanes.haze:haze:1.6.10")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.datastore:datastore-preferences:1.1.7")

    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    ksp("androidx.room:room-compiler:2.7.2")

    implementation("com.google.ai.edge.litertlm:litertlm-android:0.18.1")
    implementation(files("libs/sherpa-onnx-2.0.1.aar"))
    implementation("com.alphacephei:vosk-android:0.3.75@aar")
    implementation("net.java.dev.jna:jna:5.18.1@aar")
    implementation("com.google.zxing:core:3.5.3")

    testImplementation("junit:junit:4.13.2")
    // JVM 侧独立 SQLite 基准/迁移测试：不依赖模拟器即可复现查询计划与迁移结果。
    testImplementation("org.xerial:sqlite-jdbc:3.41.2.2")
    // JVM 单测里 android.jar 的 org.json 只是空壳；迁移测试需要一个真正实现来读 schemas/*.json。
    testImplementation("org.json:json:20240303")

    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    // 设备侧迁移验收：MigrationTestHelper 会用导出的 schemas 建历史库并校验 identityHash。
    androidTestImplementation("androidx.room:room-testing:2.7.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
