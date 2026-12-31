package com.vgege.nasmanager.core.rpc

import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSession
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

data class CertificateInfo(
    val sha256: String,
    val subject: String,
    val issuer: String,
    val notAfterMillis: Long,
)

/** The server's certificate is neither trusted by the system nor the one the user accepted. */
class UntrustedCertificateException(
    val certificate: CertificateInfo,
    /** True when the user had accepted a different certificate for this server. */
    val changed: Boolean,
) : Exception("Untrusted certificate ${certificate.sha256}")

fun X509Certificate.sha256Fingerprint(): String =
    MessageDigest.getInstance("SHA-256").digest(encoded).joinToString(":") { "%02X".format(it) }

private fun X509Certificate.toInfo() = CertificateInfo(
    sha256Fingerprint(),
    subjectX500Principal.name,
    issuerX500Principal.name,
    notAfter.time,
)

/**
 * Accepts certificates the system trusts, plus the single one whose fingerprint the user confirmed.
 * TrueNAS ships with a self-signed certificate issued to "localhost", so a confirmed certificate is
 * accepted whatever its host name says: the fingerprint is a stronger check than the name.
 */
internal class PinningTls(private val pinnedSha256: String?) {
    @Volatile
    var rejected: CertificateInfo? = null
        private set

    private val system: X509TrustManager = TrustManagerFactory
        .getInstance(TrustManagerFactory.getDefaultAlgorithm())
        .apply { init(null as KeyStore?) }
        .trustManagers.filterIsInstance<X509TrustManager>().first()

    val trustManager = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
            system.checkClientTrusted(chain, authType)

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            if (chain.isNotEmpty() && isPinned(chain[0])) return
            try {
                system.checkServerTrusted(chain, authType)
            } catch (e: CertificateException) {
                rejected = chain.firstOrNull()?.toInfo()
                throw e
            }
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = system.acceptedIssuers
    }

    val socketFactory: SSLSocketFactory =
        SSLContext.getInstance("TLS").apply { init(null, arrayOf(trustManager), null) }.socketFactory

    fun hostnameVerifier(default: HostnameVerifier) = HostnameVerifier { host: String, session: SSLSession ->
        val leaf = session.peerCertificates.firstOrNull() as? X509Certificate
        when {
            leaf == null -> false
            isPinned(leaf) -> true
            default.verify(host, session) -> true
            else -> {
                rejected = leaf.toInfo()
                false
            }
        }
    }

    private fun isPinned(certificate: X509Certificate) =
        pinnedSha256 != null && certificate.sha256Fingerprint().equals(pinnedSha256, ignoreCase = true)
}
