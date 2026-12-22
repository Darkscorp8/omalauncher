package dev.omalauncher.search

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import dev.omalauncher.system.openUrl
import java.net.URLEncoder

object SearchUrls {
    class Engine(
        val name: String,
        val template: String,
    )

    const val GOOGLE = "https://www.google.com/search?q={q}"

    val ENGINES =
        listOf(
            Engine("DuckDuckGo", "https://duckduckgo.com/?q={q}"),
            Engine("Google", GOOGLE),
            Engine("Bing", "https://www.bing.com/search?q={q}"),
            Engine("Brave", "https://search.brave.com/search?q={q}"),
            Engine("Yandex", "https://yandex.com/search/?text={q}"),
        )

    const val GOOGLE_AI = "https://www.google.com/search?udm=50&q={q}"

    val AI_ENGINES =
        listOf(
            Engine("Google AI", GOOGLE_AI),
            Engine("Perplexity", "https://www.perplexity.ai/search?q={q}"),
            Engine("ChatGPT", "https://chatgpt.com/?q={q}"),
        )

    private val URL_WITH_SCHEME = Regex("^https?://\\S+$", RegexOption.IGNORE_CASE)
    private val BARE_HOST = Regex("^[a-zA-Z0-9-]+(?:\\.[a-zA-Z0-9-]+)+(?::\\d{1,5})?(?:/\\S*)?$")

    fun detectUrl(query: String): String? {
        val q = query.trim()
        if (q.isEmpty() || q.any(Char::isWhitespace)) return null
        if (URL_WITH_SCHEME.matches(q)) return q
        if (BARE_HOST.matches(q)) {
            val host = q.substringBefore('/').substringBefore(':')
            val tld = host.substringAfterLast('.')
            if (tld.length >= 2 && tld.any(Char::isLetter)) return "https://$q"
        }
        return null
    }

    fun nameOf(
        template: String,
        presets: List<Engine>,
    ): String? = presets.firstOrNull { it.template == template.trim() }?.name ?: template.takeIf(::isTemplate)?.substringAfter("//")?.substringBefore('/')?.removePrefix("www.")

    fun isTemplate(template: String): Boolean {
        val t = template.trim()
        return "{q}" in t && (t.startsWith("https://", ignoreCase = true) || t.startsWith("http://", ignoreCase = true))
    }

    fun buildWebSearchUrl(
        template: String,
        query: String,
    ): String? {
        val t = template.trim()
        val q = query.trim()
        if (q.isEmpty() || !isTemplate(t)) return null
        val encoded = URLEncoder.encode(q, Charsets.UTF_8.name())
        return t.replace("{q}", encoded)
    }

    fun openWebSearch(
        context: Context,
        template: String,
        query: String,
        browserPkg: String? = null,
    ): Boolean {
        val url = buildWebSearchUrl(template, query) ?: return false
        val pkg = browserPkg?.trim()?.takeIf { it.isNotEmpty() }
        if (pkg != null) {
            val intent = Intent(Intent.ACTION_VIEW, url.toUri()).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(intent)
                return true
            } catch (_: ActivityNotFoundException) {
            }
        }
        return context.openUrl(url)
    }
}
