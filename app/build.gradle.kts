import java.util.zip.ZipInputStream
import java.security.MessageDigest
import java.util.Properties
import org.gradle.maven.MavenModule
import org.gradle.maven.MavenPomArtifact
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedArtifactResult
import javax.xml.parsers.DocumentBuilderFactory
import com.android.build.api.artifact.SingleArtifact

plugins {
    id("com.android.application")
}

val alphaCandidate = providers.gradleProperty("cortoAlpha").map {
    require(it == "true" || it == "false") { "cortoAlpha must be true or false." }
    it.toBoolean()
}.getOrElse(false)
val playRelease = providers.gradleProperty("cortoPlayRelease").map {
    require(it == "true" || it == "false") { "cortoPlayRelease must be true or false." }
    it.toBoolean()
}.getOrElse(false)
require(!(alphaCandidate && playRelease)) { "Choose cortoAlpha or cortoPlayRelease, not both." }
val signingNames = listOf("CORTO_STORE_FILE", "CORTO_STORE_PASSWORD", "CORTO_KEY_ALIAS", "CORTO_KEY_PASSWORD")
val signingValues = signingNames.associateWith { providers.environmentVariable(it).orNull }
val signRelease = (alphaCandidate || playRelease) && signingValues.values.any { it != null }
require(!playRelease || signRelease) { "A Play release requires an external upload key; use tools/Build-CortoPlayRelease.ps1." }
if (signRelease) {
    require(signingValues.values.all { !it.isNullOrBlank() }) {
        "Release signing requires all four CORTO_* signing environment variables. Do not put credentials in the repository."
    }
    val key = file(requireNotNull(signingValues["CORTO_STORE_FILE"])).canonicalFile
    require(key.isFile && !key.toPath().startsWith(rootDir.canonicalFile.toPath())) {
        "CORTO_STORE_FILE must identify an existing keystore outside this repository."
    }
}

android {
    namespace = "org.libreframe.app"
    compileSdk = 37
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "org.libreframe.app"
        minSdk = 29
        targetSdk = 36
        versionCode = if (playRelease) 6 else if (alphaCandidate) 2 else 1
        versionName = if (playRelease) "0.2.3" else if (alphaCandidate) "0.2.0-alpha01" else "0.1.0"
        testInstrumentationRunner = "org.libreframe.app.RecoveryQualificationRunner"
    }
    if (signRelease) {
        signingConfigs.create("externalRelease") {
            storeFile = file(requireNotNull(signingValues["CORTO_STORE_FILE"]))
            storePassword = signingValues["CORTO_STORE_PASSWORD"]
            keyAlias = signingValues["CORTO_KEY_ALIAS"]
            keyPassword = signingValues["CORTO_KEY_PASSWORD"]
        }
        buildTypes.getByName("release").signingConfig = signingConfigs.getByName("externalRelease")
    }
    buildTypes.getByName("release") {
        isMinifyEnabled = true
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-studio-only.pro")
    }
}

abstract class RuntimeNoticeTask : DefaultTask() {
    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty
}

