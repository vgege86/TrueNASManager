# Software de terceros

NAS Manager incluye estas librerías, todas con licencias compatibles con la GPL-3.0. Cada una conserva la suya.

| Librería | Licencia |
|---|---|
| AndroidX, Jetpack Compose y Material Components | Apache 2.0 |
| Kotlin, kotlinx.coroutines y kotlinx.serialization | Apache 2.0 |
| OkHttp y Okio | Apache 2.0 |
| Tink, Guava ListenableFuture, Error Prone annotations y JSpecify | Apache 2.0 |
| KotlinCrypto y KyberKotlin | Apache 2.0 |
| AndroidSVG | Apache 2.0 |
| ConnectBot termlib (con libvterm, MIT) y simplesocks | Apache 2.0 |
| ConnectBot sshlib | BSD de 3 cláusulas |
| ConnectBot jbcrypt | ISC |
| SLF4J | MIT |

Las versiones exactas están en `gradle/libs.versions.toml` y se pueden listar con
`./gradlew :app:dependencies --configuration releaseRuntimeClasspath`.
