package com.vgege.nasmanager.core.rpc

import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface

private val MAC = Regex("([0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2}")

/** What a network card looks for while the computer is off: six FF and its own address 16 times. */
fun magicPacket(mac: String): ByteArray {
    require(MAC.matches(mac)) { "Not a MAC address: $mac" }
    val address = mac.split(':').map { it.toInt(16).toByte() }.toByteArray()
    return ByteArray(6) { -1 } + ByteArray(96) { address[it % 6] }
}

fun isMac(text: String) = MAC.matches(text) && text != "00:00:00:00:00:00"

/** Blocks. Nothing tells whether it got there, and only works from the network the NAS is in. */
fun wakeOnLan(macs: Collection<String>) {
    val own = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
        .flatMap { it.interfaceAddresses }.mapNotNull { it.broadcast }
    var sent = false
    var problem: IOException? = null
    DatagramSocket().use { socket ->
        socket.broadcast = true
        for (target in (own + InetAddress.getByName("255.255.255.255")).distinct()) {
            for (packet in macs.map(::magicPacket)) {
                // Any of them may get lost.
                repeat(3) {
                    try {
                        socket.send(DatagramPacket(packet, packet.size, target, 9))
                        sent = true
                    } catch (e: IOException) {
                        problem = e
                    }
                }
            }
        }
    }
    if (!sent) throw problem ?: IOException("No network")
}
