import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
    application
}

// No toolchain block on purpose: Gradle would try to download a JDK.
// The JDK that runs Gradle (Android Studio's JBR) compiles the server.
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

application {
    mainClass.set("com.example.chat.server.ChatServerKt")
    applicationName = "chat-server"
}
