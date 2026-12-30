package dev.omalauncher.apps

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.drawable.Drawable
import android.util.Log
import androidx.annotation.WorkerThread
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.InputStream

class IconPack private constructor(
    val packageName: String,
    private val res: Resources,
    private val filter: AppFilter,
) {
    fun drawable(
        component: ComponentName,
        densityDpi: Int,
    ): Drawable? = filter.drawable(component.packageName, component.className)?.let { drawableNamed(it, densityDpi) }

    fun covers(component: ComponentName): Cover = coverOf(filter.drawable(component.packageName, component.className)) { drawableId(it) != 0 }

    fun entries(): List<PackEntry> = filter.entries()

    fun drawableNamed(
        name: String,
        densityDpi: Int,
    ): Drawable? {
        val id = drawableId(name).takeIf { it != 0 } ?: return null
        return runCatching { res.getDrawableForDensity(id, densityDpi, null) }.getOrNull()
    }

    @Suppress("DiscouragedApi") // Packs name their drawables in appfilter.xml; there are no ids to go by.
    private fun drawableId(name: String) = res.getIdentifier(name, "drawable", packageName)

    companion object {
        private const val TAG = "iconpack"

        private val ACTIONS = listOf("org.adw.launcher.THEMES", "com.novalauncher.THEME")

        fun installed(context: Context): List<Pair<String, String>> {
            val pm = context.packageManager
            return ACTIONS
                .flatMap { action -> runCatching { pm.queryIntentActivities(Intent(action), 0) }.getOrDefault(emptyList()) }
                .map { it.activityInfo.applicationInfo }
                .distinctBy { it.packageName }
                .map { it.packageName to pm.getApplicationLabel(it).toString() }
                .sortedBy { it.second.lowercase() }
        }

        @WorkerThread
        fun load(
            context: Context,
            packageName: String,
        ): IconPack? {
            val res =
                try {
                    context.packageManager.getResourcesForApplication(packageName)
                } catch (_: PackageManager.NameNotFoundException) {
                    return null
                }
            val names = HashMap<String, String>()
            try {
                if (!readAppfilter(res, packageName, names)) return null
            } catch (e: Exception) {
                Log.w(TAG, "cannot read $packageName's appfilter.xml", e)
                return null
            }
            return IconPack(packageName, res, AppFilter(names))
        }

        private fun readAppfilter(
            res: Resources,
            packageName: String,
            into: MutableMap<String, String>,
        ): Boolean {
            @Suppress("DiscouragedApi")
            val id = res.getIdentifier("appfilter", "xml", packageName)
            if (id != 0) {
                val parser = res.getXml(id)
                try {
                    readAppfilter(parser, into)
                } finally {
                    parser.close()
                }
            } else {
                val input = runCatching { res.assets.open("appfilter.xml") }.getOrNull() ?: return false
                readAssetFilter(input, into)
            }
            return true
        }

        internal fun readAssetFilter(
            input: InputStream,
            into: MutableMap<String, String>,
            parserFactory: () -> XmlPullParser = { XmlPullParserFactory.newInstance().newPullParser() },
        ) {
            input.buffered().use {
                val parser = parserFactory()
                parser.setInput(it, null)
                readAppfilter(parser, into)
            }
        }

        private fun readAppfilter(
            parser: XmlPullParser,
            into: MutableMap<String, String>,
        ) {
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType != XmlPullParser.START_TAG || parser.name != "item") continue
                val (pkg, cls) = appfilterComponent(parser.getAttributeValue(null, "component") ?: continue) ?: continue
                val drawable = parser.getAttributeValue(null, "drawable")?.takeIf { it.isNotBlank() } ?: continue
                into.putIfAbsent("$pkg/$cls", drawable)
                into.putIfAbsent(pkg, drawable)
            }
        }

        internal fun coverOf(
            drawable: String?,
            exists: (String) -> Boolean,
        ): Cover =
            when {
                drawable == null -> Cover.NOT_IN_PACK
                exists(drawable) -> Cover.COVERED
                else -> Cover.FAILED
            }

        private fun trimStart(value: String, from: Int, to: Int): Int {
            var start = from
            while (start < to && value[start].isWhitespace()) start++
            return start
        }

        private fun trimEnd(value: String, from: Int, to: Int): Int {
            var end = to
            while (end > from && value[end - 1].isWhitespace()) end--
            return end
        }

        fun appfilterComponent(value: String): Pair<String, String>? {
            var start = trimStart(value, 0, value.length)
            var end = trimEnd(value, start, value.length)
            val prefix = "ComponentInfo{"
            if (end - start >= prefix.length && value.startsWith(prefix, start)) start += prefix.length
            if (end > start && value[end - 1] == '}') end--
            val slash = value.indexOf('/', start)
            if (slash < start || slash >= end) return null
            val pkgStart = trimStart(value, start, slash)
            val pkgEnd = trimEnd(value, pkgStart, slash)
            val clsStart = trimStart(value, slash + 1, end)
            val clsEnd = trimEnd(value, clsStart, end)
            if (pkgStart == pkgEnd || clsStart == clsEnd) return null
            val pkg = value.substring(pkgStart, pkgEnd)
            val cls = value.substring(clsStart, clsEnd)
            return pkg to if (cls.startsWith('.')) pkg + cls else cls
        }
    }
}

enum class Cover { COVERED, NOT_IN_PACK, FAILED }

data class PackEntry(
    val packageName: String,
    val className: String,
    val drawable: String,
)

internal class AppFilter(
    private val names: Map<String, String>,
) {
    fun drawable(
        packageName: String,
        className: String,
    ): String? = names["$packageName/$className"] ?: names[packageName]

    fun entries(): List<PackEntry> =
        names.mapNotNull { (key, drawable) ->
            val slash = key.indexOf('/')
            if (slash < 0) null else PackEntry(key.substring(0, slash), key.substring(slash + 1), drawable)
        }
}

class IconPacks(
    private val context: Context,
) {
    private val loaded = HashMap<String, IconPack>()

    @WorkerThread
    @Synchronized
    fun get(packageName: String): IconPack? =
        loaded[packageName] ?: IconPack.load(context, packageName)?.also { loaded[packageName] = it }

    @Synchronized
    fun forget(packageName: String) {
        loaded.remove(packageName)
    }
}
