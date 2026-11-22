// Modified by Leonardo Merza, 2026. See NOTICE.
import com.android.apksig.ApkVerifier
import java.io.StringReader
import java.nio.file.Files
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.Certificate
import java.security.cert.X509Certificate
import java.time.Instant
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.roborazzi)
}

// ─── Version and release key ───────────────────────────────────────────────────────────────────────────────────────
// The version code is the build's minute since 2026-01-01 00:00 UTC, so every build gets a higher one. It is read
// through a ValueSource: with the configuration cache on, Gradle asks it again on every build and configures anew
// when its answer has changed.
abstract class HypernovaBuildMinuteSource : ValueSource<Int, ValueSourceParameters.None> {
    override fun obtain(): Int {
        val since = Instant.parse("2026-01-01T00:00:00Z").epochSecond / 60
        return (Math.floorDiv(System.currentTimeMillis(), 60_000L) - since).toInt()
    }
}

val buildMinute: Int = providers.of(HypernovaBuildMinuteSource::class.java) {}.get()

// The version name: -PappVersion (what a release build passes), else what git says of the checkout (a tag v1.2.3,
// maybe with commits after it and -dirty), else 0.0.0-dev.
val appVersion: String = run {
    val given = providers.gradleProperty("appVersion").orNull?.trim().orEmpty()
    if (given.isNotEmpty()) return@run given
    // A process that can't start fails its value source, which the configuration cache counts as a problem even when
    // caught: so git is run only when PATH has one.
    val gitOnPath = providers.environmentVariable("PATH").orNull.orEmpty().split(File.pathSeparator)
        .filter { it.isNotEmpty() }
        .any { dir -> listOf("git", "git.exe").any { File(dir, it).let { f -> f.isFile && f.canExecute() } } }
    val described = if (!gitOnPath) null else try {
        providers.exec {
            commandLine("git", "describe", "--tags", "--match", "v[0-9]*.[0-9]*.[0-9]*", "--dirty")
            isIgnoreExitValue = true
        }.standardOutput.asText.get()
    } catch (e: Exception) {
        null // no git, or it couldn't run: no answer
    }
    described?.trim()?.removePrefix("v")
        ?.takeIf { Regex("[0-9]+\\.[0-9]+\\.[0-9]+[A-Za-z0-9_.+-]*").matches(it) }
        ?: "0.0.0-dev"
}

// The release key is described by a properties file: $HYPERNOVA_KEYSTORE_PROPS, else
// ~/.hypernova-signing/keystore.properties. No such file, no release key (see docs/RELEASING.md).
// The file is read through a ValueSource so that the configuration cache notices when it appears, goes or changes.
abstract class HypernovaKeyPropertiesSource : ValueSource<String, HypernovaKeyPropertiesSource.Parameters> {
    interface Parameters : ValueSourceParameters {
        val path: Property<String>
    }

    override fun obtain(): String? {
        val file = File(parameters.path.get())
        // Read as bytes in ISO 8859-1, which is what Properties.load(InputStream) does.
        return if (file.isFile) String(file.readBytes(), Charsets.ISO_8859_1) else null
    }
}

class HypernovaReleaseKey(
    val propertiesFile: File,
    val storeFile: File?,
    val storePassword: String?,
    val keyAlias: String?,
    val keyPassword: String?,
) {
    /** The required properties that are missing or blank. */
    val missing: List<String>
        get() = listOfNotNull(
            "storeFile".takeIf { storeFile == null },
            "storePassword".takeIf { storePassword == null },
            "keyAlias".takeIf { keyAlias == null },
            "keyPassword".takeIf { keyPassword == null },
        )
}

val releaseKeyPropertiesFile: File = run {
    val named = providers.environmentVariable("HYPERNOVA_KEYSTORE_PROPS").orNull?.takeIf { it.isNotBlank() }
    when {
        named == null -> File(providers.systemProperty("user.home").get(), ".hypernova-signing/keystore.properties")
        File(named).isAbsolute -> File(named)
        else -> rootProject.layout.projectDirectory.asFile.resolve(named) // a relative one: from the root project
    }.absoluteFile
}

