import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

kotlin {
    jvm()
    jvmToolchain(21)
    sourceSets {
        jvmMain {
            resources.srcDir("src/main/resources")
            dependencies {
                implementation(project(":shared"))
                implementation(compose.desktop.currentOs)
            }
        }
    }
}

compose.desktop {
    application {
        mainClass = "com.mkinnqijn.chickenday.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "ChickenDay"
            packageVersion = "1.0.0"
            vendor = "mkinnqijn"
            description = "鸡的一日"
            modules("java.sql", "java.net.http", "java.naming", "jdk.crypto.ec", "jdk.unsupported", "java.prefs", "java.management", "jdk.localedata")
            windows {
                menuGroup = "鸡的一日"
                menu = true
                perUserInstall = true
                upgradeUuid = "e845ae34-f86c-42ef-85a7-90fe79869aa1"
                iconFile.set(project.file("src/main/resources/chicken.ico"))
            }
        }
    }
}
