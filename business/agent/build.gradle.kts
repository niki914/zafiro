plugins {
    id("com.android.library") version "9.1.1"
}

android {
    namespace = "com.niki914.zafiro.business.agent"
    compileSdk = 37

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // WHY: contract and SessionSnapshot types appear in public signatures on the consumer classpath.
    api(project(":business:api"))
    api(project(":libs:okia"))

    implementation(project(":agent-runtime"))
    implementation(project(":libs:logging"))
    implementation(project(":xsettings"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")

    testImplementation("junit:junit:4.13.2")
}