/** The release key, or null when there's no properties file. Its values are trimmed; blank ones are null. */
val releaseKey: HypernovaReleaseKey? = providers.of(HypernovaKeyPropertiesSource::class.java) {
    parameters.path.set(releaseKeyPropertiesFile.path)
}.orNull?.let { text ->
    val properties = Properties().apply { load(StringReader(text)) }
    fun value(name: String) = properties.getProperty(name)?.trim()?.takeIf { it.isNotEmpty() }
    HypernovaReleaseKey(
        propertiesFile = releaseKeyPropertiesFile,
        storeFile = value("storeFile")?.let { path ->
            File(path).takeIf { it.isAbsolute } ?: releaseKeyPropertiesFile.parentFile.resolve(path)
        },
        storePassword = value("storePassword"),
        keyAlias = value("keyAlias"),
        keyPassword = value("keyPassword"),
    )
}

android {
    namespace = "com.prudnikweb.hypernova"
    // Compiled against API 37 because Compose 1.12 and Haze 2 require it; the app still targets 36 and runs from 29.
    compileSdk = 37

    defaultConfig {
        applicationId = "com.prudnikweb.hypernova"
        minSdk = 29
        targetSdk = 36
        versionCode = buildMinute
        versionName = appVersion
    }

signingConfigs {
    // The release key, when there is one (see top of file). Each of its properties is required: a release signed
    // with anything but the one key could never update the app.
    releaseKey?.let { key ->
        if (key.missing.isNotEmpty()) {
            throw GradleException(
                "The release key's properties file ${key.propertiesFile} lacks " +
                    key.missing.joinToString(", ") { "'$it'" } + " (missing or blank). " +
                    "It needs storeFile, storePassword, keyAlias and keyPassword: see docs/RELEASING.md."
            )
        }
        create("release") {
            storeFile = key.storeFile
            storePassword = key.storePassword
            keyAlias = key.keyAlias
            keyPassword = key.keyPassword
            enableV1Signing = false // the app's minimum Android version doesn't need the JAR signature
            enableV2Signing = true
            enableV3Signing = true // the scheme that can rotate the key later
        }
    }
}

    buildTypes {
        release {
            // Not debuggable, so run-as fails and adb cannot read the pairing's tokens; no Compose tooling is included.
            // R8 shrinks and renames the code using proguard-rules.pro; the mapping file ships with each release.
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
// The release key when there is one; otherwise the debug key, so a contributor's release build still installs
// (packageRelease warns, and distRelease refuses such an APK).
signingConfig = signingConfigs.getByName(if (releaseKey != null) "release" else "debug")
        }
        // A build to try before a release: an app of its own beside the released one, so neither replaces the other.
        create("preview") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".preview"
            versionNameSuffix = "-preview"
            isDebuggable = false
            matchingFallbacks += listOf("debug")
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // The protocol's contract fixtures, shared with the daemon's tests (docs/PROTOCOL.md, "Contract
    // fixtures"): on the unit tests' classpath as fixtures/*.json, so a changed fixture runs them again.
    sourceSets.getByName("test").resources.directories += "../../protocol"
    // The real hub against a fake daemon (shared/src/hubTest): here on Robolectric, so Android's side of
    // every seam is in them; in :shared off Android.
    sourceSets.getByName("test").kotlin.directories += "../shared/src/hubTest/kotlin"
    // Robolectric tests read the app's own resources (LiveHub's words in data/live; strings and fonts in ui/screens).
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(project(":sharedui"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigationevent.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.animation)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.haze)
    implementation(libs.haze.blur)
    // OkHttp makes the REST calls and holds the live WebSocket to the server's daemon.
    // JSON is parsed with the platform's own org.json rather than a library.
    implementation(libs.okhttp)
    // Scan (ui/onboarding/Scan.kt): the camera, and the QR code's decoder.
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.zxing.core)
    debugImplementation(libs.androidx.compose.ui.tooling)
    // JVM unit tests under app/src/test; run them with ./gradlew :app:testDebugUnitTest.
    testImplementation(libs.junit)
    testImplementation(kotlin("test-junit"))
    testImplementation(libs.org.json)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.okhttp.tls)
    // Screen tests on the JVM (app/src/test/.../ui/screens): Compose under Robolectric, and Roborazzi's
    // screenshots of them (baselines in app/src/test/snapshots; `verifyRoborazziDebug` compares,
    // `recordRoborazziDebug` writes them again).
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.roborazzi)
    // The empty activity createComposeRule launches, in the debug manifest only.
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

