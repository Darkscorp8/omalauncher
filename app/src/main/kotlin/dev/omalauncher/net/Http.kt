package dev.omalauncher.net

import dev.omalauncher.system.readUpTo
import dev.omalauncher.widgets.lang.Pins
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

fun openHttp(
    url: String,
    connectTimeout: Int = 15_000,
    readTimeout: Int = 30_000,
): HttpURLConnection =
    (URL(url).openConnection() as HttpURLConnection).also {
        it.connectTimeout = connectTimeout
        it.readTimeout = readTimeout
    }

/**
 * Trusts only the certificate whose SHA-256 is [pin] (normalized, see [Pins]), whoever signed it and
 * whatever host it names, so a server on the LAN with a certificate of its own, at any of its
 * addresses, is reachable and nothing else answering there is. A different certificate fails the
 * handshake with a message that says the SHA-256 it had.
 */
fun HttpsURLConnection.pin(pin: String) {
    sslSocketFactory = pinnedSocketFactory(pin)
    // The handshake checked the certificate; its names don't matter.
    hostnameVerifier = HostnameVerifier { _, _ -> true }
}

/** Android reuses a pinned connection only with the same factory. */
private val pinnedFactories = ConcurrentHashMap<String, SSLSocketFactory>()

fun pinnedSocketFactory(pin: String): SSLSocketFactory = pinnedFactories.getOrPut(pin) { pinnedFactory(pin) }

private fun pinnedFactory(pin: String): SSLSocketFactory {
    val trust =
        object : X509TrustManager {
            override fun checkClientTrusted(
                chain: Array<out X509Certificate>,
                authType: String,
            ) = throw CertificateException("no client certificates")

            override fun checkServerTrusted(
                chain: Array<out X509Certificate>,
                authType: String,
            ) {
                val had = Pins.of((chain.firstOrNull() ?: throw CertificateException("no certificate")).encoded)
                if (had != pin) throw CertificateException("the server's certificate isn't the pinned one; its SHA-256 is $had")
            }

            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
        }
    return SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), SecureRandom()) }.socketFactory
}

private const val MAX_TEXT_BYTES = 1024 * 1024

suspend fun httpText(
    url: String,
    connectTimeout: Int = 5_000,
    readTimeout: Int = 8_000,
): String =
    suspendCancellableCoroutine { waiting ->
        val io = Dispatchers.IO.asExecutor()
        val c = openHttp(url, connectTimeout, readTimeout)
        c.setRequestProperty("User-Agent", "Omalauncher (Android launcher)")
        waiting.invokeOnCancellation { io.execute { c.disconnect() } }
        io.execute {
            waiting.resumeWith(
                runCatching {
                    try {
                        if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode} for ${c.url.host}")
                        val bytes = c.inputStream.use { it.readUpTo(MAX_TEXT_BYTES + 1) }
                        if (bytes.size > MAX_TEXT_BYTES) throw IOException("the response is over 1 MB")
                        String(bytes, Charsets.UTF_8)
                    } finally {
                        c.disconnect()
                    }
                },
            )
        }
    }

fun httpGet(
    url: String,
    connectTimeout: Int = 10_000,
    readTimeout: Int = 20_000,
): ByteArray {
    val c = openHttp(url, connectTimeout, readTimeout)
    c.useCaches = false
    try {
        if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode} for $url")
        return c.inputStream.use { it.readBytes() }
    } finally {
        c.disconnect()
    }
}
