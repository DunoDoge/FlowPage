import com.github.jk1.license.LicenseReportExtension
import com.github.jk1.license.render.JsonReportRenderer
import com.github.jk1.license.render.SimpleHtmlReportRenderer
import groovy.json.JsonSlurper
import java.util.Properties
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.license.report)
}

// ---- Release signing material (decision B-03) ------------------------------------------------
// Secrets come from environment variables (CI secret / local shell) first, then from a gitignored
// keystore.properties. Nothing here is committed: *.jks and keystore.properties are gitignored.
// The official release key is owned and stored by the project Owner; a local key only lets the
// signing gate run on this machine. Debug signing is never used as a fallback.
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) keystorePropertiesFile.inputStream().use { load(it) }
}
fun signingValue(envName: String, propName: String): String? =
    (System.getenv(envName) ?: keystoreProperties.getProperty(propName))?.takeIf { it.isNotBlank() }

val releaseStoreFileName = signingValue("FLOWPAGE_RELEASE_STORE_FILE", "storeFile")
val releaseStorePassword = signingValue("FLOWPAGE_RELEASE_STORE_PASSWORD", "storePassword")
val releaseKeyAlias = signingValue("FLOWPAGE_RELEASE_KEY_ALIAS", "keyAlias")
val releaseKeyPassword = signingValue("FLOWPAGE_RELEASE_KEY_PASSWORD", "keyPassword")
val releaseStoreFile = releaseStoreFileName?.let { rootProject.file(it) }?.takeIf { it.exists() }
val releaseSigningConfigured = releaseStoreFile != null &&
    releaseStorePassword != null && releaseKeyAlias != null && releaseKeyPassword != null

android {
    namespace = "com.dunodoge.flowpage"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.dunodoge.flowpage"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (releaseSigningConfigured) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            // Release is minified + resource-shrunk (task 15.1 / design D20). Debug is neither, so a
            // debug build can freely substitute controlled services without R8 in the way.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // §12.6 four-group release gating (I/L/R/T). Only groups whose acceptance passed are listed;
            // rollback = drop a token here (hides that group's entries) — schema and remote/local data are
            // never deleted. Keep in sync with docs/release.md; verifyReleaseFeatureGating enforces it.
            buildConfigField("String", "RELEASED_FEATURE_GROUPS", "\"INTAKE,LIBRARY,READER,TRANSFER\"")
            if (releaseSigningConfigured) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            isMinifyEnabled = false
            // Debug exposes every group (development/tests). verifyReleaseFeatureGating asserts debug is a
            // superset of release so a group can never be tested only after it was release-gated off.
            buildConfigField("String", "RELEASED_FEATURE_GROUPS", "\"INTAKE,LIBRARY,READER,TRANSFER\"")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // Shared test fixtures (fake clock, fakes, golden data) are compiled into BOTH the JVM unit-test
    // and the instrumented (androidTest) source sets. Keep these files platform-neutral Kotlin only:
    // they must not reference Android APIs, otherwise the JVM unit-test compilation would fail.
    // Test doubles live here (NOT in `main`) so release builds can never link fake/debug services.
    sourceSets {
        getByName("test") {
            java.srcDir("src/sharedTest/java")
        }
        getByName("androidTest") {
            java.srcDir("src/sharedTest/java")
            // Exported Room schemas are read by MigrationTestHelper under androidTest.
            assets.srcDir("$projectDir/schemas")
        }
    }
}

val configuredApplicationId = android.defaultConfig.applicationId
val configuredVersionCode = android.defaultConfig.versionCode
val configuredVersionName = android.defaultConfig.versionName

kotlin {
    jvmToolchain(21)
}

