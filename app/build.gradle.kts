import com.google.firebase.crashlytics.buildtools.gradle.CrashlyticsExtension

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.room)
    alias(libs.plugins.roborazzi)
    alias(libs.plugins.ktlint)
    alias(libs.plugins.detekt)
}

// Firebase belongs to the play variant alone. Its configuration file is private, so the two
// Gradle plugins are applied only where it exists and a clean clone still builds foss.
val hasFirebaseConfig = file("google-services.json").exists()

if (hasFirebaseConfig) {
    apply(
        plugin =
            libs.plugins.google.services
                .get()
                .pluginId,
    )
    apply(
        plugin =
            libs.plugins.firebase.crashlytics
                .get()
                .pluginId,
    )
}

android {
    namespace = "com.itoolverse.sabsorted"
    compileSdk {
        version =
            release(37) {
                minorApiLevel = 2
            }
    }

    defaultConfig {
        applicationId = "com.itoolverse.sabsorted"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    flavorDimensions += "distribution"
    productFlavors {
        create("foss") {
            dimension = "distribution"
            isDefault = true
        }
        create("play") {
            dimension = "distribution"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
        // A build never uploads anything. Release is minified, where upload is on by default.
        if (hasFirebaseConfig) {
            configureEach {
                configure<CrashlyticsExtension> {
                    mappingFileUploadEnabled = false
                    nativeSymbolUploadEnabled = false
                }
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    // Only the languages the app is written in; libraries ship many more.
    androidResources {
        localeFilters += listOf("en", "hi")
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    lint {
        warningsAsErrors = true
        abortOnError = true
        lintConfig = rootProject.file("config/lint/lint.xml")
    }
}

room3 {
    schemaDirectory("$projectDir/schemas")
}

roborazzi {
    outputDir.set(file("src/test/screenshots"))
}

ktlint {
    version.set(libs.versions.ktlint.get())
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
    source.setFrom("src")
}

// Some unit tests read these sources themselves. Declared so that editing one reruns them.
tasks.withType<Test>().configureEach {
    val manifests = listOf("main", "play", "debug").map { "src/$it/AndroidManifest.xml" }
    inputs
        .files(
            manifests,
            "src/main/res/xml",
            "schemas",
            rootProject.file("design/tokens"),
            rootProject.file("design/fonts"),
        )
        .withPropertyName("sourcesReadByTests")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}

// The privacy tests search every file that a test leaves, so temporary files go to a folder of their own.
tasks.withType<Test>().configureEach {
    val folder =
        layout.buildDirectory
            .dir("tmp/unit-test-files/$name")
            .get()
            .asFile
    systemProperty("java.io.tmpdir", folder.path)
    doFirst {
        folder.deleteRecursively()
        folder.mkdirs()
    }
}

// The databases run on the same SQLite in unit tests as on a phone. The Android library holds no
// build of it for a computer, so that comes out of the library's desktop version.
val hostSqlite by configurations.creating { isTransitive = false }

val unpackHostSqlite by tasks.registering(Sync::class) {
    from({ zipTree(hostSqlite.singleFile) }) { include("natives/**") }
    into(layout.buildDirectory.dir("host-sqlite"))
}

val hostSqliteFile: String =
    run {
        val os = System.getProperty("os.name").lowercase()
        val arch = if (System.getProperty("os.arch") in setOf("aarch64", "arm64")) "arm64" else "x64"
        when {
            "mac" in os -> "osx_$arch/libsqliteJni.dylib"
            "windows" in os -> "windows_$arch/sqliteJni.dll"
            else -> "linux_$arch/libsqliteJni.so"
        }
    }

tasks.withType<Test>().configureEach {
    dependsOn(unpackHostSqlite)
    val natives = layout.buildDirectory.dir("host-sqlite/natives")
    systemProperty("androidx.sqlite.driver.bundled.path", natives.get().asFile.path)
    systemProperty("androidx.sqlite.driver.bundled.name", hostSqliteFile)
}

// Both plugins add tasks to every variant. Without these, foss would get Firebase resources.
tasks.configureEach {
    if ("Foss" in name && ("GoogleServices" in name || "Crashlytics" in name)) {
        enabled = false
    }
}

// Screenshot classes run only under a Roborazzi task, and only they run then. The task graph is
// checked, not the typed names, so an abbreviated name such as vRFD behaves like the full one.
val requestedTaskNames = gradle.startParameter.taskNames

// True when a typed name such as "a:tFDUT" can select the task of this project with that name.
fun selects(
    request: String,
    taskName: String,
): Boolean {
    fun abbreviates(
        short: String,
        full: String,
    ): Boolean {
        val humps = short.split(Regex("(?<=.)(?=[A-Z])"))
        return Regex(humps.joinToString("") { Regex.escape(it) + "[a-z0-9]*" } + ".*").matches(full)
    }
    val projectPart = request.substringBeforeLast(':', "").trim(':')
    return (projectPart.isEmpty() || abbreviates(projectPart, project.name)) &&
        abbreviates(request.substringAfterLast(':'), taskName)
}

// CI runs the unit tests in two jobs side by side: -PunitTests=data and -PunitTests=rest. The second is
// whatever the first leaves out, so no test can fall between them. Without the property all of them run.
val unitTestPart = providers.gradleProperty("unitTests").orNull
val dataTests = listOf("data", "messaging").map { "com.itoolverse.sabsorted.$it.*" }
require(unitTestPart in setOf(null, "data", "rest")) { "unitTests is data or rest, not $unitTestPart" }

gradle.taskGraph.whenReady {
    val ownTasks = allTasks.filter { it.project == project }
    if (!hasFirebaseConfig && ownTasks.any { Regex("prePlay.*Build") matches it.name }) {
        throw GradleException(
            "The play variant needs app/google-services.json, which is not in the repository; build foss instead.",
        )
    }
    val screenshotRun = ownTasks.any { Regex("(record|verify|compare|verifyAndRecord)Roborazzi.*") matches it.name }
    val testTasks = ownTasks.filterIsInstance<Test>()
    if (screenshotRun) {
        val plainTestNames = testTasks.map { it.name } + listOf("test", "check", "build")
        if (requestedTaskNames.any { request -> plainTestNames.any { selects(request, it) } }) {
            throw GradleException("Run the unit tests and the Roborazzi task as two separate Gradle commands.")
        }
    }
    testTasks.forEach {
        if (screenshotRun) {
            it.filter.includeTestsMatching("*ScreenshotTest")
        } else {
            it.filter.excludeTestsMatching("*ScreenshotTest")
            when (unitTestPart) {
                "data" -> dataTests.forEach { part -> it.filter.includeTestsMatching(part) }
                "rest" -> dataTests.forEach { part -> it.filter.excludeTestsMatching(part) }
            }
        }
    }
}

dependencies {
    implementation(project(":parser"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.coroutines.android)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    // The Lab: experiments that exist in debug builds only. scripts/ci/check-no-lab.sh guards release.
    debugImplementation(testFixtures(project(":parser")))
    debugImplementation(libs.androidx.navigation3.runtime)
    debugImplementation(libs.androidx.navigation3.ui)
    debugImplementation(libs.androidx.lifecycle.viewmodel.navigation3)
    debugImplementation(libs.androidx.hilt.lifecycle.viewmodel.compose)

    "playImplementation"(platform(libs.firebase.bom))
    "playImplementation"(libs.firebase.crashlytics)
    "playImplementation"(libs.firebase.analytics)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    implementation(libs.room3.runtime)
    implementation(libs.androidx.sqlite.bundled)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime)

    // The backup file: encryption, the key made from a passphrase, and its records.
    implementation(libs.tink.android)
    implementation(libs.bouncycastle)
    implementation(libs.serialization.json)
    ksp(libs.room3.compiler)
    kspAndroidTest(libs.room3.compiler)

    hostSqlite(libs.androidx.sqlite.bundled.jvm)
    kspTest(libs.room3.compiler)
    testImplementation(testFixtures(project(":parser")))
    testImplementation(libs.junit4)
    testImplementation(libs.turbine)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.junit.rule)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.androidx.test.ext.junit)

    androidTestImplementation(testFixtures(project(":parser")))
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(libs.turbine)
    androidTestImplementation(libs.coroutines.test)
    androidTestImplementation(libs.androidx.uiautomator)
}
