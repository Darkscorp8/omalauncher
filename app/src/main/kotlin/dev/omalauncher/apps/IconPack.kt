package dev.omalauncher.apps

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.content.res.XmlResourceParser
import android.graphics.drawable.Drawable
import android.util.Log
import androidx.annotation.WorkerThread
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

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
                val parser = appfilter(res, packageName) ?: return null
                try {
                    readAppfilter(parser, names)
                } finally {
                    (parser as? XmlResourceParser)?.close()
                }
            } catch (e: Exception) {
                Log.w(TAG, "cannot read $packageName's appfilter.xml", e)
                return null
            }
            return IconPack(packageName, res, AppFilter(names))
        }

        private fun appfilter(
            res: Resources,
            packageName: String,
        ): XmlPullParser? {
            @Suppress("DiscouragedApi")
            val id = res.getIdentifier("appfilter", "xml", packageName)
            if (id != 0) return res.getXml(id)
            val text = runCatching { res.assets.open("appfilter.xml").use { it.readBytes() } }.getOrNull() ?: return null
            return XmlPullParserFactory.newInstance().newPullParser().apply { setInput(text.inputStream(), null) }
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

        fun appfilterComponent(value: String): Pair<String, String>? {
            val inner = value.trim().removePrefix("ComponentInfo{").removeSuffix("}")
            val pkg = inner.substringBefore('/', "").trim()
            val cls = inner.substringAfter('/', "").trim()
            if (pkg.isEmpty() || cls.isEmpty()) return null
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
