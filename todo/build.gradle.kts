plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.koin.compiler)
}

android {
    namespace = "com.nevoit.cresto"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        minSdk = libs.versions.android.minSdk.get().toInt()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        freeCompilerArgs.add("-XXLanguage:+PropertyParamAnnotationDefaultTargetMode")
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    api(project(":agenda-recognition"))
    implementation(project(":glasense-ui"))
    implementation(crestoLibs.androidx.glance.appwidget)
    implementation(crestoLibs.androidx.appcompat)
    implementation(crestoLibs.androidx.core.ktx)
    implementation(crestoLibs.androidx.lifecycle.runtime.ktx)
    implementation(crestoLibs.androidx.activity.compose)
    implementation(platform(crestoLibs.androidx.compose.bom))
    implementation(crestoLibs.androidx.compose.ui)
    implementation(crestoLibs.androidx.compose.ui.graphics)
    implementation(crestoLibs.androidx.compose.ui.tooling.preview)
    implementation(crestoLibs.androidx.compose.animation)
    implementation(crestoLibs.androidx.compose.foundation)
    implementation(crestoLibs.androidx.compose.runtime)
    implementation(crestoLibs.androidx.compose.animation.graphics)
    implementation(crestoLibs.androidx.compose.foundation.layout)
    testImplementation(crestoLibs.junit)
    androidTestImplementation(platform(crestoLibs.androidx.compose.bom))
    androidTestImplementation(crestoLibs.androidx.junit)
    androidTestImplementation(crestoLibs.androidx.espresso.core)
    androidTestImplementation(crestoLibs.androidx.compose.ui.test.junit4)
    debugImplementation(crestoLibs.androidx.compose.ui.tooling)
    debugImplementation(crestoLibs.androidx.compose.ui.test.manifest)
    implementation(crestoLibs.androidx.lifecycle.viewmodel.compose)
    implementation(crestoLibs.androidx.lifecycle.runtime.compose)
    implementation(crestoLibs.androidx.room.runtime)
    ksp(crestoLibs.androidx.room.compiler)
    implementation(crestoLibs.androidx.room.ktx)
    implementation(crestoLibs.androidx.work.runtime)
    implementation(crestoLibs.kotlinx.coroutines.core)
    implementation(crestoLibs.kotlinx.coroutines.android)
    implementation(crestoLibs.kotlinx.collections.immutable)
    implementation(crestoLibs.androidx.navigation.compose)
    implementation(crestoLibs.kotlinx.serialization.json)
    implementation(crestoLibs.mmkv)
    implementation(crestoLibs.shapes)
    implementation(crestoLibs.backdrop)
    implementation(crestoLibs.confetti.kit)
    implementation(crestoLibs.material.color.utilities)
    implementation(crestoLibs.aboutlibraries.core)
    implementation(crestoLibs.aboutlibraries.compose.core)
    implementation(crestoLibs.coil.compose)
    implementation(crestoLibs.coil.network.okhttp)

    implementation(platform(crestoLibs.koin.bom))
    implementation(crestoLibs.koin.androidx.compose)
    implementation(libs.koin.annotations)

    implementation(crestoLibs.reorderable)
}
