import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.gradle.api.tasks.testing.Test
import org.gradle.internal.jvm.Jvm

plugins {
    id("com.android.library") version "9.1.1"
}

val ecjToolchain: Configuration by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
}

android {
    namespace = "com.niki914.dexcompiler"
    compileSdk = 37

    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt")
            )
        }
    }

    buildFeatures {
        aidl = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":libs:logging"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")

    ecjToolchain("org.eclipse.jdt:ecj:3.39.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    testImplementation("org.eclipse.jdt:ecj:3.39.0")
    testImplementation(project(":xposed-api"))

    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    androidTestImplementation(project(":xposed-api"))
}

val generatedAssetsRoot = layout.buildDirectory.dir("generated/dexCompilerAssets")
val dynamicApiSourceDir = rootProject.file("xposed-api/src/main/java/com/niki914/xposed/api/dynamic")
val shimSourceDir = file("toolchain-shims")
val stubSourceDir = file("toolchain-stubs")

// WHY: pinned so d8-dex.jar/stubs.jar are reproducible across machines; ToolchainRuntime reflects d8 internals, so floating to latest installed build-tools risks silent API drift.
val PINNED_BUILD_TOOLS_VERSION = "37.0.0"

fun resolveAndroidJar(sdkDir: File, preferredApi: Int): File {
    // WHY: SDK layouts name the dir android-37 or android-37.0 depending on source; pin by major API and take the highest minor within it.
    val candidates = File(sdkDir, "platforms").listFiles()
        ?.filter { it.isDirectory && File(it, "android.jar").isFile }
        ?.mapNotNull { dir ->
            val suffix = dir.name.removePrefix("android-")
            val parts = suffix.split(".")
            if (parts.size !in 1..2) return@mapNotNull null
            val major = parts[0].toIntOrNull() ?: return@mapNotNull null
            val minor = parts.getOrElse(1) { "0" }.toIntOrNull() ?: return@mapNotNull null
            if (major != preferredApi) null else minor to File(dir, "android.jar")
        }
        ?.maxByOrNull { it.first }
    requireNotNull(candidates) { "Pinned android-$preferredApi platform not found under ${File(sdkDir, "platforms").absolutePath}" }
    return candidates.second
}

fun resolveHostD8Jar(sdkDir: File): File {
    val jar = File(sdkDir, "build-tools/$PINNED_BUILD_TOOLS_VERSION/lib/d8.jar")
    require(jar.isFile) { "Pinned build-tools $PINNED_BUILD_TOOLS_VERSION d8.jar not found: ${jar.absolutePath}" }
    return jar
}

fun runProcess(cmd: List<String>, label: String) {
    val process = ProcessBuilder(cmd).redirectErrorStream(true).start()
    val output = process.inputStream.bufferedReader().readText()
    val exitCode = process.waitFor()
    if (exitCode != 0) {
        error("$label failed (exit=$exitCode):\n$output")
    }
}

fun sha256Hex(files: List<File>): String {
    val digest = MessageDigest.getInstance("SHA-256")
    for (file in files) {
        digest.update(file.name.toByteArray())
        file.inputStream().use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

val stubWhitelistPrefixes = listOf(
    "java/",
    "javax/crypto/",
    "javax/net/",
    "javax/security/",
    "android/annotation/",
    "android/app/",
    "android/content/",
    "android/database/",
    "android/graphics/",
    "android/net/",
    "android/os/",
    "android/text/",
    "android/util/",
    "android/view/",
    "android/widget/",
    "org/json/"
)

val prepareDexCompilerAssets = tasks.register("prepareDexCompilerAssets") {
    val sdkDir = androidComponents.sdkComponents.sdkDirectory.get().asFile
    val androidJar = resolveAndroidJar(sdkDir, android.compileSdk ?: 37)
    val hostD8Jar = resolveHostD8Jar(sdkDir)
    inputs.files(ecjToolchain, androidJar, hostD8Jar)
    inputs.dir(dynamicApiSourceDir)
    inputs.dir(shimSourceDir)
    inputs.dir(stubSourceDir)
    outputs.dir(generatedAssetsRoot)

    doLast {
        val ecjJar = ecjToolchain.singleFile
        val javacExe = Jvm.current().javacExecutable.absolutePath
        val javaExe = Jvm.current().javaExecutable.absolutePath

        val workDir = temporaryDir.apply {
            deleteRecursively()
            mkdirs()
        }
        val outAssetsDir = File(generatedAssetsRoot.get().asFile, "dex-compiler").apply {
            deleteRecursively()
            mkdirs()
        }

        val dynamicClassesDir = File(workDir, "dynamic_cls").apply { mkdirs() }
        val dynamicJavaFiles = dynamicApiSourceDir.walkTopDown()
            .filter { it.isFile && it.extension == "java" }
            .map { it.absolutePath }
            .toList()
        require(dynamicJavaFiles.isNotEmpty()) { "No dynamic API java files in $dynamicApiSourceDir" }
        // WHY: xposed-api compiles at Java 17 (classfile v61); ecj --release 8 rejects v61 so dynamic/ must be compiled at Java 8 here.
        runProcess(
            listOf(
                javacExe,
                "-source", "8",
                "-target", "8",
                "-Xlint:-options",
                "-bootclasspath", androidJar.absolutePath,
                "-d", dynamicClassesDir.absolutePath
            ) + dynamicJavaFiles,
            "javac dynamic-api"
        )

        val stubClassesDir = File(workDir, "stub_cls").apply { mkdirs() }
        val stubJavaFiles = stubSourceDir.walkTopDown()
            .filter { it.isFile && it.extension == "java" }
            .map { it.absolutePath }
            .toList()
        // WHY: android.jar omits java.lang.invoke.LambdaMetafactory; compile-time signature stub lets ecj emit Java 8 lambdas.
        runProcess(
            listOf(
                javacExe,
                "-source", "8",
                "-target", "8",
                "-Xlint:-options",
                "-bootclasspath", androidJar.absolutePath,
                "-d", stubClassesDir.absolutePath
            ) + stubJavaFiles,
            "javac lambda-stub"
        )

        val stubsJar = File(outAssetsDir, "stubs.jar")
        val addedEntries = HashSet<String>()
        ZipOutputStream(stubsJar.outputStream().buffered()).use { zos ->
            fun addDirectoryClasses(root: File) {
                root.walkTopDown().filter { it.isFile && it.extension == "class" }.forEach { cls ->
                    val rel = cls.relativeTo(root).invariantSeparatorsPath
                    if (addedEntries.add(rel)) {
                        zos.putNextEntry(ZipEntry(rel))
                        cls.inputStream().use { it.copyTo(zos) }
                        zos.closeEntry()
                    }
                }
            }
            addDirectoryClasses(dynamicClassesDir)
            addDirectoryClasses(stubClassesDir)

            ZipFile(androidJar).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    val name = entry.name
                    if (entry.isDirectory || !name.endsWith(".class")) continue
                    if (stubWhitelistPrefixes.none { name.startsWith(it) }) continue
                    if (addedEntries.add(name)) {
                        zos.putNextEntry(ZipEntry(name))
                        zip.getInputStream(entry).use { it.copyTo(zos) }
                        zos.closeEntry()
                    }
                }
            }
        }

        val shimClassesDir = File(workDir, "shim_cls").apply { mkdirs() }
        val shimJavaFiles = shimSourceDir.walkTopDown()
            .filter { it.isFile && it.extension == "java" }
            .map { it.absolutePath }
            .toList()
        // WHY: Android lacks javax.lang.model.SourceVersion; shim provides RELEASE_0..8 so ecj falls back to non-JRT path.
        runProcess(
            listOf(
                javacExe,
                "-source", "8",
                "-target", "8",
                "-Xlint:-options",
                "-bootclasspath", androidJar.absolutePath,
                "-d", shimClassesDir.absolutePath
            ) + shimJavaFiles,
            "javac ecj-shim"
        )
        val shimClassFiles = shimClassesDir.walkTopDown()
            .filter { it.isFile && it.extension == "class" }
            .map { it.absolutePath }
            .toList()

        val ecjRawDexZip = File(workDir, "ecj-raw-dex.jar")
        runProcess(
            listOf(
                javaExe, "-Xmx1024m",
                "-cp", hostD8Jar.absolutePath,
                "com.android.tools.r8.D8",
                "--min-api", "26",
                "--lib", androidJar.absolutePath,
                "--output", ecjRawDexZip.absolutePath,
                ecjJar.absolutePath
            ) + shimClassFiles,
            "d8 ecj"
        )

        // WHY: ecj requires its 97 non-class resources (messages.properties, parser/*.rsc) at runtime or throws MissingResourceException.
        val ecjDexJar = File(outAssetsDir, "ecj-dex.jar")
        val ecjWritten = HashSet<String>()
        ZipOutputStream(ecjDexJar.outputStream().buffered()).use { zos ->
            ZipFile(ecjRawDexZip).use { dexZip ->
                val entries = dexZip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.isDirectory) continue
                    if (ecjWritten.add(entry.name)) {
                        zos.putNextEntry(ZipEntry(entry.name))
                        dexZip.getInputStream(entry).use { it.copyTo(zos) }
                        zos.closeEntry()
                    }
                }
            }
            ZipFile(ecjJar).use { origZip ->
                val entries = origZip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    val name = entry.name
                    if (entry.isDirectory || name.endsWith(".class")) continue
                    if (name.startsWith("META-INF/") && (name.endsWith(".SF") || name.endsWith(".DSA") || name.endsWith(".RSA") || name == "META-INF/MANIFEST.MF")) {
                        continue
                    }
                    if (ecjWritten.add(name)) {
                        zos.putNextEntry(ZipEntry(name))
                        origZip.getInputStream(entry).use { it.copyTo(zos) }
                        zos.closeEntry()
                    }
                }
            }
        }

        val d8DexJar = File(outAssetsDir, "d8-dex.jar")
        runProcess(
            listOf(
                javaExe, "-Xmx1024m",
                "-cp", hostD8Jar.absolutePath,
                "com.android.tools.r8.D8",
                "--min-api", "26",
                "--lib", androidJar.absolutePath,
                "--output", d8DexJar.absolutePath,
                hostD8Jar.absolutePath
            ),
            "d8 self"
        )

        val fingerprintFile = File(outAssetsDir, "fingerprint.txt")
        fingerprintFile.writeText(sha256Hex(listOf(stubsJar, ecjDexJar, d8DexJar)))
    }
}

android.sourceSets.named("main") {
    assets.srcDir(generatedAssetsRoot.get().asFile)
}

tasks.matching { it.name.startsWith("merge") && it.name.endsWith("Assets") }.configureEach {
    dependsOn(prepareDexCompilerAssets)
}

tasks.withType<Test>().configureEach {
    dependsOn(prepareDexCompilerAssets)
    doFirst {
        val sdkDir = androidComponents.sdkComponents.sdkDirectory.get().asFile
        val assetsDir = File(generatedAssetsRoot.get().asFile, "dex-compiler")
        systemProperty("dexcompiler.stubsJar", File(assetsDir, "stubs.jar").absolutePath)
        systemProperty("dexcompiler.d8Jar", resolveHostD8Jar(sdkDir).absolutePath)
    }
}