// Room schema export (design D07 / 4.2). Schemas are versioned artifacts under `app/schemas` and are
// required by MigrationTestHelper; exportSchema is enabled on the @Database and never destructive.
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    // kotlin-stdlib-common carries no JVM artifact; declare it as replaced by kotlin-stdlib so it is
    // excluded from the resolved graph and the dependency lock (avoids a lock/graph mismatch).
    modules {
        module("org.jetbrains.kotlin:kotlin-stdlib-common") {
            replacedBy("org.jetbrains.kotlin:kotlin-stdlib")
        }
    }

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)

    implementation(libs.androidx.navigation.compose)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.paging.runtime)
    implementation(libs.androidx.paging.compose)

    implementation(libs.androidx.datastore.preferences)

    implementation(libs.kotlinx.serialization.json)

    implementation(libs.okhttp)

    // Runtime candidates under collection change 3.7 (design B-08) compatibility probe. Introduced on
    // the runtime classpath only to validate resolution / licensing / APK size / startup impact; they
    // are deliberately NOT wired into any business code yet. Removal is a one-line revert per entry.
    implementation(libs.icu4j) // 5.2 Chinese title pinyin sort key (write-time only)
    implementation(libs.jsoup) // 9.x browser-bookmark HTML import parsing
    implementation(libs.coil.compose) // 8.x reader image loading

    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.androidx.test.core)

    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.uiautomator)
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
}

// Forward the opt-in real-network diagnostic gate (-Drealsync=true) to the forked unit-test JVM so the
// JVM real-sync reproduction test can be run on demand. Absent = that test Assume-skips, so normal
// builds/gates are unaffected. Only these three keys are forwarded (no blanket property propagation).
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    listOf("realsync", "realsync.creds", "realsync.out").forEach { key ->
        System.getProperty(key)?.let { systemProperty(key, it) }
    }
}

// Lock every resolvable configuration so resolved dependency versions are reproducible.
dependencyLocking {
    lockAllConfigurations()
}

// ---- Release compliance: dependency license report (task 15.2) --------------------------------
//
// The license report is generated from the release runtime classpath (transitive, no omissions) and
// rendered both to HTML (human review) and JSON (machine gate: `verifyDependencyLicenses`).
configure<LicenseReportExtension> {
    excludeOwnGroup = true
    configurations = arrayOf("releaseRuntimeClasspath")
    renderers = arrayOf(
        SimpleHtmlReportRenderer("index.html"),
        JsonReportRenderer("licenses.json"),
    )
}

// Approved license allow-list (decision B-09): Apache-2.0 / BSD / MIT and similar permissive
// licenses. Anything unknown or outside this set blocks the release.
val allowedLicense: (String?) -> Boolean = { raw ->
    val s = raw?.lowercase().orEmpty()
    when {
        s.isBlank() -> false
        s.contains("apache") && (s.contains("2.0") || s.contains("2 ")) -> true
        Regex("(^|[^a-z])bsd([^a-z]|$)").containsMatchIn(s) -> true
        Regex("(^|[^a-z])mit([^a-z]|$)").containsMatchIn(s) -> true
        // Unicode/ICU License (Unicode-3.0): explicitly approved by the Owner under decision B-08
        // (dependency admission) / B-09 (license policy) for ICU4J (collection 3.7). Permissive and
        // OSI-recognized; the only obligation is to retain the copyright/license notice. Kept as a
        // targeted allowance (matches the "Unicode" license family) rather than a blanket match.
        s.contains("unicode") -> true
        else -> false
    }
}

val dynamicVersionToken = Regex("""(\+|\blatest\.|\blatest\.release\b|\[[^\]]*\]|\([^)]*\))""")

