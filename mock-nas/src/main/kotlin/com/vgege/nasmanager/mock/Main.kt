package com.vgege.nasmanager.mock

import java.net.InetAddress

fun main(args: Array<String>) {
    val port = args.firstOrNull()?.toInt() ?: 8443
    MockNas().start(InetAddress.getByName("0.0.0.0"), port)
    println("NAS simulado en el puerto $port. Usuario: ${MockNas.USERNAME}. Clave API: ${MockNas.API_KEY}")
    println("Desde el emulador de Android, el servidor es 10.0.2.2.")
    Thread.currentThread().join()
}
