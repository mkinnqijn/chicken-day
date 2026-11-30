plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

val devCompileSdkOverride = providers.gradleProperty("devCompileSdk").orNull?.toIntOrNull()

android {
    namespace = "com.nevoit.glasense"
    compileSdk {
        // 官方配置是 37；API 37 的 SDK platform 尚未公开发布时可以 -PdevCompileSdk=36 构建（仅本地/CI 变通）
        version = release(devCompileSdkOverride ?: 37)
    }

    defaultConfig {
        minSdk = 30

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        compose = true
    }

}

configurations.configureEach {
    exclude(group = "androidx.compose.material3")
}

dependencies {
    implementation(crestoLibs.androidx.activity.compose)
    implementation(platform(crestoLibs.androidx.compose.bom))
    implementation(crestoLibs.androidx.core.ktx)
    implementation(crestoLibs.androidx.compose.runtime)
    implementation(crestoLibs.androidx.compose.ui)
    implementation(crestoLibs.androidx.compose.foundation)
    testImplementation(crestoLibs.junit)
    androidTestImplementation(crestoLibs.androidx.junit)
    androidTestImplementation(crestoLibs.androidx.espresso.core)
    debugImplementation(crestoLibs.androidx.compose.ui.tooling)
    debugImplementation(crestoLibs.androidx.compose.ui.test.manifest)

    implementation(crestoLibs.shapes)
    implementation(crestoLibs.backdrop)
}