tasks.register("verifyDependencyLicenses") {
    group = "verification"
    description = "Blocks release when the version catalog/locks/verification metadata are missing, " +
        "when a dependency license is unknown or outside the approved allow-list, or when the license " +
        "report is absent (task 15.2, decision B-09)."
    dependsOn("generateLicenseReport")
    doLast {
        val problems = mutableListOf<String>()

        // 1. Version catalog: fixed versions only (no '+', 'latest.*' or '[..)/(..)' ranges).
        val catalog = project.rootProject.file("gradle/libs.versions.toml")
        if (!catalog.exists()) {
            problems += "Missing version catalog: gradle/libs.versions.toml"
        } else {
            catalog.readLines().forEachIndexed { i, line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("#") || !trimmed.contains("=")) return@forEachIndexed
                val value = trimmed.substringAfter("=").substringBefore("#").trim().trim('"')
                if (dynamicVersionToken.containsMatchIn(value)) {
                    problems += "Dynamic version '${value}' in version catalog (line ${i + 1})"
                }
            }
        }

        // 2. Dependency locking present for the app and settings modules.
        listOf("app/gradle.lockfile", "settings-gradle.lockfile").forEach { rel ->
            if (!project.rootProject.file(rel).exists()) problems += "Missing dependency lockfile: $rel"
        }

        // 3. Gradle dependency-verification metadata present and enabled.
        val verification = project.rootProject.file("gradle/verification-metadata.xml")
        if (!verification.exists()) {
            problems += "Missing gradle/verification-metadata.xml"
        } else {
            val text = verification.readText()
            if (!text.contains("<verify-metadata>true</verify-metadata>")) {
                problems += "dependency verification metadata must enable verify-metadata=true"
            }
            if (!text.contains("<component ")) problems += "dependency verification metadata has no components"
        }

        // 4. License report + allow-list.
        val report = project.layout.buildDirectory.file("reports/dependency-license/licenses.json").get().asFile
        if (!report.exists()) {
            problems += "Missing license report: ${report.path} (run :app:generateLicenseReport)"
        } else {
            @Suppress("UNCHECKED_CAST")
            val root = JsonSlurper().parse(report) as Map<String, Any?>
            @Suppress("UNCHECKED_CAST")
            val deps = (root["dependencies"] as? List<Map<String, Any?>>).orEmpty()
            if (deps.isEmpty()) problems += "License report contains no dependencies — refusing to pass on an empty report"
            deps.forEach { dep ->
                val name = dep["moduleName"]?.toString() ?: "<unknown>"
                val version = dep["moduleVersion"]?.toString() ?: "?"
                val license = dep["moduleLicense"]?.toString()
                if (!allowedLicense(license)) {
                    problems += "Dependency '$name:$version' has unknown or disallowed license: ${license ?: "<none>"}"
                }
            }
            println("verifyDependencyLicenses: checked ${deps.size} release runtime dependencies against the allow-list (Apache-2.0 / BSD / MIT).")
        }

        if (problems.isNotEmpty()) {
            throw GradleException("verifyDependencyLicenses FAILED:\n - " + problems.joinToString("\n - "))
        }
        println("verifyDependencyLicenses PASSED")
    }
}

tasks.register("verifyReleaseSigning") {
    group = "verification"
    description = "Verifies B-03 release identity (com.dunodoge.flowpage / versionCode 1 / versionName " +
        "1.0.0), requires real release signing material (never the debug certificate), asserts the " +
        "keystore is git-ignored, and runs apksigner verify on the signed APK (task 15.3)."
    dependsOn("assembleRelease")
    doLast {
        val problems = mutableListOf<String>()

        if (configuredApplicationId != "com.dunodoge.flowpage") {
            problems += "applicationId is '$configuredApplicationId', expected 'com.dunodoge.flowpage' (B-03)"
        }
        if (configuredVersionCode != 1) problems += "versionCode is $configuredVersionCode, expected 1"
        if (configuredVersionName != "1.0.0") problems += "versionName is '$configuredVersionName', expected '1.0.0'"

        if (!releaseSigningConfigured) {
            problems += "Release signing material missing: set FLOWPAGE_RELEASE_STORE_FILE / _STORE_PASSWORD / " +
                "_KEY_ALIAS / _KEY_PASSWORD (or a gitignored keystore.properties). The debug certificate is " +
                "never used as a fallback."
        } else {
            val storeFile = releaseStoreFile!!
            val gitCheck = ProcessBuilder("git", "check-ignore", "-q", storeFile.absolutePath)
                .directory(project.rootProject.projectDir)
                .redirectErrorStream(true)
                .start()
            if (gitCheck.waitFor() == 0) {
                println("verifyReleaseSigning: keystore '${storeFile.name}' is git-ignored (good).")
            } else {
                problems += "Signing keystore '${storeFile.name}' is NOT git-ignored — it must never be committed (B-03)."
            }
        }

        val apk = project.file("build/outputs/apk/release/app-release.apk")
        if (!apk.exists()) {
            problems += "Signed release APK not found at ${apk.path} (unsigned builds emit app-release-unsigned.apk)."
        } else {
            val sdk = System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
            val versions = listOf("36.0.0", "35.0.0", "30.0.3")
            val apksigner = sdk?.let { s ->
                versions.map { project.file("$s/build-tools/$it/apksigner.bat") }
                    .plus(versions.map { project.file("$s/build-tools/$it/apksigner") })
                    .firstOrNull { it.exists() }
            }
            if (apksigner == null) {
                problems += "apksigner not found under ANDROID_HOME/build-tools — cannot verify the signed APK."
            } else {
                val isBat = apksigner.name.endsWith(".bat", ignoreCase = true)
                val cmd = if (isBat) {
                    listOf("cmd", "/c", apksigner.absolutePath, "verify", "--print-certs", apk.absolutePath)
                } else {
                    listOf(apksigner.absolutePath, "verify", "--print-certs", apk.absolutePath)
                }
                val proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
                val out = proc.inputStream.bufferedReader().readText()
                val code = proc.waitFor()
                println(out.trim())
                // apksigner returns exit code 0 only when the APK verifies; --print-certs adds the
                // signer certificate lines we use to prove it is NOT the debug certificate.
                if (code != 0) {
                    problems += "apksigner verify failed for ${apk.name} (exit $code)"
                } else if (!out.contains("Signer #1 certificate DN", ignoreCase = true)) {
                    problems += "apksigner produced no signer certificate for ${apk.name}"
                }
                if (out.contains("Android Debug", ignoreCase = true)) {
                    problems += "Release APK is signed with the Android DEBUG certificate — forbidden (B-03)."
                }
            }
            println("verifyReleaseSigning: signed APK = ${apk.absolutePath} (${apk.length()} bytes)")
        }

        if (problems.isNotEmpty()) {
            throw GradleException("verifyReleaseSigning FAILED:\n - " + problems.joinToString("\n - "))
        }
        println("verifyReleaseSigning PASSED")
    }
}

