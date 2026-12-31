import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("co.touchlab.skie") version "0.10.16"
}

kotlin {
    val xcframeworkName = "ZafiroCore"
    val xcf = XCFramework(xcframeworkName)

    listOf(
        iosArm64(),
        iosSimulatorArm64(),
        macosArm64(),
    ).forEach { target ->
        target.binaries.framework {
            baseName = xcframeworkName
            isStatic = true
            freeCompilerArgs += listOf("-Xbinary=bundleId=com.niki914.zafiro.core")
            xcf.add(this)
            export(project(":business:api"))
            export(project(":business:conversation"))
            export(project(":store"))
            export(project(":libs:logging"))
        }
    }

    applyDefaultHierarchyTemplate()

    sourceSets {
        commonMain.dependencies {
            api(project(":business:api"))
            api(project(":business:conversation"))
            api(project(":store"))
            api(project(":libs:logging"))
            implementation(project(":business:agent"))
            implementation(project(":agent-runtime-core"))
            implementation(project(":libs:okia"))
            implementation(project(":xsettings"))
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
        }

        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
        }
    }
}

skie {
    analytics {
        enabled.set(false)
    }
}
