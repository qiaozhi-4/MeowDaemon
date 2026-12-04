import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.xg.meowdaemon"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.xg.meowdaemon"
        minSdk = 26
        targetSdk = 34
        versionCode = 3
        versionName = "0.2.1"
    }

    signingConfigs {
        // 优先从环境变量读取正式发布签名配置（用于 CI/CD），其次读取本地未入库的 keystore.properties
        val envStoreFile = System.getenv("RELEASE_STORE_FILE")?.takeIf { it.isNotBlank() && file(it).exists() }
        val propsFile = rootProject.file("keystore.properties")
        val props = if (envStoreFile == null && propsFile.exists()) {
            Properties().apply { propsFile.inputStream().use { load(it) } }
        } else {
            null
        }
        val storePath = envStoreFile ?: props?.getProperty("storeFile")?.trim()

        if (!storePath.isNullOrEmpty() && file(storePath).exists()) {
            create("release") {
                storeFile = file(storePath)
                storePassword = System.getenv("RELEASE_STORE_PASSWORD") ?: props?.getProperty("storePassword")
                keyAlias = System.getenv("RELEASE_KEY_ALIAS") ?: props?.getProperty("keyAlias")
                keyPassword = System.getenv("RELEASE_KEY_PASSWORD") ?: props?.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // 若配置了正式签名则使用正式签名；CI 未配置密钥时可通过 -PfallbackDebugSigning=true 回退为调试签名以便安装测试
            val releaseSigning = signingConfigs.findByName("release")
            if (releaseSigning != null) {
                signingConfig = releaseSigning
            } else if (project.findProperty("fallbackDebugSigning")?.toString()?.toBoolean() == true) {
                signingConfig = signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.icons)
    compileOnly(libs.xposed.api)
}
