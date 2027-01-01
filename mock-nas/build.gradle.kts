import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }

application { mainClass = "com.vgege.nasmanager.mock.MainKt" }

dependencies {
    api(libs.mockwebserver)
    api(libs.okhttp.tls)
    implementation(libs.serialization.json)
    implementation(libs.sshd.sftp)
    runtimeOnly(libs.slf4j.nop)
}
