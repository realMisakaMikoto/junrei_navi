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
        versionCode = 43
        versionName = "0.6.12"

        testInstrumentationRunner = "cn.anitabi.navigator.TestAnitabiRunner"
        buildConfigField("String", "MAPBOX_PUBLIC_TOKEN", "\"$mapboxPublicToken\"")
        buildConfigField("String", "BACKEND_BASE_URL", "\"$backendBaseUrl\"")
        buildConfigField("boolean", "DISCOVERY_PROFILING", discoveryProfiling.toString())
        buildConfigField("boolean", "DRAFT_RECOVERY_FIXTURE", "false")
        buildConfigField("boolean", "DISCOVERY_MEASUREMENT", "false")
        buildConfigField("boolean", "AUTO_UPDATE", autoUpdateInRelease.toString())
        buildConfigField("boolean", "BAIDU_API_KEY_CONFIGURED", baiduApiKey.isNotEmpty().toString())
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
        release {
            buildConfigField("boolean", "DISCOVERY_MEASUREMENT", discoveryMeasurement.toString())
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.findByName("release")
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

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }

    sourceSets.getByName("androidTest").assets.directories.add("$projectDir/schemas")
    // Exercise the handoff with two fakes without adding either the lab or a map SDK to the APK.
    sourceSets.getByName("testDebug").kotlin.directories.add("src/basemapCore/java")
    if (discoveryMeasurement) {
        sourceSets.getByName("release") {
            kotlin.directories.add("src/discoveryMeasurement/java")
            manifest.srcFile("src/discoveryMeasurement/AndroidManifest.xml")
        }
    }
}

gradle.taskGraph.whenReady {
    val requestsReleaseArtifact = allTasks.any { task ->
        task.project == project && task.name in setOf("assembleRelease", "bundleRelease", "packageRelease")
    }
    if (requestsReleaseArtifact && !releaseSigningReady) {
        throw GradleException(
            "Release signing is not configured. Keep the keystore outside the workspace and set ANITABI_* values.",
        )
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
    implementation("com.google.firebase:firebase-analytics")
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-crashlytics")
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
    variant.instrumentation.transformClassesWith(BaiduConnectTimeout::class.java, InstrumentationScope.ALL) {}
    variant.instrumentation.setAsmFramesComputationMode(FramesComputationMode.COPY_FRAMES)
}
