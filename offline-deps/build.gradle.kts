import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.UnresolvedDependencyResult

plugins {
    // Same versions as the DeviceInfo app, so variants resolve the same way.
    id("com.android.application") version "9.5.1"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.0"
}

android {
    namespace = "com.example.offlinedeps"
    compileSdk = 36
    defaultConfig {
        minSdk = 24
        targetSdk = 36
    }
}

val kotlinVersion = "2.4.0"
val latest = "latest.release"

// ---------------------------------------------------------------- Libraries
// Resolved at their newest stable version (pre-releases are rejected below).
val libraries = listOf(
    // Kotlin
    "org.jetbrains.kotlinx:kotlinx-coroutines-core",
    "org.jetbrains.kotlinx:kotlinx-coroutines-android",
    "org.jetbrains.kotlinx:kotlinx-serialization-json",
    "org.jetbrains.kotlinx:kotlinx-datetime",
    "org.jetbrains.kotlinx:kotlinx-collections-immutable",
    // AndroidX
    "androidx.core:core-ktx",
    "androidx.core:core-splashscreen",
    "androidx.appcompat:appcompat",
    "androidx.activity:activity-ktx",
    "androidx.activity:activity-compose",
    "androidx.fragment:fragment-ktx",
    "androidx.lifecycle:lifecycle-runtime-ktx",
    "androidx.lifecycle:lifecycle-runtime-compose",
    "androidx.lifecycle:lifecycle-viewmodel-ktx",
    "androidx.lifecycle:lifecycle-viewmodel-compose",
    "androidx.lifecycle:lifecycle-livedata-ktx",
    "androidx.lifecycle:lifecycle-process",
    "androidx.lifecycle:lifecycle-service",
    "androidx.navigation:navigation-compose",
    "androidx.navigation:navigation-fragment-ktx",
    "androidx.navigation:navigation-ui-ktx",
    "androidx.room:room-runtime",
    "androidx.room:room-ktx",
    "androidx.room:room-paging",
    "androidx.datastore:datastore",
    "androidx.datastore:datastore-preferences",
    "androidx.work:work-runtime-ktx",
    "androidx.paging:paging-runtime-ktx",
    "androidx.paging:paging-compose",
    "androidx.recyclerview:recyclerview",
    "androidx.constraintlayout:constraintlayout",
    "androidx.constraintlayout:constraintlayout-compose",
    "androidx.cardview:cardview",
    "androidx.coordinatorlayout:coordinatorlayout",
    "androidx.swiperefreshlayout:swiperefreshlayout",
    "androidx.viewpager2:viewpager2",
    "androidx.preference:preference-ktx",
    "androidx.browser:browser",
    "androidx.biometric:biometric",
    "androidx.camera:camera-core",
    "androidx.camera:camera-camera2",
    "androidx.camera:camera-lifecycle",
    "androidx.camera:camera-view",
    "androidx.media3:media3-exoplayer",
    "androidx.media3:media3-ui",
    "androidx.media3:media3-session",
    "androidx.security:security-crypto",
    "androidx.startup:startup-runtime",
    "androidx.webkit:webkit",
    "androidx.window:window",
    "androidx.exifinterface:exifinterface",
    "androidx.annotation:annotation",
    "androidx.collection:collection-ktx",
    "androidx.hilt:hilt-navigation-compose",
    "androidx.hilt:hilt-work",
    "androidx.compose.material3.adaptive:adaptive",
    // Google / Firebase
    "com.google.android.material:material",
    "com.google.android.gms:play-services-location",
    "com.google.android.gms:play-services-maps",
    "com.google.android.gms:play-services-auth",
    "com.google.mlkit:barcode-scanning",
    "com.google.code.gson:gson",
    "com.google.accompanist:accompanist-permissions",
    // Dependency injection
    "com.google.dagger:hilt-android",
    "io.insert-koin:koin-android",
    "io.insert-koin:koin-androidx-compose",
    // Networking
    "com.squareup.retrofit2:retrofit",
    "com.squareup.retrofit2:converter-gson",
    "com.squareup.retrofit2:converter-moshi",
    "com.squareup.retrofit2:converter-kotlinx-serialization",
    "com.squareup.okhttp3:okhttp",
    "com.squareup.okhttp3:logging-interceptor",
    "com.squareup.moshi:moshi",
    "com.squareup.moshi:moshi-kotlin",
    "io.ktor:ktor-client-core",
    "io.ktor:ktor-client-okhttp",
    "io.ktor:ktor-client-android",
    "io.ktor:ktor-client-content-negotiation",
    "io.ktor:ktor-serialization-kotlinx-json",
    // Images & animation
    "io.coil-kt:coil-compose",
    "io.coil-kt.coil3:coil-compose",
    "io.coil-kt.coil3:coil-network-okhttp",
    "com.github.bumptech.glide:glide",
    "com.airbnb.android:lottie",
    "com.airbnb.android:lottie-compose",
    // Logging
    "com.jakewharton.timber:timber",
)

