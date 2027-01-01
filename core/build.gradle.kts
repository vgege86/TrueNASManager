import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }

dependencies {
    api(libs.coroutines.core)
    api(libs.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.sshlib)

    testImplementation(project(":mock-nas"))
    testImplementation(libs.junit)
    testImplementation(libs.sshd.core)
    testImplementation(libs.eddsa)
    testRuntimeOnly(libs.slf4j.nop)
}

// Most of them spend their time waiting for the simulated NAS.
tasks.test {
    maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)
    // So that the simulated one can have files with accents, wherever this runs.
    environment("LC_ALL", "C.UTF-8")
}
