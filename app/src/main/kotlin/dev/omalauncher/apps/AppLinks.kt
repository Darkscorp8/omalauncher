package dev.omalauncher.apps

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.content.res.Resources
import android.content.res.XmlResourceParser
import androidx.annotation.WorkerThread
import androidx.core.net.toUri
import dev.omalauncher.search.TextIntent
import org.xmlpull.v1.XmlPullParser
import java.io.IOException

data class AppLink(
    val schemes: List<String>,
    val hosts: List<String>,
    val paths: List<String>,
)

@WorkerThread
class AppLinks(
    private val context: Context,
) {
    private val pm: PackageManager = context.packageManager

    fun opens(
        pkg: String,
        url: String,
    ): Boolean = resolves(Intent(Intent.ACTION_VIEW, url.toUri()), pkg)

    fun takes(pkg: String): List<TextIntent> = TextIntent.entries.filter { resolves(Intent(it.action).setType(it.type), pkg) }

    private fun resolves(
        intent: Intent,
        pkg: String,
    ): Boolean =
        pm.queryIntentActivities(intent.setPackage(pkg), PackageManager.MATCH_DEFAULT_ONLY).any { it.activityInfo.exported }

    fun links(pkg: String): List<AppLink> {
        val app = context.createPackageContext(pkg, 0)
        val manifests = 1 + app.applicationInfo.splitSourceDirs.orEmpty().size
        return (1..MAX_ASSET_COOKIES)
            .asSequence()
            .mapNotNull { cookie -> manifestOf(pkg, app.assets, cookie) }
            .take(manifests)
            .flatMap { manifest -> manifest.use { read(it, app.resources) } }
            .distinct()
            .toList()
    }

    private fun manifestOf(
        pkg: String,
        assets: AssetManager,
        cookie: Int,
    ): XmlResourceParser? {
        val xml =
            try {
                assets.openXmlResourceParser(cookie, "AndroidManifest.xml")
            } catch (_: IOException) {
                return null
            }
        while (xml.eventType != XmlPullParser.START_TAG && xml.eventType != XmlPullParser.END_DOCUMENT) xml.next()
        if (xml.eventType == XmlPullParser.START_TAG && xml.getAttributeValue(null, "package") == pkg) return xml
        xml.close()
        return null
    }

    private fun read(
        xml: XmlResourceParser,
        resources: Resources,
    ): List<AppLink> {
        val out = LinkedHashSet<AppLink>()
        var views = false
        val schemes = LinkedHashSet<String>()
        val hosts = LinkedHashSet<String>()
        val paths = LinkedHashSet<String>()

        fun attribute(id: Int): String? {
            val at = (0 until xml.attributeCount).firstOrNull { xml.getAttributeNameResource(it) == id } ?: return null
            val resource = xml.getAttributeResourceValue(at, 0)
            return if (resource == 0) xml.getAttributeValue(at) else runCatching { resources.getString(resource) }.getOrNull()
        }
        while (xml.next() != XmlPullParser.END_DOCUMENT) {
            if (xml.eventType == XmlPullParser.START_TAG) {
                when (xml.name) {
                    "intent-filter" -> {
                        views = false
                        schemes.clear()
                        hosts.clear()
                        paths.clear()
                    }
                    "action" -> if (attribute(android.R.attr.name) == Intent.ACTION_VIEW) views = true
                    "data" -> {
                        attribute(android.R.attr.scheme)?.let(schemes::add)
                        attribute(android.R.attr.host)?.let(hosts::add)
                        attribute(android.R.attr.path)?.let(paths::add)
                        attribute(android.R.attr.pathPrefix)?.let { paths += "$it*" }
                        attribute(android.R.attr.pathPattern)?.let(paths::add)
                    }
                }
            } else if (xml.eventType == XmlPullParser.END_TAG && xml.name == "intent-filter" && views && schemes.isNotEmpty()) {
                out += AppLink(schemes.toList(), hosts.toList(), paths.toList())
            }
        }
        return out.toList()
    }

    private companion object {
        const val MAX_ASSET_COOKIES = 256
    }
}
