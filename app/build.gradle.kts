import com.android.build.api.artifact.SingleArtifact
import java.security.MessageDigest
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val prootScript = rootProject.file("scripts/fetch-proot.sh")
val ghosttyScript = rootProject.file("scripts/fetch-ghostty-vt.sh")
val sherpaScript = rootProject.file("scripts/fetch-sherpa.sh")
val sherpaAar = file("libs/sherpa-onnx.aar")
val nodeScript = rootProject.file("scripts/fetch-node.sh")
val nodeJar = file("libs/assistant-node.jar")
val uploadKey =
    rootProject.file("keystore.properties").takeIf { it.exists() }
        ?.let { f -> Properties().apply { f.inputStream().use(::load) } }

android {
    namespace = "dev.omalauncher"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    ndkVersion = shellValue(prootScript, "NDK_VERSION")

    defaultConfig {
        applicationId = "dev.omalauncher"
        versionCode = 62
        versionName = "2.3.0"
        minSdk = 29
        targetSdk = 37
        ndk { abiFilters += "arm64-v8a" }
        val releasesRepo = providers.gradleProperty("releasesRepo").getOrElse("SimonSchubert/omalauncher")
        require(Regex("""[\w.-]+/[\w.-]+""").matches(releasesRepo)) { "releasesRepo is owner/name, like SimonSchubert/omalauncher" }
        buildConfigField("String", "RELEASES_REPO", "\"$releasesRepo\"")
    }

    buildFeatures { buildConfig = true }

    // Play's in-app updates library is closed source; F-Droid builds the foss flavor, without it.
    flavorDimensions += "store"
    productFlavors {
        create("foss") {
            dimension = "store"
            isDefault = true
        }
        create("play") { dimension = "store" }
    }

    externalNativeBuild {
        cmake { path = file("src/main/cpp/CMakeLists.txt") }
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    packaging {
        jniLibs {
            // Android extracts libraries to nativeLibraryDir only this way, and proot is exec'd from there.
            useLegacyPackaging = true
            keepDebugSymbols += listOf("**/libproot.so", "**/libproot-loader.so")
        }
    }

    // Play's language splits would carry only the phone's language; settings can pick another (AppLanguage).
    bundle { language { enableSplit = false } }

    // Android's Log and friends are no-ops in JVM tests instead of throwing.
    testOptions { unitTests.isReturnDefaultValues = true }

    signingConfigs {
        create("release") {
            uploadKey?.let {
                storeFile = rootProject.file(it.getProperty("storeFile"))
                storePassword = it.getProperty("storePassword")
                keyAlias = it.getProperty("keyAlias")
                keyPassword = it.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        // en-XA and ar-XB: text that stays plain English or left-to-right there isn't in res/ yet.
        debug {
            isPseudoLocalesEnabled = true
            if (uploadKey?.getProperty("signDebug") == "true") {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName(if (uploadKey != null) "release" else "debug")
        }
    }
}

composeCompiler { stabilityConfigurationFiles.add(layout.projectDirectory.file("compose-stability.conf")) }

tasks.withType<Test>().configureEach {
    inputs.dir("src/main")
    inputs.dir("src/foss")
    inputs.dir(rootProject.file("owl/src"))
    inputs.dir(rootProject.file("scripts"))
    inputs.dir(rootProject.file("patches"))
    inputs.files(rootProject.file("build.gradle.kts"), rootProject.file("settings.gradle.kts"), rootProject.file("owl/build.gradle.kts"))
    inputs.files(rootProject.fileTree("store") { include("**/*.py") })
}

tasks.matching { it.name.matches(Regex("pre\\w*(Debug|Release)Build")) }.configureEach {
    val release = name.endsWith("ReleaseBuild")
    val root = rootProject.projectDir
    val libs = file("src/main/jniLibs/arm64-v8a")
    val ghostty = file("src/main/cpp/ghostty-vt")
    val aar = sherpaAar
    val scripts = listOf(prootScript, ghosttyScript, sherpaScript, nodeScript)
    val prootSources =
        listOf(prootScript) + fileTree(rootProject.file("patches/proot")).files.filter { !it.name.startsWith(".") }.sortedBy { it.relativeTo(root).invariantSeparatorsPath }
    inputs.files(scripts + prootSources)
    val node = File(libs, "libassistant_phone.so")
    val jar = nodeJar
    doFirst {
        NativeLibraries.check(release, libs, prootSources, ghostty, scripts[1], aar, scripts[2])
        NativeLibraries.checkNode(node, jar, scripts[3])
    }
}

fun shellValue(
    script: File,
    name: String,
) = script.readLines().first { it.startsWith("$name=") }.substringAfter('=')

object NativeLibraries {
    fun check(
        release: Boolean,
        libs: File,
        prootSources: List<File>,
        ghostty: File,
        ghosttyScript: File,
        aar: File,
        sherpaScript: File,
    ) {
        val proot = File(libs, "libproot.so")
        check(proot.exists() || !release) { "$proot is missing; run scripts/fetch-proot.sh" }
        if (proot.exists()) {
            check(stamp(File(libs, ".source")) == sha256(prootSources)) { "$libs was built from an older patches/proot or script; run scripts/fetch-proot.sh" }
            val pinned = prootSources.first().readLines().first { it.startsWith("PROOT=") }.substringAfter('=')
            check("\u0000$pinned\u0000" in proot.readBytes().toString(Charsets.ISO_8859_1)) { "$proot is not proot $pinned; run scripts/fetch-proot.sh" }
        }
        val built = stamp(File(ghostty, ".source"))
        check(built == null || built == sha256(listOf(ghosttyScript))) { "$ghostty was built by an older script; run scripts/fetch-ghostty-vt.sh" }
        check(aar.isFile) { "$aar is missing; run scripts/fetch-sherpa.sh" }
        check(stamp(File(aar.path + ".source")) == sha256(listOf(sherpaScript))) { "$aar was built by an older script; run scripts/fetch-sherpa.sh" }
    }

    fun checkNode(
        library: File,
        jar: File,
        script: File,
    ) {
        check(library.isFile == jar.isFile) { "$library and $jar come together; run scripts/fetch-node.sh" }
        check(!jar.isFile || stamp(File(jar.path + ".source")) == sha256(listOf(script))) { "$jar was built by an older script; run scripts/fetch-node.sh" }
    }

    private fun stamp(file: File) = file.takeIf { it.isFile }?.readText()?.trim()

    private fun sha256(files: List<File>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        files.forEach { digest.update(it.readBytes()) }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

abstract class CheckPlayPermissions : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val manifest: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val allowed: RegularFileProperty

    @get:OutputFile
    abstract val checked: RegularFileProperty

    @TaskAction
    fun check() {
        val declared =
            Regex("""<uses-permission(?:-sdk-23)?\s[^>]*?android:name="([^"]+)"""")
                .findAll(manifest.get().asFile.readText()).map { it.groupValues[1] }.toSortedSet()
        val listed = allowed.get().asFile.readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.toSortedSet()
        val added = declared - listed
        val gone = listed - declared
        check(added.isEmpty()) {
            "The play build asks for ${added.joinToString()}, which app/play-permissions.txt doesn't list. A permission Play " +
                "restricts goes in app/src/foss/AndroidManifest.xml, and the code checks context.declares(...) before using it. " +
                "Add it to play-permissions.txt only when Play allows it for this app."
        }
        check(gone.isEmpty()) { "The play build no longer asks for ${gone.joinToString()}: remove it from app/play-permissions.txt" }
        checked.get().asFile.writeText(declared.joinToString("\n", postfix = "\n"))
    }
}

val versionSuffix = providers.gradleProperty("versionSuffix").map { suffix ->
    require(Regex("""[a-z]+\.[1-9]\d?""").matches(suffix)) { "versionSuffix is a name, a dot and a revision from 1 to 99, like mix.2" }
    suffix
}

val buildStamp = providers.gradleProperty("buildStamp").map { stamp ->
    require(Regex("""[0-9a-f]{7}(\.[0-9a-f]{4})?""").matches(stamp)) { "buildStamp is a commit and, for a changed tree, a hash of the change, like 1a2b3c4.9f3e" }
    stamp
}

abstract class WidgetDigests : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val assets: DirectoryProperty

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun generate() {
        val root = assets.get().asFile
        val files = listOf("widgets", "widget-modules").flatMap { folder ->
            root.resolve(folder).walkTopDown().filter { it.isFile }.toList()
        }
        val digest = MessageDigest.getInstance("SHA-256")
        val target = output.file("widget-digests.txt").get().asFile
        target.parentFile.mkdirs()
        target.bufferedWriter().use { out ->
            for (file in files.sortedBy { it.relativeTo(root).invariantSeparatorsPath }) {
                val hash = digest.digest(file.readBytes()).joinToString("") { "%02x".format(it) }
                out.appendLine("$hash ${file.relativeTo(root).invariantSeparatorsPath}")
            }
        }
    }
}

androidComponents {
    onVariants { variant ->
        val digests = tasks.register<WidgetDigests>("generate${variant.name.replaceFirstChar(Char::uppercase)}WidgetDigests") {
            assets.set(layout.projectDirectory.dir("src/main/assets"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(digests, WidgetDigests::output)
        variant.outputs.forEach { output ->
            versionSuffix.orNull?.let { suffix ->
                output.versionName.set("${output.versionName.get()}-$suffix")
                output.versionCode.set(output.versionCode.get()!! * 100 + suffix.substringAfter('.').toInt())
            }
            buildStamp.orNull?.let { stamp -> output.versionName.set("${output.versionName.get()}+$stamp") }
        }
    }
    onVariants(selector().withFlavor("store" to "play")) { variant ->
        val name = variant.name.replaceFirstChar(Char::uppercase)
        val checkPermissions =
            tasks.register<CheckPlayPermissions>("check${name}Permissions") {
                manifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
                allowed.set(layout.projectDirectory.file("play-permissions.txt"))
                checked.set(layout.buildDirectory.file("intermediates/play-permissions/${variant.name}.txt"))
            }
        tasks.matching { it.name in setOf("assemble$name", "bundle$name", "lint$name") }.configureEach { dependsOn(checkPermissions) }
    }
}

dependencies {
    implementation(project(":owl"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigationevent)
    implementation(libs.compose.runtime)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.commons.compress)
    implementation(libs.androidsvg)
    implementation(files(sherpaAar))
    implementation(fileTree(nodeJar.parentFile) { include(nodeJar.name) })
    implementation(libs.zxing.core)
    "playImplementation"(libs.play.app.update)
    // Play's library brings fragment 1.0.0, too old for registerForActivityResult.
    "playImplementation"(libs.androidx.fragment)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    // android.jar only has stubs of org.json.
    testImplementation(libs.org.json)
}