tasks.register("verifyNoSensitiveDiagnostics") {
    group = "verification"
    description = "Ensures diagnostics expose only the four allowed fields, carry no upload/network " +
        "channel and no sensitive field identifiers, and that backups are disabled (tasks 15.4 / B-10)."
    doLast {
        val problems = mutableListOf<String>()

        fun stripComments(text: String): String = text
            .replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("//[^\\n]*"), "")

        val diagFiles = listOf(
            "src/main/java/com/dunodoge/flowpage/core/diagnostics/DiagnosticsLog.kt",
            "src/main/java/com/dunodoge/flowpage/core/diagnostics/FileDiagnosticsRepository.kt",
            "src/main/java/com/dunodoge/flowpage/core/contracts/DiagnosticsRepository.kt",
            "src/main/java/com/dunodoge/flowpage/feature/sync/DiagnosticsSection.kt",
        ).map { project.file(it) }

        val networkTokens = listOf(
            "okhttp3", "HttpURLConnection", "newCall(", "WebDav", "MultipartBody",
            "RequestBody", "java.net.URL", "HttpUrl", "openConnection",
        )
        val sensitiveFieldTokens = listOf(
            "password", "token", "secret", "credential", "authorization",
            "responseBody", "requestBody", "queryString",
        )
        diagFiles.forEach { f ->
            if (!f.exists()) {
                problems += "Expected diagnostics source missing: ${f.path}"
                return@forEach
            }
            val code = stripComments(f.readText())
            networkTokens.forEach { tok ->
                if (code.contains(tok)) {
                    problems += "Diagnostics file ${f.name} references network/upload token '$tok' (no upload channel allowed)."
                }
            }
            sensitiveFieldTokens.forEach { tok ->
                if (Regex("(?i)\\b" + Regex.escape(tok) + "\\b").containsMatchIn(code)) {
                    problems += "Diagnostics file ${f.name} exposes sensitive field token '$tok'."
                }
            }
        }

        val syncModels = project.file("src/main/java/com/dunodoge/flowpage/core/model/SyncModels.kt")
        if (!syncModels.exists()) {
            problems += "Missing SyncModels.kt"
        } else {
            val match = Regex("data class SyncDiagnostic\\(([\\s\\S]*?)\\)").find(syncModels.readText())
            if (match == null) {
                problems += "Could not locate SyncDiagnostic declaration"
            } else {
                val fields = Regex("val\\s+(\\w+)\\s*:").findAll(match.groupValues[1])
                    .map { it.groupValues[1] }.toSet()
                val allowed = setOf("result", "durationMillis", "errorCategory", "requestCount")
                if (fields != allowed) {
                    problems += "SyncDiagnostic fields ${fields} != allowed ${allowed} (no sensitive fields)."
                }
            }
        }

        val manifest = project.file("src/main/AndroidManifest.xml")
        if (!manifest.exists()) {
            problems += "Missing AndroidManifest.xml"
        } else if (!Regex("android:allowBackup=\"false\"").containsMatchIn(manifest.readText())) {
            problems += "AndroidManifest must set android:allowBackup=\"false\" (B-10 — no backup/migration promise)."
        }

        if (problems.isNotEmpty()) {
            throw GradleException("verifyNoSensitiveDiagnostics FAILED:\n - " + problems.joinToString("\n - "))
        }
        println("verifyNoSensitiveDiagnostics PASSED")
    }
}

