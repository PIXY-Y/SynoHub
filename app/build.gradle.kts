import java.util.Properties
import java.security.MessageDigest
import java.security.DigestInputStream
import com.android.build.api.artifact.SingleArtifact

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val keystoreProps = Properties()
val keystorePropsFile = rootProject.file("keystore.properties")
if (keystorePropsFile.isFile) {
    keystorePropsFile.inputStream().use { keystoreProps.load(it) }
}
val releaseStorePath = keystoreProps.getProperty("storeFile") ?: System.getenv("SYNOHUB_KEYSTORE_FILE")
val releaseStorePassword = keystoreProps.getProperty("storePassword") ?: System.getenv("SYNOHUB_KEYSTORE_PASSWORD")
val releaseKeyAlias = keystoreProps.getProperty("keyAlias") ?: System.getenv("SYNOHUB_KEY_ALIAS")
val releaseKeyPassword = keystoreProps.getProperty("keyPassword") ?: System.getenv("SYNOHUB_KEY_PASSWORD")
val hasReleaseSigning = !releaseStorePath.isNullOrBlank() &&
    !releaseStorePassword.isNullOrBlank() &&
    !releaseKeyAlias.isNullOrBlank() &&
    !releaseKeyPassword.isNullOrBlank() &&
    file(releaseStorePath).isFile

// APK packaging consumes independently built, verified local SPKs. No downloads or substitutions.
data class EmbeddedSpk(val release: String, val id: String, val asset: String, val version: String, val binaries: List<String>) {
    val filename get() = "$id-$version-x86_64.spk"
}
val embeddedPackages = listOf(
    EmbeddedSpk("synology", "SynoHubConnect", "SynoHubConnect-x86_64", "0.1.0-7", listOf("bin/easytier-core", "bin/easytier-cli", "bin/pair-service")),
    EmbeddedSpk("recycle", "SynoHubRecycle", "SynoHubRecycle-x86_64", "0.1.0-8", listOf("bin/recycle-worker")),
    EmbeddedSpk("openlist", "SynoHubOpenList", "SynoHubCloud-x86_64", "4.2.10-14", listOf("bin/openlist","bin/cloud-control")),
    EmbeddedSpk("bt", "SynoHubBT", "SynoHubBT-x86_64", "0.2.0-1", listOf("bin/bt-worker", "bin/bt-engine", "bin/bt-session"))
)
val cloudAssetDir = layout.buildDirectory.dir("generated/synohubCloudAssets")
val layoutPython = providers.environmentVariable("SYNOHUB_PYTHON")
    .orElse(if (System.getProperty("os.name").startsWith("Windows")) "python" else "python3")