roborazzi {
    outputDir.set(file("src/test/snapshots"))
}

// ─── Handing the APKs out: dist, checkReleaseKey, distRelease ──────────────────────────────────────────────────────
// Every task action below uses only values captured while configuring (strings, files, providers), as the
// configuration cache needs.
run {
    val hasReleaseKey = releaseKey != null
    val keyPropertiesPath = releaseKeyPropertiesFile.path
    // The version note the server and the release workflow read.
    val versionNote = "{\"versionCode\": $buildMinute, \"versionName\": \"$appVersion\"}\n"
    // The folder beside the root project's.
    val distDir = rootProject.layout.projectDirectory.asFile.absoluteFile.normalize().resolveSibling("dist")
    val buildDir = layout.buildDirectory

    // Without the release key a release build is signed with the debug key: packageRelease says so first thing.
    tasks.named { it.startsWith("package") && it.contains("Release") }.configureEach {
        if (name == "packageRelease" && !hasReleaseKey) {
            val warning = "\nNo release key at $keyPropertiesPath (the environment variable HYPERNOVA_KEYSTORE_PROPS " +
                "names another properties file), so this release APK is signed with the DEBUG key.\nThat's fine for " +
                "testing, but never hand it out: distRelease refuses it. See docs/RELEASING.md.\n"
            doFirst { logger.warn(warning) }
        }
    }

    tasks.register("dist") {
        group = "distribution"
        description = "Copies the debug APK and its version note to the dist folder beside the project, for a local server."
        dependsOn("assembleDebug")
        val apk = buildDir.file("outputs/apk/debug/app-debug.apk")
        val outApk = distDir.resolve("hypernova-debug.apk")
        val outNote = distDir.resolve("hypernova-debug.json")
        val note = versionNote
        inputs.file(apk)
        inputs.property("versionNote", note)
        outputs.files(outApk, outNote)
        outputs.upToDateWhen { false } // cheap, and what's in dist must be this build's
        doLast {
            outApk.parentFile.mkdirs()
            apk.get().asFile.copyTo(outApk, overwrite = true)
            outNote.writeText(note, Charsets.UTF_8)
        }
    }

    val checkReleaseKey = tasks.register("checkReleaseKey") {
        group = "distribution"
        description = "Fails when there's no release key, before a release build starts."
        val has = hasReleaseKey
        val path = keyPropertiesPath
        doLast {
            if (!has) {
                throw GradleException(
                    "No release key at $path (HYPERNOVA_KEYSTORE_PROPS can name another properties file). " +
                        "distRelease needs the release key and never publishes a debug-signed APK: the first " +
                        "public key is the only one that can ever update the app. See docs/RELEASING.md."
                )
            }
        }
    }
    // A missing key fails at once, not after the long release build.
    tasks.named { it == "preReleaseBuild" }.configureEach { mustRunAfter(checkReleaseKey) }

    tasks.register("distRelease") {
        group = "distribution"
        description = "Checks the release APK's signature, then copies it, its version note and its mapping to dist."
        dependsOn(checkReleaseKey, "assembleRelease")
        val apkFile = buildDir.file("outputs/apk/release/app-release.apk")
        val mappingFile = buildDir.file("outputs/mapping/release/mapping.txt")
        val outApk = distDir.resolve("hypernova.apk")
        val outNote = distDir.resolve("hypernova.json")
        val outMapping = distDir.resolve("hypernova-mapping.txt")
        val note = versionNote
        val path = keyPropertiesPath
        val storeFile = releaseKey?.storeFile
        val storePassword = releaseKey?.storePassword
        val keyAlias = releaseKey?.keyAlias
        inputs.files(apkFile, mappingFile)
        inputs.property("versionNote", note)
        outputs.files(outApk, outNote, outMapping)
        outputs.upToDateWhen { false } // the checks below run on every release
        doLast {
            val apk = apkFile.get().asFile
            fun refuse(why: String): Nothing {
                // Gradle makes the folder of the declared outputs before the task runs: leave no empty one behind.
                if (distDir.isDirectory && !Files.isSymbolicLink(distDir.toPath()) &&
                    distDir.list()?.isEmpty() == true
                ) {
                    distDir.delete()
                }
                throw GradleException("distRelease refuses $apk: $why")
            }
            fun fingerprint(certificate: Certificate) =
                MessageDigest.getInstance("SHA-256").digest(certificate.encoded).joinToString(":") { "%02X".format(it) }

            // 1. It verifies, checked as for Android 7.0 (platform 24) and up, so the v2 block is checked as well.
            val result = try {
                ApkVerifier.Builder(apk).setMinCheckedPlatformVersion(24).build().verify()
            } catch (e: Exception) {
                refuse("it can't be checked as an APK: $e")
            }
            if (!result.isVerified) {
                refuse("it doesn't verify as a signed APK (checked for Android 7.0, platform 24, and up): " +
                    result.allErrors.joinToString("; ").ifEmpty { "no errors given" })
            }
            // 2. Both the v2 and the v3 scheme.
            val v2 = result.isVerifiedUsingV2Scheme
            val v3 = result.isVerifiedUsingV3Scheme
            if (!v2 || !v3) {
                fun yesNo(b: Boolean) = if (b) "yes" else "no"
                refuse("it must be signed with both APK Signature Scheme v2 and v3, but it has v2: ${yesNo(v2)}, v3: ${yesNo(v3)}")
            }
            // 3. Exactly one signer.
            val certificates: List<X509Certificate> = result.signerCertificates
            if (certificates.size != 1) {
                refuse("it must have exactly one signer certificate, but it has ${certificates.size}")
            }
            val certificate = certificates.single()
            // 4. Not Android's debug key.
            val subject = certificate.subjectX500Principal.name
            if (subject.contains("CN=Android Debug")) {
                refuse("it is signed with Android's debug key (certificate subject $subject)")
            }
            // 5. The release key's certificate.
            if (storeFile == null || storePassword == null || keyAlias == null) {
                refuse("there's no release key at $path to compare its certificate with (see docs/RELEASING.md)")
            }
            val keyStore = try {
                KeyStore.getInstance("PKCS12").apply {
                    storeFile.inputStream().use { load(it, storePassword.toCharArray()) }
                }
            } catch (e: Exception) {
                refuse("the release keystore $storeFile can't be opened: $e")
            }
            val releaseCertificate = keyStore.getCertificate(keyAlias)
                ?: refuse("the release keystore $storeFile has no certificate under the alias '$keyAlias'")
            val apkFingerprint = fingerprint(certificate)
            val releaseFingerprint = fingerprint(releaseCertificate)
            if (apkFingerprint != releaseFingerprint) {
                refuse("it is not signed with the release key: its certificate's SHA-256 is $apkFingerprint, " +
                    "the release key's ('$keyAlias' in $storeFile) is $releaseFingerprint")
            }

            // All good: hand it out.
            outApk.parentFile.mkdirs()
            apk.copyTo(outApk, overwrite = true)
            outNote.writeText(note, Charsets.UTF_8)
            mappingFile.get().asFile.copyTo(outMapping, overwrite = true)
            logger.lifecycle(
                "distRelease: ${outApk.path} (${outApk.length() / 1024} KB) ${note.removeSuffix("\n")} " +
                    "certificate SHA-256 $apkFingerprint"
            )
        }
    }
}