fun indexOfBytes(haystack: ByteArray, needle: ByteArray): Int {
    if (needle.isEmpty() || haystack.size < needle.size) return -1
    outer@ for (i in 0..haystack.size - needle.size) {
        for (j in needle.indices) if (haystack[i + j] != needle[j]) continue@outer
        return i
    }
    return -1
}

tasks.register("verifyReleaseNoDebugArtifacts") {
    group = "verification"
    description = "Asserts the signed release APK links no test doubles / debug backdoors (fake services)."
    dependsOn("assembleRelease")
    doLast {
        val apk = project.file("build/outputs/apk/release/app-release.apk")
        if (!apk.exists()) throw GradleException("Release APK not found: ${apk.path}")
        val forbidden = listOf(
            "Lcom/dunodoge/flowpage/core/contracts/fake/",
            "FakeSyncEngine", "FakeLibraryRepository", "FakeSettingsRepository",
            "FakeCredentialStore", "FakeDiagnosticsRepository", "FakeSnapshotStore",
            "FakeWebDavClient", "FakeSyncLocalStore",
        ).map { it.toByteArray(Charsets.UTF_8) }
        val hits = mutableListOf<String>()
        ZipFile(apk).use { zip ->
            zip.entries().asSequence()
                .filter { it.name.matches(Regex("classes\\d*\\.dex")) }
                .forEach { entry ->
                    val bytes = zip.getInputStream(entry).readBytes()
                    forbidden.forEach { needle ->
                        if (indexOfBytes(bytes, needle) >= 0) hits += "${String(needle)} in ${entry.name}"
                    }
                }
        }
        if (hits.isNotEmpty()) {
            throw GradleException(
                "verifyReleaseNoDebugArtifacts FAILED — release APK contains fake/debug classes:\n - " +
                    hits.joinToString("\n - "),
            )
        }
        println("verifyReleaseNoDebugArtifacts PASSED — no fake/debug classes in the release APK")
    }
}

