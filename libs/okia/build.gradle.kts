plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("org.jetbrains.kotlin.plugin.serialization") version "2.4.21"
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
    iosArm64()
    iosSimulatorArm64()
    macosArm64()

    applyDefaultHierarchyTemplate()

    sourceSets {
        commonMain.dependencies {
            // WHY: public signatures expose Flow and Json types on the consumer compile classpath.
            api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
            api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
        }

        val jvmAndAndroidMain by creating {
            dependsOn(commonMain.get())
            dependencies {
                // WHY: OkHttpEngine exposes OkHttpClient in its public constructor on JVM and Android.
                api("com.squareup.okhttp3:okhttp:4.12.0")
            }
        }
        androidMain.get().dependsOn(jvmAndAndroidMain)
        jvmMain.get().dependsOn(jvmAndAndroidMain)

        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
        }

        jvmTest.dependencies {
            implementation("junit:junit:4.13.2")
            // WHY: MockWebServer is JVM-only and used by OkHttpEngineTest and MCP HTTP client tests.
            implementation("com.squareup.okhttp3:mockwebserver:4.12.0")
        }
    }
}
