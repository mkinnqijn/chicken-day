import com.android.build.api.variant.FilterConfiguration

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.koin.compiler)
}

kotlin {
    jvmToolchain(21)
}

val persistentAndroidUserHome = System.getenv("ANDROID_USER_HOME")
    ?: System.getenv("USERPROFILE")?.let { "$it/.android" }
    ?: System.getenv("HOME")?.let { "$it/.android" }
    ?: "${System.getProperty("user.home")}/.android"

fun cloudBuildValue(name: String): String = (providers.gradleProperty(name).orNull
    ?: providers.environmentVariable(name).orNull.orEmpty()).let { value ->
    require(value.none { it.isWhitespace() || it == '"' || it == '\\' }) { "Invalid $name" }
    "\"$value\""
}

val cloudPublicKey = cloudBuildValue("CHICKEN_SUPABASE_PUBLISHABLE_KEY")
require(cloudPublicKey == "\"\"" || cloudPublicKey.startsWith("\"sb_publishable_")) {
    "Use a Supabase publishable key"
}

val releaseStoreFile = providers.gradleProperty("CHICKEN_RELEASE_STORE_FILE")
    .orElse(providers.environmentVariable("CHICKEN_RELEASE_STORE_FILE")).orNull.orEmpty()
val releaseStorePassword = providers.gradleProperty("CHICKEN_RELEASE_STORE_PASSWORD")
    .orElse(providers.environmentVariable("CHICKEN_RELEASE_STORE_PASSWORD")).orNull.orEmpty()
val releaseKeyAlias = providers.gradleProperty("CHICKEN_RELEASE_KEY_ALIAS")
    .orElse(providers.environmentVariable("CHICKEN_RELEASE_KEY_ALIAS")).orNull.orEmpty()
val releaseKeyPassword = providers.gradleProperty("CHICKEN_RELEASE_KEY_PASSWORD")
    .orElse(providers.environmentVariable("CHICKEN_RELEASE_KEY_PASSWORD")).orNull.orEmpty()

android {
    namespace = "com.xingheyuzhuan.shiguangschedule"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.mkinnqijn.chickenday"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 1
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "CHICKEN_SUPABASE_URL", cloudBuildValue("CHICKEN_SUPABASE_URL"))
        buildConfigField("String", "CHICKEN_SUPABASE_PUBLISHABLE_KEY", cloudPublicKey)
    }

    signingConfigs {
        create("persistentDevDebug") {
            storeFile = file("$persistentAndroidUserHome/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (releaseStoreFile.isNotBlank()) {
            create("release") {
                storeFile = file(releaseStoreFile)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
            signingConfig = signingConfigs.getByName("persistentDevDebug")
        }

        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (releaseStoreFile.isNotBlank()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }

        // The downloadable build keeps the existing test app's package and signing identity.
        create("optimized") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
            signingConfig = signingConfigs.getByName("persistentDevDebug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    splits {
        abi {
            isEnable = true
            exclude("mips", "mips64", "armeabi", "riscv64", "x86")
            isUniversalApk = false
            include("armeabi-v7a", "arm64-v8a", "x86_64")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // Test migrations against the exact historical Room schema, without shipping fixtures in the APK.
    sourceSets.getByName("test").resources.srcDir(rootProject.file("todo/schemas"))

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    androidResources {
        generateLocaleConfig = true
        localeFilters += listOf("zh", "zh-rCN", "zh-rTW", "en")
    }
}

dependencies {
    androidTestImplementation(crestoLibs.androidx.junit)
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.17")
    testImplementation(crestoLibs.mmkv)
    testImplementation(libs.androidx.room3.runtime)
    testImplementation(libs.androidx.sqlite.framework)
    testImplementation(libs.androidx.datastore.preferences)
    implementation(project(":shared"))
    implementation(project(":todo"))
    implementation(project(":glasense-ui"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(crestoLibs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.room3.runtime)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.okio)
    implementation(crestoLibs.androidx.room.runtime)
    implementation(crestoLibs.androidx.room.ktx)
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.animation)
    implementation(libs.androidx.datastore.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.datetime)
    implementation(platform(libs.koin.bom))
    implementation(libs.koin.core)
    implementation(libs.koin.android)
    implementation(libs.koin.androidx.workmanager)
    implementation(libs.koin.compose)
    implementation(libs.koin.compose.viewmodel)
    implementation(libs.koin.annotations)
    debugImplementation(libs.compose.ui.tooling)
}

androidComponents {
    onVariants { variant ->
        val buildType = variant.buildType ?: ""
        val versionName = android.defaultConfig.versionName ?: ""

        variant.outputs.forEach { output ->
            val abiFilter = output.filters.find {
                it.filterType == FilterConfiguration.FilterType.ABI
            }?.identifier ?: "universal"

            // 动态设置输出的 APK 文件名
            output.outputFileName.set("chicken-day-v${versionName}-${abiFilter}-${buildType}.apk")
        }
    }
}
