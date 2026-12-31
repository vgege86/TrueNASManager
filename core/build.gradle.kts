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
