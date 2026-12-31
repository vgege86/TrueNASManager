package com.vgege.nasmanager.core.rpc

data class ServerAddress(val host: String, val port: Int) {
    companion object {
        /** Understands what people paste: `nas.local`, `192.168.1.5:444`, `https://nas/ui/`, `[fd00::1]:443`. */
        fun parse(text: String): ServerAddress? {
            val trimmed = text.trim()
            if (trimmed.startsWith("http://", ignoreCase = true)) return null
            val authority = trimmed.substringAfter("://").substringBefore('/')
            val (host, port) = when {
                authority.startsWith("[") ->
                    authority.substringAfter('[').substringBefore(']') to authority.substringAfter(']').removePrefix(":")
                authority.count { it == ':' } > 1 -> authority to ""
                else -> authority.substringBefore(':') to authority.substringAfter(':', "")
            }
            if (host.isEmpty() || host.any { it.isWhitespace() || it in "@?#" }) return null
            val number = if (port.isEmpty()) 443 else port.toIntOrNull() ?: return null
            return if (number in 1..65535) ServerAddress(host, number) else null
        }
    }
}