val layoutChecker = rootProject.file("deploy/layout/verify_package_layout.py")
val verifyNasPackageLayout = tasks.register<Exec>("verifyNasPackageLayout") {
    workingDir(rootProject.projectDir)
    val archives = embeddedPackages.map { rootProject.file("releases/${it.release}/${it.filename}") }
    commandLine(listOf(layoutPython.get(), layoutChecker.absolutePath, "--spk") + archives.map { it.absolutePath })
}
val prepareCloudSpk = tasks.register("prepareCloudSpk") {
    dependsOn(verifyNasPackageLayout)
    val releases = rootProject.layout.projectDirectory.dir("releases")
    embeddedPackages.forEach { p -> inputs.files(releases.file("${p.release}/${p.filename}"), releases.file("${p.release}/SHA256SUMS")) }
    outputs.dir(cloudAssetDir)
    doLast {
        val out = cloudAssetDir.get().asFile.apply { mkdirs() }
        val names = embeddedPackages.flatMap { listOf("${it.asset}.spk", "${it.asset}.meta") }.toSet()
        out.listFiles().orEmpty().filter { it.isFile && it.extension in setOf("spk", "meta") && it.name !in names }
            .forEach { check(it.delete()) { "Could not clear retired generated asset: ${it.name}" } }
        for (p in embeddedPackages) {
            val archive = releases.file("${p.release}/${p.filename}").asFile
            val sums = releases.file("${p.release}/SHA256SUMS").asFile
            require(archive.isFile && sums.isFile) { "Build deploy/${p.release} first (${p.filename} and SHA256SUMS required)." }
            val expected = sums.readLines().map { it.trim().split(Regex("\\s+"), limit=2) }
                .singleOrNull { it.size == 2 && it[1].removePrefix("*").removePrefix("./") == p.filename }?.first()
            val digest = MessageDigest.getInstance("SHA-256")
            DigestInputStream(archive.inputStream().buffered(), digest).use { source ->
                val buffer = ByteArray(128*1024); while (source.read(buffer) != -1) Unit
            }
            val sha = digest.digest().joinToString("") { "%02x".format(it) }
            require(sha.equals(expected, ignoreCase=true)) { "Wrong SHA-256 for ${p.filename}" }
            val outer = project.tarTree(archive)
            val info = outer.matching { include("INFO") }.singleFile.readLines()
            require(listOf("package=\"${p.id}\"", "version=\"${p.version}\"", "arch=\"x86_64\"").all(info::contains)) { "Wrong INFO: ${p.filename}" }
            val payload = outer.matching { include("package.tgz") }.singleFile
            val bins = project.tarTree(project.resources.gzip(payload)).matching { include(p.binaries) }.files
            require(bins.size == p.binaries.size && bins.all { f ->
                val h = f.inputStream().use { it.readNBytes(20) }
                h.size == 20 && h[0] == 127.toByte() && h[1] == 'E'.code.toByte() && h[2] == 'L'.code.toByte() && h[3] == 'F'.code.toByte() &&
                    h[4] == 2.toByte() && h[5] == 1.toByte() && h[18] == 62.toByte() && h[19] == 0.toByte()
            }) { "${p.filename} must contain real Linux amd64 binaries: ${p.binaries}" }
            archive.copyTo(out.resolve("${p.asset}.spk"), overwrite=true)
            out.resolve("${p.asset}.meta").writeText("${archive.length()}\n$sha\n${p.version}\n")
        }
    }
}
val androidEasyTierNotices = layout.buildDirectory.dir("generated/androidEasyTierNotices")
val prepareEasyTierNotices = tasks.register<Sync>("prepareEasyTierNotices") {
    from(rootProject.file("deploy/synology/package/licenses")) { exclude("THIRD-PARTY.txt") }
    from(rootProject.file("deploy/android-core/THIRD-PARTY.txt"))
    into(androidEasyTierNotices)
}
tasks.configureEach {
    if ((name.startsWith("merge") && name.endsWith("Assets")) || name.contains("lint", ignoreCase=true)) {
        dependsOn(prepareEasyTierNotices)
        if ("Full" in name) dependsOn(prepareCloudSpk)
    }
}

android {
    namespace = "com.synohub"
    compileSdk = 36
    flavorDimensions += "edition"
    productFlavors {
        create("full") { dimension = "edition" }
        create("light") {
            dimension = "edition"
            resValue("bool", "synohub_bundles_nas_packages", "false")
        }
    }
    sourceSets.getByName("full").assets.srcDir(cloudAssetDir)
    androidResources.noCompress += "spk"

    defaultConfig {
        applicationId = "com.synohub"
        minSdk = 26
        targetSdk = 35
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = 46
        versionName = "0.1.37"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStorePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
    // The Android NDK and Linux DSM executables use the same upstream licenses, not the same build.
    sourceSets["main"].assets.srcDir(androidEasyTierNotices)
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

// Check what will actually reach users, including SPKs added through other asset source sets.
androidComponents.onVariants { variant ->
    val suffix = variant.name.replaceFirstChar { it.uppercaseChar() }
    val apkDir = variant.artifacts.get(SingleArtifact.APK)
    val verifyApk = tasks.register<Exec>("verify${suffix}ApkPackageLayout") {
        workingDir(rootProject.projectDir)
        inputs.dir(apkDir)
        doFirst {
            val apks = apkDir.get().asFile.walkTopDown().filter { it.isFile && it.extension == "apk" }.toList()
            check(apks.isNotEmpty()) { "No APK produced for ${variant.name}" }
            val edition = variant.productFlavors.single { it.first == "edition" }.second
            commandLine(listOf(layoutPython.get(), layoutChecker.absolutePath, "--edition", edition, "--apk") + apks.map { it.absolutePath })
        }
    }
    tasks.matching { it.name == "assemble$suffix" }.configureEach { dependsOn(verifyApk) }
}

dependencies {
    implementation(project(":core:network"))
    implementation(project(":core:dsm"))
    implementation(project(":core:player"))
    implementation(project(":feature:dashboard"))
    implementation(project(":feature:files"))
    implementation(project(":feature:photos"))
    implementation(project(":feature:downloads"))
    implementation(project(":feature:dsmweb"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.coil.compose)
    implementation("dev.chrisbanes.haze:haze-android:1.1.1")
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