// :shared and :sharedui are this app's own code in other modules, built with it: their classes count as the app's for
// the compiler, so a nullable property checked on one line is still known non-null on the next
// (Kotlin refuses that smart cast across modules unless they're friends).
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    val own = listOf(project(":shared"), project(":sharedui")).map { it.layout.buildDirectory.get().asFile }
    friendPaths.from(libraries.filter { f -> own.any { f.startsWith(it) } })
}

/**
 * This app's runtime classpath, debug and release, one module to a line in classpath-debug.txt and classpath-release.txt.
 * A shared UI library's version moves the phone too (docs/PLATFORMS.md, "The rules' checks"), so a change here is a choice:
 * `:app:checkRuntimeClasspath` fails on any other, and `:app:writeRuntimeClasspath` makes the lists for the same commit.
 * From the dependency graph and not the artifacts, as JetBrains' pointers have no jar or aar to show up by.
 */
@UntrackedTask(because = "Its files are checked in, and it has to read them every time.")
abstract class RuntimeClasspath : DefaultTask() {
    @get:Input abstract val debug: Property<ResolvedComponentResult>
    @get:Input abstract val release: Property<ResolvedComponentResult>
    @get:Input abstract val write: Property<Boolean>
    @get:Internal abstract val folder: DirectoryProperty