tasks.register("verifyReleaseFeatureGating") {
    group = "verification"
    description = "Asserts the four feature groups (I/L/R/T) are gated for release (§12.6, matrix " +
        "I18/L31/R27/T30): release only lists known groups, debug is a superset, rollback keeps " +
        "schema/data (no destructive-migration fallback), and no placeholder/debug entry tokens in the " +
        "release entry sources."
    doLast {
        val problems = mutableListOf<String>()
        val buildText = project.file("build.gradle.kts").readText()
        val known = setOf("INTAKE", "LIBRARY", "READER", "TRANSFER")

        fun stripComments(text: String): String = text
            .replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("//[^\\n]*"), "")

        // Brace-balanced extraction of a buildType block (skips string literals + // line comments) so the
        // window is not a fixed char count. Robust to comment/shape changes.
        fun blockOf(text: String, marker: String): String {
            val start = text.indexOf(marker)
            if (start < 0) return ""
            val open = text.indexOf('{', start)
            if (open < 0) return ""
            var depth = 0
            var i = open
            val sb = StringBuilder()
            while (i < text.length) {
                val c = text[i]
                if (c == '"') {
                    sb.append(c)
                    i++
                    while (i < text.length) {
                        val d = text[i]
                        sb.append(d)
                        if (d == '"' && text[i - 1] != '\\') { i++; break }
                        i++
                    }
                    continue
                }
                if (c == '/' && i + 1 < text.length && text[i + 1] == '/') {
                    while (i < text.length && text[i] != '\n') { sb.append(text[i]); i++ }
                    continue
                }
                if (c == '{') depth++
                if (c == '}') {
                    depth--
                    sb.append(c)
                    i++
                    if (depth == 0) break
                    continue
                }
                sb.append(c)
                i++
            }
            return sb.toString()
        }

        // Raw CSV from the buildConfigField value: keep letters + commas only (drops quotes/backslashes,
        // `String`, parentheses), then normalize (trim + uppercase) and compare to [known]. An unknown token
        // is NOT silently dropped — the caller fails on it.
        fun releasedTokens(buildType: String): Set<String> {
            val blk = stripComments(blockOf(buildText, "$buildType {"))
            val line = blk.lineSequence().firstOrNull { it.contains("RELEASED_FEATURE_GROUPS") } ?: return emptySet()
            val raw = line.substringAfter("RELEASED_FEATURE_GROUPS").filter { it.isLetter() || it == ',' }
            return raw.split(",").map { it.trim().uppercase() }.filter { it.isNotEmpty() }.toSet()
        }

        val release = releasedTokens("release")
        val debug = releasedTokens("debug")
        if (release.isEmpty()) problems += "release RELEASED_FEATURE_GROUPS is empty"
        val unknown = release - known
        if (unknown.isNotEmpty()) problems += "release releases unknown group tokens: $unknown (known=$known)"
        if (!debug.containsAll(release)) problems += "debug groups $debug must be a superset of release $release"

        // Rollback keeps schema + user data: no destructive-migration fallback anywhere in main (comments
        // stripped first so a mention in a comment never false-positives).
        val mainSrc = project.file("src/main/java")
        mainSrc.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { f ->
            if (stripComments(f.readText()).contains("fallbackToDestructiveMigration")) {
                problems += "destructive-migration fallback in ${f.path} — rollback must preserve schema/data"
            }
        }

        // No placeholder / debug entry tokens across the four groups' entry sources (comments stripped).
        val entrySources = listOf(
            "src/main/java/com/dunodoge/flowpage/feature/shell/FlowPageApp.kt",
            "src/main/java/com/dunodoge/flowpage/feature/shell/FeatureDependencies.kt",
            "src/main/java/com/dunodoge/flowpage/feature/shell/FeatureGroup.kt",
            "src/main/java/com/dunodoge/flowpage/app/AppContainer.kt",
            "src/main/java/com/dunodoge/flowpage/app/MainActivity.kt",
            "src/main/java/com/dunodoge/flowpage/feature/intake/IntakeScreen.kt",
            "src/main/java/com/dunodoge/flowpage/feature/collection/CollectionScreen.kt",
            "src/main/java/com/dunodoge/flowpage/feature/reader/ReaderScreen.kt",
            "src/main/java/com/dunodoge/flowpage/feature/settings/SettingsScreen.kt",
            "src/main/java/com/dunodoge/flowpage/feature/transfer/ImportScreen.kt",
            "src/main/java/com/dunodoge/flowpage/feature/transfer/ExportScreen.kt",
        )
        val placeholderTokens = listOf(
            "coming soon", "敬请期待", "占位", "PLACEHOLDER", "TODO(", "not implemented", "未实现",
        )
        entrySources.forEach { rel ->
            val f = project.file(rel)
            if (!f.exists()) return@forEach
            val code = stripComments(f.readText())
            placeholderTokens.forEach { tok ->
                if (code.contains(tok, ignoreCase = true)) problems += "placeholder token '$tok' in $rel"
            }
        }

        if (problems.isNotEmpty()) {
            throw GradleException("verifyReleaseFeatureGating FAILED:\n - " + problems.joinToString("\n - "))
        }
        println(
            "verifyReleaseFeatureGating PASSED — release=$release (debug superset=$debug), " +
                "no destructive fallback, no placeholder tokens.",
        )
    }
}

tasks.register("verifyReleaseCompliance") {
    group = "verification"
    description = "Aggregate release compliance gate: licenses (15.2), signing (15.3), sensitive " +
        "diagnostics + backup rules (15.4), no debug artifacts in the release APK (15.1), and the " +
        "four-group release feature gating (§12.6)."
    dependsOn(
        "verifyDependencyLicenses",
        "verifyReleaseSigning",
        "verifyNoSensitiveDiagnostics",
        "verifyReleaseNoDebugArtifacts",
        "verifyReleaseFeatureGating",
    )
}