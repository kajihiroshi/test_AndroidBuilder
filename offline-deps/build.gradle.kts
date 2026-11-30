import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URI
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

fun Configuration.preferStable() = resolutionStrategy.componentSelection.all {
    if ("${candidate.group}:${candidate.module}" in dynamicModules && preRelease.matches(candidate.version)) {
        reject("pre-release")
    }
}

/** Copies variant attributes (build type, usage, Android JVM, ...) from an existing configuration. */
fun Configuration.copyAttributesFrom(src: Configuration) {
    val from = src.attributes
    attributes {
        from.keySet().forEach { key ->
            @Suppress("UNCHECKED_CAST")
            val k = key as Attribute<Any>
            attribute(k, from.getAttribute(k)!!)
        }
    }
}

fun causes(e: Throwable): String = generateSequence(e) { it.cause }
    .mapNotNull { it.message?.lineSequence()?.firstOrNull()?.trim() }
    .distinct().joinToString(" <- ")

// ------------------------------------------------------------ downloadAll task
// Every library is resolved in its own detached configuration, so a conflict
// or a missing artifact only affects that one library.

class Job(val label: String, val templates: List<String>, val deps: () -> List<Dependency>)

// Gradle's latest.release gives up when the newest version is a pre-release that we
// reject, so find the newest stable version ourselves from maven-metadata.xml.
val metadataRepos = listOf(
    "https://dl.google.com/android/maven2",
    "https://repo.maven.apache.org/maven2",
    "https://plugins.gradle.org/m2",
)

fun versionKey(v: String): List<BigInteger> =
    Regex("\\d+").findAll(v).map { it.value.toBigInteger() }.toList()

val versionOrder = Comparator<String> { a, b ->
    val ka = versionKey(a); val kb = versionKey(b)
    for (i in 0 until minOf(ka.size, kb.size)) {
        val c = ka[i].compareTo(kb[i]); if (c != 0) return@Comparator c
    }
    ka.size.compareTo(kb.size)
}

val plainVersion = Regex("\\d+(\\.\\d+)*")

/**
 * Newest stable version across ALL repositories (a repository can hold an outdated
 * copy, e.g. Google Maven only has KSP 1.5.x). Plain numeric versions such as
 * "2.3.4" win over suffixed builds such as "0.8.0-0.6.x-compat".
 */
fun newestStable(group: String, name: String): String? {
    val versions = mutableSetOf<String>()
    for (repo in metadataRepos) {
        try {
            val url = URI("$repo/${group.replace('.', '/')}/$name/maven-metadata.xml").toURL()
            val conn = url.openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000; conn.readTimeout = 30_000
            if (conn.responseCode != 200) continue
            val xml = conn.inputStream.bufferedReader().use { it.readText() }
            Regex("<version>([^<]+)</version>").findAll(xml)
                .map { it.groupValues[1].trim() }
                .filterTo(versions) { !preRelease.matches(it) }
        } catch (e: Exception) {
            // ignore this repository
        }
    }
    val plain = versions.filter { plainVersion.matches(it) }
    return plain.ifEmpty { versions.toList() }.maxWithOrNull(versionOrder)
}

/** "group:name" -> "group:name:<newest stable>" (falls back to latest.release). */
val pinCache = mutableMapOf<String, String>()
fun pin(coord: String): String = pinCache.getOrPut(coord) {
    val (g, n) = coord.split(":")
    "$coord:${newestStable(g, n) ?: latest}"
}