    private fun modules(root: ResolvedComponentResult): List<String> {
        val seen = linkedSetOf(root)
        val queue = ArrayDeque(listOf(root))
        while (queue.isNotEmpty()) {
            for (edge in queue.removeFirst().dependencies) {
                val next = (edge as? ResolvedDependencyResult)?.selected ?: continue
                if (seen.add(next)) queue.add(next)
            }
        }
        return (seen - root).map { it.id.displayName }.sorted()
    }

    @TaskAction fun run() {
        val problems = mutableListOf<String>()
        for ((variant, root) in listOf("debug" to debug.get(), "release" to release.get())) {
            val file = folder.file("classpath-$variant.txt").get().asFile
            val now = modules(root)
            if (write.get()) {
                file.writeText(now.joinToString("\n", postfix = "\n"))
                logger.lifecycle("${file.name}: ${now.size} modules")
                continue
            }
            val kept = if (file.isFile) file.readLines().filter { it.isNotBlank() } else emptyList()
            val gone = (kept - now.toSet()).map { "  - $it" }
            val new = (now - kept.toSet()).map { "  + $it" }
            if (gone.isNotEmpty() || new.isNotEmpty()) problems += "${file.name} differs from the build:\n" + (gone + new).joinToString("\n")
        }
        if (problems.isNotEmpty()) throw GradleException(
            problems.joinToString("\n") + "\n:app's runtime classpath changed. If that's a choice, run :app:writeRuntimeClasspath, commit " +
                "the lists with the change, and say why in the commit. If it isn't, undo the dependency change.",
        )
    }
}
listOf("check" to false, "write" to true).forEach { (verb, writes) ->
    tasks.register<RuntimeClasspath>("${verb}RuntimeClasspath") {
        debug.set(configurations.named("debugRuntimeClasspath").flatMap { it.incoming.resolutionResult.rootComponent })
        release.set(configurations.named("releaseRuntimeClasspath").flatMap { it.incoming.resolutionResult.rootComponent })
        write.set(writes)
        folder.set(layout.projectDirectory)
    }
}
