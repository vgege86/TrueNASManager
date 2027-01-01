package com.vgege.nasmanager.mock

import java.net.InetAddress

fun main(args: Array<String>) {
    val port = args.firstOrNull()?.toInt() ?: 8443
    val release = args.getOrNull(1)?.let(Release::valueOf) ?: Release.V25_10
    MockNas(release).start(InetAddress.getByName("0.0.0.0"), port)
    println("NAS simulado ($release) en el puerto $port. Usuario: ${MockNas.USERNAME}. Clave API: ${MockNas.API_KEY}")
    val ssh = MockSsh("0.0.0.0", 2222)
    println("SSH en el puerto ${ssh.port}, con la contraseña ${MockSsh.PASSWORD}. Ficheros en ${ssh.root}")
    println("Desde el emulador de Android, el servidor es 10.0.2.2.")
    Thread.currentThread().join()
}