tasks.register("downloadAll") {
    group = "offline"
    description = "Downloads all listed libraries and plugins and writes offline-versions.txt"
    notCompatibleWithConfigurationCache("resolves configurations at execution time")
    val reportFile = layout.buildDirectory.file("offline-versions.txt")

    doLast {
        val dh = project.dependencies
        val composeBom = pin("androidx.compose:compose-bom")
        val firebaseBom = pin("com.google.firebase:firebase-bom")
        val androidTemplates = listOf("debugCompileClasspath", "debugRuntimeClasspath")

        val jobs = mutableListOf<Job>()
        libraries.forEach { n -> jobs += Job(n, androidTemplates) { listOf(dh.create(pin(n))) } }
        composeLibraries.forEach { n ->
            jobs += Job(n, androidTemplates) { listOf(dh.platform(composeBom), dh.create(n)) }
        }
        firebaseLibraries.forEach { n ->
            jobs += Job(n, androidTemplates) { listOf(dh.platform(firebaseBom), dh.create(n)) }
        }
        unitTestLibraries.forEach { n ->
            jobs += Job(n, listOf("debugUnitTestRuntimeClasspath")) { listOf(dh.create(pin(n))) }
        }
        androidTestLibraries.forEach { n ->
            jobs += Job(n, listOf("debugAndroidTestRuntimeClasspath")) { listOf(dh.create(pin(n))) }
        }
        jobs += Job("androidx.compose.ui:ui-test-junit4", listOf("debugAndroidTestRuntimeClasspath")) {
            listOf(dh.platform(composeBom), dh.create("androidx.compose.ui:ui-test-junit4"))
        }
        processorLibraries.forEach { n ->
            jobs += Job(n, listOf("processors")) { listOf(dh.create(pin(n))) }
        }
        pluginsLatest.forEach { id ->
            jobs += Job(id, listOf("gradlePlugins")) { listOf(dh.create(pin("$id:$id.gradle.plugin"))) }
        }
        pluginsKotlin.forEach { id ->
            jobs += Job(id, listOf("gradlePlugins")) { listOf(dh.create("$id:$id.gradle.plugin:$kotlinVersion")) }
        }

        val declare = sortedMapOf<String, String>()   // what to write in build files
        val everything = sortedSetOf<String>()        // all downloaded modules
        val failed = sortedMapOf<String, String>()

        jobs.forEachIndexed { i, job ->
            val errors = linkedSetOf<String>()
            for (t in job.templates) {
                val conf = configurations.detachedConfiguration(*job.deps().toTypedArray())
                conf.copyAttributesFrom(configurations.getByName(t))
                conf.preferStable()
                try {
                    val view = conf.incoming.artifactView { lenient(true) }
                    view.files.files
                    view.artifacts.failures.forEach { errors += "$t: ${causes(it)}" }
                } catch (e: Exception) {
                    errors += "$t: ${causes(e)}"
                }
                try {
                    val result = conf.incoming.resolutionResult
                    result.allDependencies.filterIsInstance<UnresolvedDependencyResult>().forEach {
                        errors += "$t: ${it.attempted.displayName}: ${causes(it.failure)}"
                    }
                    result.allComponents.forEach { c: ResolvedComponentResult ->
                        val v = c.moduleVersion ?: return@forEach
                        if (v.group.isNotEmpty()) everything += "${v.group}:${v.name}:${v.version}"
                    }
                    result.root.dependencies.forEach { d ->
                        if (d is org.gradle.api.artifacts.result.ResolvedDependencyResult) {
                            val v = d.selected.moduleVersion ?: return@forEach
                            val key = if (v.name.endsWith(".gradle.plugin")) "plugin ${v.group}" else "${v.group}:${v.name}"
                            declare[key] = v.version
                        }
                    }
                } catch (e: Exception) {
                    errors += "$t: ${causes(e)}"
                }
            }
            if (errors.isEmpty()) {
                println("[${i + 1}/${jobs.size}] OK      ${job.label}")
            } else {
                failed[job.label] = errors.joinToString(" | ")
                println("[${i + 1}/${jobs.size}] FAILED: ${job.label}: ${failed[job.label]}")
            }
        }

        val libs = declare.filterKeys { !it.startsWith("plugin ") }
        val plugins = declare.filterKeys { it.startsWith("plugin ") }
        val text = buildString {
            appendLine("OFFLINE LIBRARY VERSIONS")
            appendLine("Use exactly these versions in projects on the offline PC.")
            appendLine("AGP 9.5.1, Kotlin $kotlinVersion, Gradle ${gradle.gradleVersion}, compileSdk 36")
            appendLine("Compose / Firebase libraries: declare the BOM version below and no version on each library.")
            appendLine()
            appendLine("== Gradle plugins: id(\"<id>\") version \"<version>\" (${plugins.size}) ==")
            plugins.forEach { (k, v) -> appendLine("${k.removePrefix("plugin ")} $v") }
            appendLine()
            appendLine("== Libraries (${libs.size}) ==")
            libs.forEach { (k, v) -> appendLine("$k:$v") }
            appendLine()
            appendLine("== Failed to download (${failed.size}) ==")
            failed.forEach { (k, v) -> appendLine("$k -> $v") }
            appendLine()
            appendLine("== All downloaded modules incl. transitive (${everything.size}) ==")
            everything.forEach { appendLine(it) }
        }
        val out = reportFile.get().asFile
        out.parentFile.mkdirs()
        out.writeText(text)
        println("Declared: ${declare.size}, all modules: ${everything.size}, failed: ${failed.size}")
        println("Report: $out")
    }
}
