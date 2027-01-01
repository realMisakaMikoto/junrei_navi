import com.android.build.api.instrumentation.AsmClassVisitorFactory
import com.android.build.api.instrumentation.ClassContext
import com.android.build.api.instrumentation.ClassData
import com.android.build.api.instrumentation.FramesComputationMode
import com.android.build.api.instrumentation.InstrumentationParameters
import com.android.build.api.instrumentation.InstrumentationScope
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import java.net.URI
import java.util.Properties

plugins {
    id("com.android.application")
    id("com.google.firebase.crashlytics")
    id("com.google.gms.google-services")
    id("com.google.devtools.ksp")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("androidx.room")
}

val localProperties = Properties().apply {
    rootProject.file("local.properties")
        .takeIf { it.isFile }
        ?.inputStream()
        ?.use(::load)
}

fun signingValue(name: String): String? = providers.gradleProperty(name)
    .orElse(providers.environmentVariable(name))
    .orNull
    ?.takeIf(String::isNotBlank)

val releaseStorePath = signingValue("ANITABI_STORE_FILE")
val releaseStorePassword = signingValue("ANITABI_STORE_PASSWORD")
val releaseKeyAlias = signingValue("ANITABI_KEY_ALIAS")
val releaseKeyPassword = signingValue("ANITABI_KEY_PASSWORD")
// Public (pk.) token limited to styles, fonts and tiles; it ships inside the APK by design.
val mapboxPublicToken = (
    signingValue("ANITABI_MAPBOX_PUBLIC_TOKEN")
        ?: localProperties.getProperty("ANITABI_MAPBOX_PUBLIC_TOKEN")
    ).orEmpty().trim()
require(mapboxPublicToken.isEmpty() || Regex("pk\\.[A-Za-z0-9._-]{20,400}").matches(mapboxPublicToken)) {
    "ANITABI_MAPBOX_PUBLIC_TOKEN must be a Mapbox public (pk.) token"
}
val productionBackendBaseUrl = "https://api.anitabi.afunnypersonlol0.site"
val backendBaseUrl = (
    signingValue("ANITABI_BACKEND_BASE_URL")
        ?: productionBackendBaseUrl
    ).trimEnd('/')
val backendBaseUri = runCatching { URI(backendBaseUrl) }
    .getOrElse { throw GradleException("ANITABI_BACKEND_BASE_URL must be a valid HTTPS URL") }
require(
    backendBaseUri.scheme.equals("https", ignoreCase = true) &&
        !backendBaseUri.host.isNullOrBlank() &&
        backendBaseUri.userInfo == null &&
        backendBaseUri.query == null &&
        backendBaseUri.fragment == null &&
        backendBaseUri.port in setOf(-1, 443) &&
        backendBaseUri.normalize() == backendBaseUri
) {
    "ANITABI_BACKEND_BASE_URL must be a normalized HTTPS URL without credentials, query, or fragment"
}
val releaseSigningValues = listOf(
    releaseStorePath,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword,
)
val releaseSigningReady = releaseSigningValues.all { it != null }
// The Baidu Android key is bound to this package and its signing certificate, so it is not a
// secret once shipped. Builds without it never start either SDK.
val baiduApiKey = (
    signingValue("ANITABI_BAIDU_API_KEY")
        ?: localProperties.getProperty("ANITABI_BAIDU_API_KEY")
    ).orEmpty().trim()
