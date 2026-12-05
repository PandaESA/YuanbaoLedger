plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.kapt")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.dagger.hilt.android")
}

import com.android.build.api.artifact.SingleArtifact
import groovy.json.JsonOutput
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.time.Instant
import org.gradle.api.logging.LogLevel
import org.gradle.util.GradleVersion
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

val personalRelease = providers.gradleProperty("personalRelease").orNull == "true"
val signingPrefix = if (personalRelease) "YUANBAO_PERSONAL" else "YUANBAO_RELEASE"
val signingStore = providers.environmentVariable("${signingPrefix}_STORE").orNull
val signingPassword = providers.environmentVariable("${signingPrefix}_PASSWORD").orNull
val signingAlias = if (personalRelease) {
    providers.environmentVariable("YUANBAO_PERSONAL_ALIAS").orNull
} else {
    "yuanbao-ledger-release"
}
val releaseBuildTools = "34.0.0"
val officialCertificateFile = rootProject.file("release/official-certificate.sha256")
val lastPublishedCodeFile = rootProject.file("release/last-published-version-code.txt")

if (signingPassword != null &&
    (gradle.startParameter.isConfigurationCacheRequested || gradle.startParameter.logLevel == LogLevel.DEBUG)
) {
    throw GradleException("Signing credentials require --no-configuration-cache and normal logging.")
}

fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

fun officialCertificate(): String = officialCertificateFile.readText().trim().also {
    if (!Regex("[0-9a-f]{64}").matches(it)) {
        throw GradleException("The recorded official certificate SHA-256 is invalid.")
    }
}

val validateReleaseKey by tasks.registering {
    doLast {
        val storePath = signingStore?.takeIf { it.isNotBlank() }
        val password = signingPassword?.takeIf { it.isNotEmpty() }
        val alias = signingAlias?.takeIf { it.isNotBlank() }
        if (storePath == null || password == null || alias == null) {
            throw GradleException("Missing $signingPrefix signing configuration. See RELEASE_SIGNING.md.")
        }
        val store = File(storePath)
        if (!store.isAbsolute || !store.isFile) {
            throw GradleException("$signingPrefix signing requires an existing absolute PKCS12 file path.")
        }
        val passwordChars = password.toCharArray()
        val fingerprint = try {
            val keys = KeyStore.getInstance("PKCS12")
            store.inputStream().use { keys.load(it, passwordChars) }
            val certificate = keys.getCertificate(alias)
            if (certificate == null || keys.getKey(alias, passwordChars) !is PrivateKey) {
                throw GradleException("The configured PKCS12 alias has no usable private key.")
            }
            MessageDigest.getInstance("SHA-256").digest(certificate.encoded).toHex()
        } catch (_: GeneralSecurityException) {
            throw GradleException("Unable to open the configured PKCS12 private key. Check the file, password and alias.")
        } catch (_: IOException) {
            throw GradleException("Unable to read the configured PKCS12 file. Check the file and password.")
        } finally {
            passwordChars.fill('\u0000')
        }
        if (personalRelease && fingerprint == officialCertificate()) {
            throw GradleException("A personal build must use a personal signing certificate.")
        }
        if (!personalRelease && fingerprint != officialCertificate()) {
            throw GradleException("The configured signing certificate does not match the official SHA-256 fingerprint.")
        }
    }
}

tasks.configureEach {
    if (name in listOf("packageRelease", "validateSigningRelease", "packageReleaseBundle", "signReleaseBundle")) {
        dependsOn(validateReleaseKey)
    }
    if (name == "preReleaseBuild") mustRunAfter(validateReleaseKey)
}

// Package the reviewed HTML directly; builds do not require Node or a CDN.
val startupAssets = layout.buildDirectory.dir("generated/startupAssets")
val syncStartupAssets by tasks.registering(Sync::class) {
    from(rootProject.layout.projectDirectory.dir("splash-preview")) {
        include("index.html", "styles.css", "animation.js")
        include("assets/scene/*.png")
    }
    into(startupAssets.map { it.dir("startup") })
}

