// Stand-alone helper build. It is never built into an app: it only downloads
// commonly used Android libraries and Gradle plugins into the Gradle cache so
// they can be used on an offline PC. Run: gradle downloadAll --no-configuration-cache
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

rootProject.name = "offline-deps"
