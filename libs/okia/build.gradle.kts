plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("org.jetbrains.kotlin.plugin.serialization") version "2.2.0"
}

kotlin {
    android {
        namespace = "com.niki914.okia"
        compileSdk = 37
        minSdk = 26
        compilerOptions {
            jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
        }

        optimization {
            consumerKeepRules.apply {
                publish = true
                file("consumer-rules.pro")
            }
        }
    }

    jvm {
        compilerOptions {
            jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
        }
    }

    sourceSets {
        commonMain.dependencies {
            // WHY: public signatures expose Flow and Json types on the consumer compile classpath.
            api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
            api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
            // WHY: OkHttpEngine (commonMain, constructed by Okia/RealOkia defaults) exposes OkHttpClient in its public constructor.
            api("com.squareup.okhttp3:okhttp:4.12.0")
        }

        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation("junit:junit:4.13.2")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
        }

        jvmTest.dependencies {
            // WHY: MockWebServer is JVM-only and only used by OkHttpEngineTest.
            implementation("com.squareup.okhttp3:mockwebserver:4.12.0")
        }
    }
}