require(baiduApiKey.isEmpty() || Regex("[0-9A-Za-z]{16,64}").matches(baiduApiKey)) {
    "ANITABI_BAIDU_API_KEY must be a Baidu Android key"
}
val signInternalTestApks = signingValue("ANITABI_SIGN_INTERNAL_TEST_APKS") == "true"
val discoveryProfiling = providers.gradleProperty("ANITABI_DISCOVERY_PROFILING").orNull == "true"
val draftRecoveryFixture = providers.gradleProperty("ANITABI_DRAFT_RECOVERY_FIXTURE").orNull == "true"
val discoveryMeasurement = providers.gradleProperty("ANITABI_DISCOVERY_MEASUREMENT").orNull == "true"
// Opt-in only. Do not repurpose a production Android key or a protected test signing configuration.
val liveBasemap = providers.gradleProperty("ANITABI_BASEMAP_LIVE").orNull == "true"
val offlineBasemap = providers.gradleProperty("ANITABI_BASEMAP_LAB").orNull == "true"
require(!liveBasemap || !offlineBasemap) { "Build the two isolated packages in separate invocations" }
val basemapLab = liveBasemap || offlineBasemap
// The installed app never takes its key or approvals from an isolated device build.
val streetMaps = providers.gradleProperty("ANITABI_STREET_MAPS").orNull == "true"
require(!streetMaps || !(basemapLab || discoveryMeasurement || discoveryProfiling || draftRecoveryFixture)) {
    "Build installed street maps separately from the lab and measurement fixtures"
}
val streetScope = streetMaps && providers.gradleProperty("ANITABI_STREET_REVIEW").orNull == "mainland-v1"
val streetBounded = streetMaps && providers.gradleProperty("ANITABI_STREET_BILLING").orNull in
    setOf("overseas-blocked", "zero-charge-cap")
val labType = if (liveBasemap) "basemapLive" else "basemap"
val labSuffix = labType.replaceFirstChar(Char::uppercase)
// The live trial has a smaller scope than the simulator. Neither is a production feature flag.
val labScenes = listOf("WALK_PREVIEW", "WALK_FOLLOW", "DISCOVERY", "CYCLE", "DRIVE", "TRANSIT")
val streetScenes = if (streetMaps) {
    providers.gradleProperty("ANITABI_STREET_SCENES").orNull?.split(',')
        ?.map(String::trim)?.filter(String::isNotEmpty)?.distinct() ?: labScenes
} else emptyList()
require(!streetMaps || streetScenes.isNotEmpty() && labScenes.containsAll(streetScenes)) {
    "Specify the installed map scenes to enable, or build without the street module"
}
val appStreets = streetScope && streetBounded && baiduApiKey.isNotEmpty()
val allowedLabScenes = if (liveBasemap) labScenes.take(3) else labScenes
val enabledLabScenes = if (basemapLab) {
    providers.gradleProperty("ANITABI_BASEMAP_SCENES").orNull?.split(',')
        ?.map(String::trim)?.filter(String::isNotEmpty)?.distinct() ?: allowedLabScenes
} else emptyList()
require(allowedLabScenes.containsAll(enabledLabScenes)) { "Unrecognized basemap scene for this test build" }
// Operator review of this test application. These flags neither configure the Baidu account
// nor imply consent. A plain basemapLive build exercises only the fallback, with no key.
val trialScope = liveBasemap && providers.gradleProperty("ANITABI_BASEMAP_REVIEW").orNull == "mainland-v1"
val costBounded = liveBasemap && providers.gradleProperty("ANITABI_BASEMAP_BILLING").orNull in
    setOf("overseas-blocked", "zero-charge-cap")
// The field APK has the installed app's pages and services but owns only the device-test identity.
val fieldTest = providers.gradleProperty("ANITABI_FIELD_TEST").orNull == "true"
require(!fieldTest || (streetScope && streetBounded && !signInternalTestApks && backendBaseUrl == productionBackendBaseUrl)) {
    "Field tests need reviewed installed street maps, the standard backend and the debug certificate"
}
val labKey = if (trialScope && costBounded || fieldTest) (
    signingValue("ANITABI_BAIDU_DEVICE_TEST_KEY") ?: localProperties.getProperty("ANITABI_BAIDU_DEVICE_TEST_KEY")
        // Windows Notepad can append .txt when saving the independent device key. Read only that key.
        ?: rootProject.file("local.properties.txt").takeIf { it.isFile }?.reader(Charsets.UTF_8)?.use { file ->
            Properties().apply { load(file.readText().removePrefix("\uFEFF").reader()) }
                .getProperty("ANITABI_BAIDU_DEVICE_TEST_KEY")
        }
    ).orEmpty().trim() else ""