val noticeAssets = layout.buildDirectory.dir("generated/runtimeNotices")
// Notices cover published (Maven) components only. Project modules such as the Corto Studio feature have no POM and
// expose several AGP variants that cannot be resolved as raw artifacts; their own sources fall under the repository LICENSE.
val runtime = providers.provider {
    configurations.getByName("releaseRuntimeClasspath").incoming.artifactView {
        componentFilter { it is ModuleComponentIdentifier }
    }
}
val generateRuntimeNotices = tasks.register<RuntimeNoticeTask>("generateRuntimeNotices") {
    outputDirectory.set(noticeAssets)
    inputs.files(runtime.map { it.files })
    inputs.file(rootProject.file("LICENSE"))
    outputs.dir(noticeAssets)
    doLast {
        val artifacts = runtime.get().artifacts.artifacts.sortedBy { it.id.componentIdentifier.displayName }
        val components = artifacts.map { it.id.componentIdentifier }.distinct()
        val poms = dependencies.createArtifactResolutionQuery().forComponents(components)
            .withArtifacts(MavenModule::class.java, MavenPomArtifact::class.java).execute()
        val factory = DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        fun declaredLicenses(file: File, depth: Int = 0): List<String> {
            check(depth < 8) { "Runtime POM license inheritance is too deep." }
            val document = factory.newDocumentBuilder().parse(file)
            val licenses = document.getElementsByTagName("license")
            if (licenses.length > 0) {
                return (0 until licenses.length).map { licenses.item(it).textContent.trim().replace(Regex("\\s+"), " ") }
            }
            val parent = document.getElementsByTagName("parent").item(0)
                ?: error("No runtime license declared in ${file.name}; review before bundling.")
            val fields = (0 until parent.childNodes.length).map { parent.childNodes.item(it) }
            fun value(name: String) = fields.single { it.nodeName == name }.textContent.trim()
            val inherited = dependencies.createArtifactResolutionQuery()
                .forModule(value("groupId"), value("artifactId"), value("version"))
                .withArtifacts(MavenModule::class.java, MavenPomArtifact::class.java).execute()
                .resolvedComponents.single().getArtifacts(MavenPomArtifact::class.java).single()
            check(inherited is ResolvedArtifactResult) { "Could not resolve inherited runtime license metadata." }
            return declaredLicenses(inherited.file, depth + 1)
        }
        val inventory = poms.resolvedComponents.sortedBy { it.id.displayName }.map { component ->
            val pom = component.getArtifacts(MavenPomArtifact::class.java).single()
            check(pom is ResolvedArtifactResult) { "Could not resolve runtime license metadata for ${component.id}." }
            val names = declaredLicenses(pom.file)
            val licenses = names.map { name ->
                when {
                    name.contains("Apache", true) && name.contains("2.0") -> "Apache-2.0"
                    Regex("\\bMIT\\b", RegexOption.IGNORE_CASE).containsMatchIn(name) -> "MIT"
                    else -> error("Unreviewed runtime license for ${component.id}: $name")
                }
            }
            "${component.id.displayName} - ${licenses.distinct().sorted().joinToString(", ")}"
        }
        check(inventory.size == components.size) {
            "The complete runtime license inventory could not be resolved."
        }
        val text = StringBuilder("Corto open-source notices\n\nRuntime components (resolved from their published Maven POM licenses):\n")
        text.append(inventory.joinToString("\n")).append("\n\nApache License 2.0\n\n")
            .append(rootProject.file("LICENSE").readText()).append("\n\nBundled upstream notices:\n")
        fun appendNotices(bytes: ByteArray, owner: String, nested: Boolean) {
            ZipInputStream(bytes.inputStream()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (!entry.isDirectory && entry.name.matches(Regex("(?i)(.*/)?(license|notice|copying)([._-].*)?"))) {
                        text.append("\n--- $owner / ${entry.name} ---\n").append(zip.readBytes().toString(Charsets.UTF_8)).append('\n')
                    } else if (nested && entry.name.endsWith(".jar")) {
                        appendNotices(zip.readBytes(), owner, false)
                    }
                }
            }
        }
        artifacts.forEach { appendNotices(it.file.readBytes(), it.id.componentIdentifier.displayName, true) }
        if (inventory.any { "MIT" in it.substringAfter(" - ").split(", ") }) {
            check(text.contains("Permission is hereby granted, free of charge") &&
                text.contains("THE SOFTWARE IS PROVIDED \"AS IS\"")
            ) { "Complete upstream MIT license text is required before bundling the reviewed runtime." }
        }
        text.append("\nFonts: see the separately bundled Nunito and Nunito Sans SIL OFL notices.\n")
        noticeAssets.get().file("licenses/dependencies.txt").asFile.apply {
            parentFile.mkdirs()
            writeText(text.toString())
        }
    }
}
androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(generateRuntimeNotices) { it.outputDirectory }
    if (variant.buildType == "release") {
        val manifest = variant.artifacts.get(SingleArtifact.MERGED_MANIFEST)
        val verify = tasks.register("verifyReleaseStudioOnlyManifest") {
            inputs.file(manifest)
            doLast {
                val document = DocumentBuilderFactory.newInstance().apply {
                    setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
                    isNamespaceAware = true
                }.newDocumentBuilder().parse(manifest.get().asFile)
                val namespace = "http://schemas.android.com/apk/res/android"
                fun names(tag: String): List<String> {
                    val nodes = document.getElementsByTagName(tag)
                    return (0 until nodes.length).map {
                        (nodes.item(it) as org.w3c.dom.Element).getAttributeNS(namespace, "name")
                    }
                }
                val forbidden = names("uses-permission").filter {
                    it.startsWith("android.permission.FOREGROUND_SERVICE") || it == "android.permission.POST_NOTIFICATIONS"
                }
                check(forbidden.isEmpty()) { "Studio-only release contains forbidden permissions: $forbidden" }
                check(names("service").isEmpty()) { "Studio-only release must not register services." }
                check(names("activity").toSet() == setOf(
                    "org.libreframe.app.studio.StudioHomeActivity",
                    "org.libreframe.app.studio.StudioActivity",
                )) { "Studio-only release contains an unexpected Activity: ${names("activity")}" }
                check("org.libreframe.app.studio.CLASSIC_EDITOR" !in names("meta-data")) {
                    "Studio-only release still advertises Classic navigation."
                }
                logger.lifecycle("Studio-only manifest verified: no Classic components, services or FGS/notification permissions.")
            }
        }
        tasks.matching { it.name == "assembleRelease" || it.name == "bundleRelease" }.configureEach {
            dependsOn(verify)
        }
    }
}

