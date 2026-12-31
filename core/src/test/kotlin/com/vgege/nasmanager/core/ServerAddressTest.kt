package com.vgege.nasmanager.core

import com.vgege.nasmanager.core.rpc.ServerAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerAddressTest {
    @Test
    fun `accepts what people paste`() {
        mapOf(
            "nas.local" to ServerAddress("nas.local", 443),
            " 192.168.1.5:444 " to ServerAddress("192.168.1.5", 444),
            "https://nas/ui/dashboard" to ServerAddress("nas", 443),
            "fd00::1" to ServerAddress("fd00::1", 443),
            "[fd00::1]:8443" to ServerAddress("fd00::1", 8443),
        ).forEach { (text, expected) -> assertEquals(text, expected, ServerAddress.parse(text)) }
    }

    @Test
    fun `rejects plain http and nonsense`() {
        listOf("", "http://nas", "nas:abc", "nas:70000", "mi nas", "a@b").forEach { assertNull(it, ServerAddress.parse(it)) }
    }
}