// Compose libraries take their versions from the Compose BOM.
val composeLibraries = listOf(
    "androidx.compose.ui:ui",
    "androidx.compose.ui:ui-graphics",
    "androidx.compose.ui:ui-tooling",
    "androidx.compose.ui:ui-tooling-preview",
    "androidx.compose.ui:ui-test-manifest",
    "androidx.compose.foundation:foundation",
    "androidx.compose.animation:animation",
    "androidx.compose.material3:material3",
    "androidx.compose.material3:material3-window-size-class",
    "androidx.compose.material:material",
    "androidx.compose.material:material-icons-core",
    "androidx.compose.material:material-icons-extended",
    "androidx.compose.runtime:runtime-livedata",
)

val firebaseLibraries = listOf(
    "com.google.firebase:firebase-analytics",
    "com.google.firebase:firebase-messaging",
    "com.google.firebase:firebase-crashlytics",
    "com.google.firebase:firebase-auth",
    "com.google.firebase:firebase-firestore",
)

val unitTestLibraries = listOf(
    "junit:junit",
    "org.jetbrains.kotlinx:kotlinx-coroutines-test",
    "io.mockk:mockk",
    "org.mockito:mockito-core",
    "org.mockito.kotlin:mockito-kotlin",
    "com.google.truth:truth",
    "org.robolectric:robolectric",
    "app.cash.turbine:turbine",
    "androidx.arch.core:core-testing",
    "androidx.room:room-testing",
    "androidx.work:work-testing",
    "androidx.navigation:navigation-testing",
)

val androidTestLibraries = listOf(
    "androidx.test.ext:junit",
    "androidx.test.espresso:espresso-core",
    "androidx.test:runner",
    "androidx.test:rules",
    "androidx.test:core-ktx",
    "io.mockk:mockk-android",
)

// Annotation processors / KSP processors (normally added with ksp(...) or kapt(...)).
val processorLibraries = listOf(
    "androidx.room:room-compiler",
    "com.google.dagger:hilt-android-compiler",
    "com.google.dagger:hilt-compiler",
    "androidx.hilt:hilt-compiler",
    "com.squareup.moshi:moshi-kotlin-codegen",
    "com.github.bumptech.glide:ksp",
)

// Gradle plugins, as plugin markers "<id>:<id>.gradle.plugin" so plugins { id(...) } works offline.
val pluginsLatest = listOf(
    "com.google.devtools.ksp",
    "com.google.dagger.hilt.android",
    "androidx.room",
    "com.google.gms.google-services",
    "com.google.firebase.crashlytics",
    "androidx.navigation.safeargs.kotlin",
)
val pluginsKotlin = listOf( // must match the Kotlin version
    "org.jetbrains.kotlin.plugin.serialization",
    "org.jetbrains.kotlin.plugin.parcelize",
    "org.jetbrains.kotlin.android",
    "org.jetbrains.kotlin.kapt",
    "org.jetbrains.kotlin.plugin.compose",
)

// ------------------------------------------------------- Extra configurations

fun Configuration.jvmLibraryAttributes() = attributes {
    attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
    attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
    attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.EXTERNAL))
    attribute(
        TargetJvmEnvironment.TARGET_JVM_ENVIRONMENT_ATTRIBUTE,
        objects.named(TargetJvmEnvironment.STANDARD_JVM),
    )
}

// Declared in "...Deps" buckets, resolved through the matching resolvable configuration.
val processorDeps = configurations.dependencyScope("processorDeps")
val pluginDeps = configurations.dependencyScope("pluginDeps")

configurations.resolvable("processors") {
    extendsFrom(processorDeps.get())
    jvmLibraryAttributes()
}
configurations.resolvable("gradlePlugins") {
    extendsFrom(pluginDeps.get())
    jvmLibraryAttributes()
    attributes {
        attribute(
            org.gradle.api.attributes.plugin.GradlePluginApiVersion.GRADLE_PLUGIN_API_VERSION_ATTRIBUTE,
            objects.named(org.gradle.util.GradleVersion.current().version),
        )
    }
}