tasks.register("packageAlpha") {
    group = "distribution"
    description = "Package a clearly marked alpha candidate, never a qualified public release."
    dependsOn("assembleRelease")
    doLast {
        check(alphaCandidate) { "Use -PcortoAlpha=true to package version 0.2.0-alpha01." }
        val output = layout.buildDirectory.dir("outputs/alpha").get().asFile.apply { mkdirs() }
        val source = layout.buildDirectory.file("outputs/apk/release/app-release${if (signRelease) "" else "-unsigned"}.apk").get().asFile
        val name = "corto-0.2.0-alpha01${if (signRelease) "" else "-unsigned"}.apk"
        val apk = source.copyTo(output.resolve(name), overwrite = true)
        fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        output.resolve("$name.sha256").writeText("${hash(apk.readBytes())}  $name\n")
        fun git(vararg args: String): String {
            val process = ProcessBuilder(listOf("git", "--no-pager") + args).directory(rootDir).redirectErrorStream(true).start()
            val result = process.inputStream.bufferedReader().use { it.readText() }.trim()
            check(process.waitFor() == 0) { "Could not record Git provenance: $result" }
            return result
        }
        val sources = rootProject.fileTree(rootDir) {
            include("app/src/**", "studio*/src/**", "studio*/build.gradle.kts", "*.gradle.kts", "gradle.properties", "app/build.gradle.kts",
                "gradle/wrapper/**", "gradlew", "gradlew.bat", "tools/**", "docs/alpha-*.md",
                "docs/privacy-and-licenses.md", "LICENSE")
        }.files.sortedBy { it.relativeTo(rootDir).invariantSeparatorsPath }
        val manifest = sources.joinToString("\n", postfix = "\n") {
            "${hash(it.readBytes())}  ${it.relativeTo(rootDir).invariantSeparatorsPath}"
        }
        output.resolve("source-files.sha256").writeText(manifest)
        val metadata = Properties().apply {
            setProperty("version", "0.2.0-alpha01")
            setProperty("applicationId", "org.libreframe.app")
            setProperty("git.baseCommit", git("rev-parse", "HEAD"))
            setProperty("git.dirty", git("status", "--porcelain").isNotEmpty().toString())
            setProperty("sourceManifest.sha256", hash(manifest.toByteArray()))
            setProperty("apk.sha256", hash(apk.readBytes()))
            setProperty("apk.file", name)
            setProperty("signed", signRelease.toString())
            setProperty("toolchain.java", System.getProperty("java.version"))
            setProperty("toolchain.gradle", gradle.gradleVersion)
            setProperty("android.compileSdk", android.compileSdk.toString())
            setProperty("android.buildTools", android.buildToolsVersion)
            setProperty("android.minSdk", android.defaultConfig.minSdk.toString())
            setProperty("android.targetSdk", android.defaultConfig.targetSdk.toString())
            setProperty("qualification", "BLOCKED: see alpha-qualification.md; not a public release")
        }
        output.resolve("candidate.properties").writer().use { metadata.store(it, "Corto internal alpha candidate") }
        listOf("alpha-release-notes.md", "alpha-qualification.md", "privacy-and-licenses.md").forEach {
            rootProject.file("docs/$it").copyTo(output.resolve(it), overwrite = true)
        }
        noticeAssets.get().file("licenses/dependencies.txt").asFile.copyTo(output.resolve("dependency-notices.txt"), overwrite = true)
        rootProject.file("app/src/main/assets/licenses").listFiles()!!.forEach {
            it.copyTo(output.resolve(it.name), overwrite = true)
        }
        logger.lifecycle("Packaged ${if (signRelease) "externally signed" else "UNSIGNED, not installable"} candidate in $output. Qualification gates remain open.")
    }
}

dependencies {
    implementation(project(":studio"))
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("androidx.media3:media3-transformer:1.12.0-rc01")
    implementation("androidx.media3:media3-effect:1.12.0-rc01")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