require(labKey.isEmpty() || Regex("[0-9A-Za-z]{16,64}").matches(labKey)) { "Invalid basemap test Android AK" }
require(!(basemapLab || fieldTest) || labKey.isEmpty() || labKey != baiduApiKey) { "Do not reuse the main package AK in the lab" }
require(!basemapLab || !(signInternalTestApks || discoveryMeasurement || discoveryProfiling || draftRecoveryFixture)) {
    "The isolated basemap lab requires the local debug certificate and separate sample"
}
if (fieldTest) {
    require(labKey.isNotBlank() && mapboxPublicToken.isNotBlank()) { "Field tests need the test AK and public map token" }
    require(file("src/main/assets/approved_regions/territory_regions_v1.json").isFile) { "Missing territory data" }
}
// Debug builds are signed with another key, so a release can never replace them; they check for
// updates only when asked in Settings, unless this is set for a local test of the automatic path.
val autoUpdateInDebug = providers.gradleProperty("ANITABI_AUTO_UPDATE").orNull == "true"
// Profiling and measurement builds stay the build under test: no GitHub check or download at launch.
val autoUpdateInRelease = !discoveryProfiling
if (discoveryMeasurement && (!discoveryProfiling || draftRecoveryFixture)) {
    throw GradleException("Discovery measurement requires profiling and cannot include the draft recovery fixture")
}
if (signInternalTestApks && !releaseSigningReady) {
    throw GradleException("Internal signed tests require the complete existing release signing configuration")
}
if (releaseSigningValues.any { it != null } && !releaseSigningReady) {
    throw GradleException("Release signing requires all four ANITABI_* signing values")
}
val releaseStoreFile = releaseStorePath?.let(::file)?.canonicalFile
if (releaseStoreFile != null) {
    require(!releaseStoreFile.toPath().startsWith(rootProject.projectDir.canonicalFile.toPath())) {
        "The release keystore must be stored outside the project workspace"
    }
}

