package dev.omalauncher.widgets

import android.content.Context
import dev.omalauncher.linux.ShellResult
import dev.omalauncher.net.LocalNetwork
import dev.omalauncher.net.TrafficCategory
import dev.omalauncher.net.TrafficDecision
import dev.omalauncher.net.TrafficPolicyEngine
import dev.omalauncher.net.openHttp
import dev.omalauncher.net.pin
import dev.omalauncher.system.blockingIo
import dev.omalauncher.system.readUpTo
import dev.omalauncher.widgets.lang.Pins
import dev.omalauncher.widgets.runtime.SourceSharingPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.HttpsURLConnection

private const val MAX_HTTP_BYTES = 1 shl 20

internal const val HTTP_TOO_BIG = "the response is over 1 MB, more than a widget reads"

private const val MAX_REDIRECTS = 5

private val REDIRECTS = setOf(301, 302, 303, 307, 308)

internal class WidgetHttp(
    private val context: Context,
    private val policy: () -> TrafficPolicyEngine,
) {
    suspend fun request(
        url: String,
        headers: Map<String, String>,
        timeoutSeconds: Int,
        body: ByteArray?,
        method: String,
        pin: String?,
        allowUrl: (String) -> Boolean,
        checkRedirectShareable: Boolean = false,
        recordHop: (String) -> Unit = {},
        skipPolicyCheck: Boolean = false,
        sourceKey: String? = null,
    ): ShellResult {
        if (!skipPolicyCheck) {
            val decision = policy().evaluate(TrafficCategory.WIDGETS, sourceKey = sourceKey)
            if (decision is TrafficDecision.Deferred) {
                val isWrite = body != null || !method.equals("GET", ignoreCase = true)
                val suffix = if (isWrite) ": write not replayed" else ""
                return ShellResult("", "deferred (${policy().deferReasonText(decision.reason)})$suffix", -1)
            }
        }
        val current = AtomicReference<HttpURLConnection?>()
        val aborted = AtomicBoolean(false)
        fun request(): ShellResult {
            if (!url.startsWith("https://") && !url.startsWith("http://")) return ShellResult("", "not an http(s) URL: $url", -1)
            val pinned =
                pin?.let {
                    if (!url.startsWith("https://")) return ShellResult("", "pin: needs an https:// URL: $url", -1)
                    Pins.normalize(it) ?: return ShellResult("", "pin: isn't a SHA-256 (64 hex digits): $it", -1)
                }
            var transferredBytes = 0L
            try {
                var target = URL(url)
                var sendMethod = if (body != null) method else "GET"
                var sendBody = body
                // Followed here rather than by HttpURLConnection, which would take the widget's headers (an API key, a
                // secret) along to whatever server a redirect names: they go only to the server the widget wrote out.
                repeat(MAX_REDIRECTS + 1) {
                    if (!allowUrl(target.toString())) return ShellResult("", "permission denied for ${origin(target)}", -1)
                    val connection = openHttp(target.toString(), timeoutSeconds * 1000, timeoutSeconds * 1000)
                    current.set(connection)
                    try {
                        if (aborted.get()) throw IOException("the request was cancelled")
                        connection.instanceFollowRedirects = false
                        if (pinned != null) (connection as HttpsURLConnection).pin(pinned)
                        connection.setRequestProperty("User-Agent", "omalauncher-widgets")
                        if (origin(target) == origin(URL(url))) headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
                        connection.requestMethod = sendMethod
                        // A DELETE usually has no body, and some servers refuse one.
                        if (sendBody != null && (sendMethod != "DELETE" || sendBody.isNotEmpty())) {
                            connection.doOutput = true
                            connection.setFixedLengthStreamingMode(sendBody.size)
                            connection.outputStream.use { it.write(sendBody) }
                            transferredBytes += sendBody.size.toLong()
                        }
                        val code = connection.responseCode
                        val location = connection.getHeaderField("Location")
                        if (code in REDIRECTS && location != null) {
                            // The pin is for this one server; wherever else it points isn't known to be it.
                            if (pinned != null) return ShellResult("", "a pinned request was redirected (to $location), not followed", -1)
                            val next = redirect(code, target, URL(target, location), sendMethod, sendBody)
                            if (checkRedirectShareable && !SourceSharingPolicy.isEligibleRedirect(target.toString(), next.url.toString(), pinned)) {
                                throw NonShareableRedirectException()
                            }
                            recordHop(next.url.toString())
                            target = next.url
                            sendMethod = next.method
                            sendBody = next.body
                            return@repeat
                        }
                        val stream = if (code >= 400) connection.errorStream else connection.inputStream
                        val bytes = stream?.use { it.readUpTo(MAX_HTTP_BYTES + 1) } ?: ByteArray(0)
                        transferredBytes += bytes.size.toLong()
                        if (bytes.size > MAX_HTTP_BYTES) return ShellResult("", HTTP_TOO_BIG, -1)
                        val text = String(bytes, Charsets.UTF_8)
                        return if (code in 200..299) ShellResult(text.trimEnd(), "", code) else ShellResult(text.trimEnd(), connection.responseMessage.orEmpty(), code)
                    } finally {
                        connection.disconnect()
                    }
                }
                return ShellResult("", "too many redirects", -1)
            } catch (e: IOException) {
                if (aborted.get()) throw e
                return ShellResult("", listOfNotNull(e.message ?: e.toString(), LocalNetwork.hint(context, url)).joinToString("; "), -1)
            } catch (e: IllegalArgumentException) {
                // A header Android won't send: an empty name, a line break or a control character in one.
                return ShellResult("", "a header can't be sent: ${e.message ?: e}", -1)
            } finally {
                if (transferredBytes > 0L) {
                    policy().recordBytes(TrafficCategory.WIDGETS, transferredBytes)
                }
            }
        }
        return if (body == null) {
            blockingIo(abort = {
                aborted.set(true)
                current.get()?.disconnect()
            }) { request() }
        } else {
            withContext(Dispatchers.IO) { request() }
        }
    }
}

internal class NonShareableRedirectException : Exception()

internal class Redirect(
    val url: URL,
    val method: String,
    val body: ByteArray?,
)

internal fun origin(u: URL) = Triple(u.protocol, u.host.lowercase(), if (u.port == -1) u.defaultPort else u.port)

/** As browsers do: https://fetch.spec.whatwg.org/#http-redirect-fetch */
internal fun redirect(
    code: Int,
    from: URL,
    to: URL,
    method: String,
    body: ByteArray?,
): Redirect {
    if (to.protocol != "https" && to.protocol != "http") throw IOException("redirected to a URL that isn't http(s), not followed")
    if (from.protocol == "https" && to.protocol == "http") throw IOException("redirected from https to http (${to.host}), not followed")
    if (code == 303 || (code == 301 || code == 302) && method == "POST") return Redirect(to, "GET", null)
    if (body != null && body.isNotEmpty() && origin(to) != origin(from)) throw IOException("redirected to another server (${to.host}), which would get the request's body: not followed")
    return Redirect(to, method, body)
}