val licenseAssets = layout.buildDirectory.dir("generated/licenseAssets")
val syncLicenseAssets by tasks.registering(Sync::class) {
    listOf("LICENSE", "THIRD_PARTY_NOTICES.md").forEach { name ->
        val document = rootProject.layout.projectDirectory.file(name)
        inputs.file(document)
        from(document)
    }
    into(licenseAssets.map { it.dir("licenses") })
}

android {
    namespace = "com.yuanbao.ledger"
    compileSdk = 35
    buildToolsVersion = releaseBuildTools

    defaultConfig {
        applicationId = "com.yuanbao.ledger"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    val selectedReleaseSigning = signingConfigs.create("yuanbaoRelease") {
        storeType = "PKCS12"
        storeFile = signingStore?.takeIf { it.isNotBlank() }?.let(::File)
        storePassword = signingPassword
        keyAlias = signingAlias
        keyPassword = signingPassword
        enableV2Signing = true
    }
    buildTypes.named("release") {
        signingConfig = selectedReleaseSigning
        if (personalRelease) {
            applicationIdSuffix = ".personal"
            versionNameSuffix = "-personal"
        }
    }

    buildFeatures { compose = true; buildConfig = true }
    sourceSets.getByName("androidTest").assets.srcDir("$projectDir/schemas")
    // Opt-in measurement harness; regular instrumentation discovery stays unchanged.
    if (providers.gradleProperty("performanceBaseline").orNull == "true") {
        sourceSets.getByName("androidTest").java.srcDir("src/performanceTest/java")
    }
    sourceSets.getByName("main").assets.srcDir(startupAssets)
    sourceSets.getByName("main").assets.srcDir(licenseAssets)
    packaging {
        // graphics-path 1.0.1 ships stripped binaries for all four ABIs.
        // Package these prebuilt files unchanged without requiring a local NDK.
        jniLibs.keepDebugSymbols += "**/libandroidx.graphics.path.so"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

val sdkDirectory = androidComponents.sdkComponents.sdkDirectory
val windows = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)
val javaExecutable = File(System.getProperty("java.home"), if (windows) "bin/java.exe" else "bin/java")
val releaseVersionName = checkNotNull(android.defaultConfig.versionName)
val releaseVersionCode = checkNotNull(android.defaultConfig.versionCode)
val releaseMinSdk = checkNotNull(android.defaultConfig.minSdk)
val releaseTargetSdk = checkNotNull(android.defaultConfig.targetSdk)
val releaseApplicationId = checkNotNull(android.defaultConfig.applicationId)
val releaseCompileSdk = checkNotNull(android.compileSdk)

fun runReleaseTool(vararg args: String): String {
    val output = ByteArrayOutputStream()
    val result = exec {
        commandLine(*args)
        standardOutput = output
        errorOutput = output
        isIgnoreExitValue = true
    }
    if (result.exitValue != 0) {
        throw GradleException("${File(args.first()).name} rejected the input (exit ${result.exitValue}).\n$output")
    }
    return output.toString(Charsets.UTF_8)
}

fun verifyOfficialApkFile(apk: File) {
    if (!apk.isFile) throw GradleException("The requested APK file does not exist.")
    val buildTools = sdkDirectory.get().asFile.resolve("build-tools/$releaseBuildTools")
    val signer = buildTools.resolve("lib/apksigner.jar")
    val aapt2 = buildTools.resolve(if (windows) "aapt2.exe" else "aapt2")
    val verification = runReleaseTool(
        javaExecutable.path, "-jar", signer.path, "verify", "--verbose", "--print-certs",
        "--min-sdk-version", releaseMinSdk.toString(), apk.absolutePath
    )
    val certificates = Regex("(?m)^Signer #\\d+ certificate SHA-256 digest: ([0-9a-fA-F]{64})\\s*$")
        .findAll(verification).map { it.groupValues[1].lowercase() }.toList()
    val hasV2 = verification.lineSequence().any { it.startsWith("Verified using v2 scheme ") && it.endsWith(": true") }
    if (!hasV2 || certificates != listOf(officialCertificate())) {
        throw GradleException("APK must have a valid v2 signature from the single official certificate.")
    }
    val metadata = runReleaseTool(aapt2.path, "dump", "badging", apk.absolutePath)
    val expectedPackage = "package: name='$releaseApplicationId' versionCode='$releaseVersionCode' versionName='$releaseVersionName'"
    if (!metadata.lineSequence().any { it.startsWith(expectedPackage) } ||
        !metadata.lineSequence().any { it == "sdkVersion:'$releaseMinSdk'" } ||
        !metadata.lineSequence().any { it == "targetSdkVersion:'$releaseTargetSdk'" } ||
        metadata.lineSequence().any { it == "application-debuggable" }
    ) {
        throw GradleException("APK package, version, Android SDK range or debuggable flag does not match this release.")
    }
    logger.lifecycle("Official signature verified for ${apk.name}.")
}

val suppliedApk = providers.gradleProperty("officialApk")
val expectedSourceCommit = providers.gradleProperty("officialSourceCommit")
tasks.register("verifyOfficialApk") {
    group = "verification"
    description = "Verifies a supplied APK against the recorded official certificate and current release version."
    doLast {
        val path = suppliedApk.orNull ?: throw GradleException("Supply -PofficialApk=<path-to-apk>.")
        verifyOfficialApkFile(rootProject.file(path))
    }
}

fun File.apkSha256(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().buffered().use { stream ->
        val buffer = ByteArray(64 * 1024)
        var count = stream.read(buffer)
        while (count != -1) {
            digest.update(buffer, 0, count)
            count = stream.read(buffer)
        }
    }
    return digest.digest().toHex()
}

fun checkedReleaseCommit(): String {
    val lastCode = lastPublishedCodeFile.readText().trim().toIntOrNull()
    if (lastCode == null || lastCode < 0 || releaseVersionCode <= lastCode ||
        !Regex("(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)").matches(releaseVersionName)
    ) {
        throw GradleException("An official version must use X.Y.Z and a versionCode above the last published code.")
    }
    val git = arrayOf("git", "-C", rootProject.projectDir.absolutePath, "--no-optional-locks")
    if (runReleaseTool(*git, "status", "--porcelain", "--untracked-files=all").isNotBlank()) {
        throw GradleException("The official release source must be a clean Git commit.")
    }
    val commit = runReleaseTool(*git, "rev-parse", "HEAD").trim()
    if (commit != expectedSourceCommit.orNull) {
        throw GradleException("The source commit does not match the one selected before building. Use Build-ReleaseApk.ps1.")
    }
    return commit
}

androidComponents.onVariants(androidComponents.selector().withBuildType("release")) { variant ->
    val apkFolder = variant.artifacts.get(SingleArtifact.APK)
    val loader = variant.artifacts.getBuiltArtifactsLoader()
    if (!personalRelease) {
        fun assembledApk(): File {
            val outputs = loader.load(apkFolder.get())?.elements
            val output = outputs?.singleOrNull()
                ?: throw GradleException("Expected exactly one Release APK from the packaging task.")
            return File(output.outputFile)
        }

        val verifyAssembled = tasks.register("verifyAssembledOfficialRelease") {
            group = "verification"
            inputs.dir(apkFolder)
            doLast { verifyOfficialApkFile(assembledApk()) }
        }
        val checkSource = tasks.register("checkOfficialReleaseSource") {
            group = "verification"
            description = "Checks release version and source before packaging an official candidate."
            doLast { checkedReleaseCommit() }
        }
        tasks.configureEach {
            if (name == "assembleRelease") dependsOn(verifyAssembled)
            if (name == "preReleaseBuild") mustRunAfter(checkSource)
        }

        tasks.register("prepareOfficialRelease") {
            group = "build"
            description = "Stages a verified APK, checksums and its source/build record from a clean commit."
            dependsOn(checkSource, verifyAssembled, "lintRelease")
            doLast {
                val commit = checkedReleaseCommit()
                val kotlinVersion = Regex("""id\("org\.jetbrains\.kotlin\.android"\) version "([^"]+)"""")
                    .find(rootProject.file("build.gradle.kts").readText())?.groupValues?.get(1)
                    ?: throw GradleException("Cannot record the Kotlin version from the root build file.")
                val apk = assembledApk()
                val stem = "YuanbaoLedger-$releaseVersionName-vc$releaseVersionCode"
                val apkName = "$stem-release.apk"
                val archiveRoot = rootProject.file(".gradle/verified-releases").toPath()
                val destination = archiveRoot.resolve(stem)
                if (Files.exists(destination)) {
                    throw GradleException("A verified artifact already exists for $stem. Preserve it before preparing another candidate.")
                }
                Files.createDirectories(archiveRoot)
                val staging = Files.createTempDirectory(archiveRoot, "$stem-part-")
                val checksum = "SHA256SUMS.txt"
                val record = "build-record.json"
                try {
                    val copiedApk = Files.copy(apk.toPath(), staging.resolve(apkName)).toFile()
                    val hash = copiedApk.apkSha256()
                    if (hash != apk.apkSha256()) throw GradleException("APK changed while it was being copied.")
                    verifyOfficialApkFile(copiedApk)
                    Files.writeString(staging.resolve(checksum), "$hash  $apkName\n")
                    val details = linkedMapOf(
                        "tag" to "v$releaseVersionName", "commit" to commit, "preparedAtUtc" to Instant.now().toString(),
                        "applicationId" to releaseApplicationId, "versionName" to releaseVersionName,
                        "versionCode" to releaseVersionCode, "apk" to apkName, "apkSha256" to hash,
                        "certificateSha256" to officialCertificate(), "gradle" to GradleVersion.current().version,
                        "agp" to com.android.Version.ANDROID_GRADLE_PLUGIN_VERSION, "kotlin" to kotlinVersion,
                        "javaVersion" to System.getProperty("java.runtime.version"),
                        "javaVendor" to System.getProperty("java.vendor"), "buildTools" to releaseBuildTools,
                        "compileSdk" to releaseCompileSdk, "minSdk" to releaseMinSdk, "targetSdk" to releaseTargetSdk
                    )
                    Files.writeString(staging.resolve(record), JsonOutput.prettyPrint(JsonOutput.toJson(details)) + "\n")
                    Files.move(staging, destination)
                } finally {
                    for (file in listOf(apkName, checksum, record)) Files.deleteIfExists(staging.resolve(file))
                    Files.deleteIfExists(staging)
                }
                logger.lifecycle("Prepared verified candidate in $destination")
            }
        }
    }
}

tasks.named("preBuild") { dependsOn(syncStartupAssets, syncLicenseAssets) }

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.webkit:webkit:1.14.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    implementation("com.google.dagger:hilt-android:2.56.2")
    // Tests currently declare no Room/Hilt processor annotations. Keep their
    // processor paths empty; add kaptTest/kaptAndroidTest when tests need them.
    listOf("kaptDebug", "kaptRelease").forEach { configuration ->
        add(configuration, "androidx.room:room-compiler:2.7.2")
        add(configuration, "com.google.dagger:hilt-compiler:2.56.2")
    }
    implementation("androidx.hilt:hilt-navigation-compose:1.2.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("androidx.room:room-testing:2.7.2")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.12.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation("androidx.room:room-testing:2.7.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

kapt {
    correctErrorTypes = true
    includeCompileClasspath = false
    arguments { arg("room.schemaLocation", "$projectDir/schemas") }
}