android {
    namespace = "cn.anitabi.navigator"
    compileSdk = 37

    defaultConfig {
        applicationId = "cn.anitabi.navigator"
        minSdk = 26
        targetSdk = 37
        versionCode = 50
        versionName = "0.6.18"

        testInstrumentationRunner = "cn.anitabi.navigator.TestAnitabiRunner"
        buildConfigField("String", "MAPBOX_PUBLIC_TOKEN", "\"$mapboxPublicToken\"")
        buildConfigField("String", "BACKEND_BASE_URL", "\"$backendBaseUrl\"")
        buildConfigField("boolean", "DISCOVERY_PROFILING", discoveryProfiling.toString())
        buildConfigField("boolean", "DRAFT_RECOVERY_FIXTURE", "false")
        buildConfigField("boolean", "DISCOVERY_MEASUREMENT", "false")
        buildConfigField("boolean", "AUTO_UPDATE", autoUpdateInRelease.toString())
        buildConfigField("boolean", "BAIDU_API_KEY_CONFIGURED", baiduApiKey.isNotEmpty().toString())
        buildConfigField("boolean", "APP_STREETS", appStreets.toString())
        buildConfigField("String", "BASEMAP_SCENES", "\"${streetScenes.joinToString(",")}\"")
        buildConfigField("boolean", "ONLINE_STREETS", streetMaps.toString())
        if (streetMaps) {
            buildConfigField("boolean", "TRIAL_SCOPE", streetScope.toString())
            buildConfigField("boolean", "TRIAL_COST_BOUNDED", streetBounded.toString())
        }
        manifestPlaceholders["BAIDU_API_KEY"] = baiduApiKey
        manifestPlaceholders["DISCOVERY_PROFILING"] = discoveryProfiling.toString()
    }

    signingConfigs {
        if (releaseSigningReady) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        getByName("debug") {
            buildConfigField("boolean", "DRAFT_RECOVERY_FIXTURE", draftRecoveryFixture.toString())
            buildConfigField("boolean", "AUTO_UPDATE", autoUpdateInDebug.toString())
            manifestPlaceholders["DRAFT_RECOVERY_FIXTURE"] = draftRecoveryFixture.toString()
            manifestPlaceholders["DEBUG_APPLICATION_NAME"] = if (draftRecoveryFixture)
                "cn.anitabi.navigator.recovery.PlannerRecoveryApplication" else "cn.anitabi.navigator.AnitabiApplication"
            if (signInternalTestApks) signingConfig = signingConfigs.getByName("release")
        }
        if (basemapLab) {
            create(labType) {
                initWith(getByName("debug"))
                matchingFallbacks += "debug"
                applicationIdSuffix = ".baidutest"
                buildConfigField("String", "BASEMAP_SCENES", "\"${enabledLabScenes.joinToString(",")}\"")
                if (liveBasemap) {
                    buildConfigField("boolean", "ONLINE_STREETS", "true")
                    buildConfigField("boolean", "TRIAL_SCOPE", trialScope.toString())
                    buildConfigField("boolean", "TRIAL_COST_BOUNDED", costBounded.toString())
                }
                signingConfig = signingConfigs.getByName("debug")
                buildConfigField("String", "MAPBOX_PUBLIC_TOKEN", "\"\"")
                buildConfigField("boolean", "BAIDU_API_KEY_CONFIGURED", labKey.isNotEmpty().toString())
                buildConfigField("boolean", "AUTO_UPDATE", "false")
                manifestPlaceholders["BAIDU_API_KEY"] = labKey
            }
        }
        release {
            if (streetMaps) proguardFiles("street-maps.pro")
            buildConfigField("boolean", "DISCOVERY_MEASUREMENT", discoveryMeasurement.toString())
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.findByName("release")
        }
        if (fieldTest) {
            create("fieldTest") {
                initWith(getByName("release"))
                matchingFallbacks += "release"
                ndk.abiFilters += "arm64-v8a"
                versionNameSuffix = "-r8"
                applicationIdSuffix = ".baidutest"
                signingConfig = signingConfigs.getByName("debug")
                manifestPlaceholders["BAIDU_API_KEY"] = labKey
                buildConfigField("boolean", "BAIDU_API_KEY_CONFIGURED", "true")
                buildConfigField("boolean", "APP_STREETS", "true")
                buildConfigField("boolean", "AUTO_UPDATE", "false")
            }
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    // Only these explicit lab checks use the manifest with both navigation services removed.
    // Never suppress checks on ordinary builds or add notification privileges to the lab.
    if (liveBasemap && gradle.startParameter.taskNames.map { it.substringAfterLast(':') }
            .filter { it.startsWith("lint", ignoreCase = true) }
            .let { it.isNotEmpty() && it.all { task -> task.endsWith("BasemapLive") } }) {
        lint { lintConfig = file("lint-basemap-live.xml") }
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }

    sourceSets.getByName("androidTest").assets.directories.add("$projectDir/schemas")
    // FirebaseAnalytics requires INTERNET. The offline lab supplies a local no-op runtime.
    for (type in listOf("debug", "release")) sourceSets.getByName(type).kotlin.directories.add("src/online/java")
    if (fieldTest) {
        // Reuse just the no-op telemetry implementation. No lab Activity, map fixtures or location source.
        sourceSets.getByName("fieldTest").kotlin.directories.add("src/basemap/java/cn/anitabi/navigator/telemetry")
    }
    // Source fixtures never enter an installed build. Tests and the lab use exactly the same policy.
    sourceSets.getByName("testDebug").kotlin.directories.add("src/basemapFixtures/java")
    if (streetMaps) {
        sourceSets.getByName("main").kotlin.directories.addAll(listOf(
            "src/basemapCore/java", "src/streetMap/java", "src/streetOnline/java", "src/streetPages/java",
        ))
    } else {
        sourceSets.getByName("main").kotlin.directories.add("src/standardMap/java")
        sourceSets.getByName("testDebug").kotlin.directories.add("src/basemapCore/java")
    }
    if (basemapLab) {
        testBuildType = labType
        testOptions.unitTests.isIncludeAndroidResources = true
        sourceSets.getByName(labType).kotlin.directories.addAll(listOf(
            "src/basemapCore/java", "src/basemapFixtures/java", "src/streetMap/java",
        ))
        if (liveBasemap) sourceSets.getByName(labType).kotlin.directories.add("src/streetOnline/java")
        sourceSets.getByName(labType).kotlin.directories.add(
            if (liveBasemap) "src/basemap/java" else "src/basemapOffline/java",
        )
        sourceSets.getByName("test$labSuffix").kotlin.directories.add("src/testDebug/java")
        sourceSets.getByName("androidTest$labSuffix").kotlin.directories.add("src/basemapAndroidTest/java")
    }
    if (discoveryMeasurement) {
        sourceSets.getByName("release") {
            kotlin.directories.add("src/discoveryMeasurement/java")
            manifest.srcFile("src/discoveryMeasurement/AndroidManifest.xml")
        }
    }
}

// There is no Firebase application for the isolated package. Its manifest removes the init provider too.
if (fieldTest) {
    tasks.matching {
        it.name == "processFieldTestGoogleServices" || it.name.startsWith("uploadCrashlytics")
    }.configureEach { enabled = false }
}
if (basemapLab) {
    tasks.matching {
        it.name == "process${labSuffix}GoogleServices" ||
            (it.name.startsWith("uploadCrashlytics") && it.name.endsWith(labSuffix))
    }.configureEach { enabled = false }
    tasks.withType<Test>().matching { it.name == "test${labSuffix}UnitTest" }.configureEach {
        // Robolectric's Android framework and reflection on JDK 17. Only the lab JVM gets these flags.
        maxHeapSize = "1152m"
        systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
        jvmArgs(listOf(
            "java.base/java.lang", "java.base/java.util", "java.base/java.io", "java.base/java.net",
            "java.base/java.security", "java.base/java.text", "java.base/jdk.internal.access",
            "java.desktop/java.awt.font", "jdk.compiler/com.sun.tools.javac.api",
        ).map { "--add-opens=$it=ALL-UNNAMED" })
    }
}

gradle.taskGraph.whenReady {
    val requestsReleaseArtifact = allTasks.any { task ->
        task.project == project && task.name in setOf("assembleRelease", "bundleRelease", "packageRelease")
    }
    require(!fieldTest || !requestsReleaseArtifact) { "Build the device test and a release separately" }
    if (requestsReleaseArtifact && !releaseSigningReady) {
        throw GradleException(
            "Release signing is not configured. Keep the keystore outside the workspace and set ANITABI_* values.",
        )
    }
    if (requestsReleaseArtifact && streetMaps && !appStreets) {
        throw GradleException("A street map release requires separate service scope, cost controls and an Android key")
    }
    if (requestsReleaseArtifact && baiduApiKey.isEmpty()) {
        throw GradleException("Release builds require a signature-bound ANITABI_BAIDU_API_KEY.")
    }
    if (requestsReleaseArtifact && draftRecoveryFixture) {
        throw GradleException("The draft recovery fixture is restricted to dedicated Debug test artifacts")
    }
    if (requestsReleaseArtifact && discoveryMeasurement && !signInternalTestApks) {
        throw GradleException("Discovery measurement artifacts require the protected internal signing configuration")
    }
    if (requestsReleaseArtifact && mapboxPublicToken.isBlank()) {
        throw GradleException(
            "Release builds require ANITABI_MAPBOX_PUBLIC_TOKEN from an ignored local property or environment variable.",
        )
    }
    if (
        requestsReleaseArtifact &&
        !rootProject.file("app/src/main/assets/approved_regions/territory_regions_v1.json").isFile
    ) {
        throw GradleException("Release builds require the approved territory region asset and review evidence.")
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.06.01")
    val firebaseBom = platform("com.google.firebase:firebase-bom:34.16.0")

    implementation(composeBom)
    implementation(firebaseBom)
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
    implementation("androidx.core:core-ktx:1.19.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    val cameraX = "1.7.0"
    implementation("androidx.camera:camera-camera2:$cameraX")
    implementation("androidx.camera:camera-lifecycle:$cameraX")
    implementation("androidx.camera:camera-view:$cameraX")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.navigation:navigation-compose:2.10.1")
    implementation("androidx.compose.material3.adaptive:adaptive:1.3.0")
    implementation("androidx.room:room-runtime:2.8.4")
    implementation("androidx.room:room-ktx:2.8.4")
    implementation("io.coil-kt.coil3:coil-compose:3.5.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.5.0")
    implementation("com.squareup.okhttp3:okhttp:5.4.0")
    // The plain android-sdk artifact renders with Vulkan only and crashes on devices without it.
    implementation("org.maplibre.gl:android-sdk-opengl:13.0.2")
    implementation("com.google.android.gms:play-services-location:21.4.0")
    implementation("com.baidu.lbsyun:BaiduMapSDK_Search:9.0.4")
    implementation("com.baidu.lbsyun:BaiduMapSDK_Location:9.7.0")
    if (basemapLab || streetMaps) {
        val target = if (streetMaps) "implementation" else "${labType}Implementation"
        add(target, "com.baidu.lbsyun:BaiduMapSDK_Map:9.0.4")
        add(target, "com.baidu.lbsyun:BaiduMapSDK_Util:9.0.4")
        add(target, "org.locationtech.jts:jts-core:1.20.0")
    }
    if (basemapLab) {
        add("${labType}Implementation", composeBom)
        add("${labType}Implementation", "androidx.compose.ui:ui-test-manifest")
        add("test${labSuffix}Implementation", "org.robolectric:robolectric:4.17")
        add("test${labSuffix}Implementation", "androidx.compose.ui:ui-test-junit4")
    }
    for (type in listOf("debug", "release")) {
        add("${type}Implementation", "com.google.firebase:firebase-analytics")
        add("${type}Implementation", "com.google.firebase:firebase-crashlytics")
    }
    implementation("com.google.firebase:firebase-auth")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")

    ksp("androidx.room:room-compiler:2.8.4")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("junit:junit:4.13.2")
    add("testDebugImplementation", "org.locationtech.jts:jts-core:1.20.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:5.4.0")
    testImplementation("com.squareup.okhttp3:okhttp-tls:5.4.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    androidTestImplementation("androidx.test:core-ktx:1.7.0")
    androidTestImplementation("androidx.exifinterface:exifinterface:1.4.2")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("com.squareup.okhttp3:okhttp-tls:5.4.0")
    androidTestImplementation("androidx.room:room-testing:2.8.4")
    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
}

room {
    schemaDirectory("$projectDir/schemas")
}

// The system URLConnection client tries DNS answers in order. On dual-stack mobile networks
// the first IPv6 address may never connect. Limit each dial, leaving the read timeout, host,
// TLS checks and the SDK's own authorization and request format unchanged.
abstract class BaiduConnectTimeout : AsmClassVisitorFactory<InstrumentationParameters.None> {
    override fun isInstrumentable(classData: ClassData): Boolean = when (classData.className) {
        // Search 9.0.4, common 1.0.43 and Location 9.7.0. Recheck on each SDK upgrade.
        "com.baidu.lbsapi.auth.i", "com.baidu.mapapi.http.HttpClient",
        "com.baidu.location.e.f\$2", "com.baidu.location.e.f\$5", "com.baidu.location.e.f\$6" -> true
        else -> false
    }

    override fun createClassVisitor(classContext: ClassContext, nextClassVisitor: ClassVisitor): ClassVisitor =
        object : ClassVisitor(Opcodes.ASM9, nextClassVisitor) {
            override fun visitMethod(
                access: Int, name: String, descriptor: String, signature: String?, exceptions: Array<out String>?,
            ): MethodVisitor {
                val next = super.visitMethod(access, name, descriptor, signature, exceptions)
                return object : MethodVisitor(Opcodes.ASM9, next) {
                    override fun visitMethodInsn(
                        opcode: Int, owner: String, name: String, descriptor: String, isInterface: Boolean,
                    ) {
                        if (opcode == Opcodes.INVOKEVIRTUAL && name == "setConnectTimeout" && descriptor == "(I)V" &&
                            owner in setOf("javax/net/ssl/HttpsURLConnection", "java/net/HttpURLConnection", "java/net/URLConnection")
                        ) {
                            super.visitInsn(Opcodes.POP)
                            super.visitIntInsn(Opcodes.SIPUSH, 1100)
                        }
                        super.visitMethodInsn(opcode, owner, name, descriptor, isInterface)
                    }
                }
            }
        }
}

androidComponents.onVariants { variant ->
    if (basemapLab && variant.buildType == labType && !trialScope) {
        // Only the separately reviewed private device build reads the provider-policy asset.
        variant.androidResources.ignoreAssetsPatterns.add("approved_regions")
    }
    variant.instrumentation.transformClassesWith(BaiduConnectTimeout::class.java, InstrumentationScope.ALL) {}
    variant.instrumentation.setAsmFramesComputationMode(FramesComputationMode.COPY_FRAMES)
}