// Pick the newest *stable* version for everything requested as latest.release.
val dynamicModules = (libraries + unitTestLibraries + androidTestLibraries + processorLibraries +
    listOf("androidx.compose:compose-bom", "com.google.firebase:firebase-bom") +
    pluginsLatest.map { "$it:$it.gradle.plugin" }).toSet()
val preRelease = Regex("(?i).*(alpha|beta|rc|dev|eap|snapshot|preview|-m\\d+).*")

configurations.matching { it.isCanBeResolved }.configureEach {
    resolutionStrategy.componentSelection.all {
        val id = "${candidate.group}:${candidate.module}"
        if (id in dynamicModules && preRelease.matches(candidate.version)) reject("pre-release")
    }
}

dependencies {
    libraries.forEach { implementation("$it:$latest") }

    implementation(platform("androidx.compose:compose-bom:$latest"))
    composeLibraries.forEach { implementation(it) }
    androidTestImplementation(platform("androidx.compose:compose-bom:$latest"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")

    implementation(platform("com.google.firebase:firebase-bom:$latest"))
    firebaseLibraries.forEach { implementation(it) }

    unitTestLibraries.forEach { testImplementation("$it:$latest") }
    androidTestLibraries.forEach { androidTestImplementation("$it:$latest") }

    processorLibraries.forEach { add("processorDeps", "$it:$latest") }

    pluginsLatest.forEach { add("pluginDeps", "$it:$it.gradle.plugin:$latest") }
    pluginsKotlin.forEach { add("pluginDeps", "$it:$it.gradle.plugin:$kotlinVersion") }
}

// ------------------------------------------------------------ downloadAll task

tasks.register("downloadAll") {
    group = "offline"
    description = "Downloads all listed libraries and plugins and writes offline-versions.txt"
    notCompatibleWithConfigurationCache("resolves configurations at execution time")

    val names = listOf(
        "debugCompileClasspath", "debugRuntimeClasspath", "releaseRuntimeClasspath",
        "debugUnitTestRuntimeClasspath", "debugAndroidTestRuntimeClasspath",
        "processors", "gradlePlugins",
    )
    val reportFile = layout.buildDirectory.file("offline-versions.txt")

    doLast {
        val requested = sortedMapOf<String, String>()   // what you write in build.gradle.kts
        val everything = sortedSetOf<String>()           // all downloaded modules
        val failed = sortedSetOf<String>()

        for (name in names) {
            val conf = configurations.findByName(name)
            if (conf == null) { failed += "configuration $name not found"; continue }

            // Download every artifact (lenient: one bad library does not stop the rest).
            val view = conf.incoming.artifactView { lenient(true) }
            view.files.files
            view.artifacts.failures.forEach { failed += "$name: ${it.message?.lineSequence()?.first()}" }

            val result = conf.incoming.resolutionResult
            result.allDependencies.filterIsInstance<UnresolvedDependencyResult>().forEach {
                failed += "${it.attempted.displayName}: ${it.failure.message?.lineSequence()?.first()}"
            }
            result.allComponents.forEach { c: ResolvedComponentResult ->
                val v = c.moduleVersion ?: return@forEach
                if (v.group.isEmpty()) return@forEach
                everything += "${v.group}:${v.name}:${v.version}"
            }
            // Top-level (directly requested) modules with the version that was chosen.
            result.root.dependencies.forEach { d ->
                if (d is org.gradle.api.artifacts.result.ResolvedDependencyResult) {
                    val v = d.selected.moduleVersion ?: return@forEach
                    requested["${v.group}:${v.name}"] = v.version
                }
            }
        }

        val text = buildString {
            appendLine("OFFLINE LIBRARY VERSIONS")
            appendLine("Use exactly these versions in projects on the offline PC.")
            appendLine("AGP 9.5.1, Kotlin $kotlinVersion, Gradle ${gradle.gradleVersion}, compileSdk 36")
            appendLine()
            appendLine("== Libraries and plugins you can declare (${requested.size}) ==")
            requested.forEach { (k, v) -> appendLine("$k:$v") }
            appendLine()
            appendLine("== Failed to download (${failed.size}) ==")
            failed.forEach { appendLine(it) }
            appendLine()
            appendLine("== All downloaded modules incl. transitive (${everything.size}) ==")
            everything.forEach { appendLine(it) }
        }
        val out = reportFile.get().asFile
        out.parentFile.mkdirs()
        out.writeText(text)
        println("Declared: ${requested.size}, all modules: ${everything.size}, failed: ${failed.size}")
        failed.forEach { println("FAILED: $it") }
        println("Report: $out")
    }
}
