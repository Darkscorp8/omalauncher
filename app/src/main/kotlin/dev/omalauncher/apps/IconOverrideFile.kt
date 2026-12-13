package dev.omalauncher.apps

import dev.omalauncher.theme.Toml

sealed interface IconOverride {
    data class Image(val file: String) : IconOverride

    data class FromPack(val pack: String, val drawable: String) : IconOverride
}

class IconOverrideFile private constructor(
    private val tables: List<Map<String, Any>>,
    private val extra: Map<String, Any>,
    private val hasImage: (String) -> Boolean,
    val applied: Map<String, IconOverride>,
    val problems: List<String>,
) {
    fun lookup(key: String): IconOverride? = applied[key]

    fun imageNames(): Set<String> = tables.mapNotNullTo(HashSet()) { it[IMAGE] as? String }

    fun with(
        key: String,
        override: IconOverride,
    ): IconOverrideFile {
        val table = tableOf(key, override)
        val at = tables.indexOfFirst { it[APP] == key }
        return rebuild(if (at < 0) tables + listOf(table) else tables.toMutableList().also { it[at] = table })
    }

    fun without(key: String): IconOverrideFile = rebuild(tables.filterNot { it[APP] == key })

    fun absent(present: Set<String>): List<String> =
        tables
            .mapNotNull { it[APP] as? String }
            .distinct()
            .filter { it !in present }
            .map { "icon override for an app that isn't here: $it (kept in overrides.toml)" }

    fun render(): String =
        Toml.write(
            linkedMapOf<String, Any>(VERSION_KEY to VERSION.toDouble()).apply {
                putAll(extra)
                if (tables.isNotEmpty()) put(ICON, tables)
            },
            HEADER,
        )

    private fun rebuild(next: List<Map<String, Any>>) = of(next, extra, hasImage)

    class NewerVersion(
        val version: Int,
    ) : Exception("version $version")

    class Unreadable(
        message: String,
    ) : Exception(message)

    companion object {
        const val VERSION = 1
        const val FILE = "overrides.toml"

        private const val HEADER =
            "# Icons chosen for single apps (Settings > Style > Icons). Entries the launcher cannot use stay here;\n" +
                "# errors.txt next to this file says why.\n\n"
        private const val VERSION_KEY = "version"
        private const val ICON = "icon"
        private const val APP = "app"
        private const val IMAGE = "image"
        private const val PACK = "pack"
        private const val DRAWABLE = "drawable"

        private val COMPONENT = Regex("[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+(@[0-9]+)?")
        private val PACKAGE = Regex("[A-Za-z0-9_.]+")
        private val RESOURCE = Regex("[A-Za-z0-9_]+")

        val EMPTY = of(emptyList(), emptyMap()) { false }

        fun parse(
            text: String,
            hasImage: (String) -> Boolean,
        ): IconOverrideFile {
            val table = Toml.parse(text)
            val version = (table[VERSION_KEY] as? Double)?.toInt() ?: VERSION
            if (version > VERSION) throw NewerVersion(version)
            val icons = table[ICON]
            if (icons != null && (icons !is List<*> || icons.any { it !is Map<*, *> })) {
                throw Unreadable("icon must be [[icon]] tables, one per app")
            }
            @Suppress("UNCHECKED_CAST")
            val tables = (icons as? List<Map<String, Any>>).orEmpty()
            return of(tables, table.filterKeys { it != VERSION_KEY && it != ICON }, hasImage)
        }

        fun of(
            tables: List<Map<String, Any>>,
            extra: Map<String, Any>,
            hasImage: (String) -> Boolean,
        ): IconOverrideFile {
            val applied = LinkedHashMap<String, IconOverride>()
            val problems = ArrayList<String>()
            tables.forEachIndexed { i, table ->
                val app = table[APP] as? String
                val label = if (app != null) "icon override for $app" else "icon override #${i + 1}"
                when (val read = read(table, hasImage)) {
                    is Read.Bad -> problems += "$label: ${read.problem}"
                    is Read.Good ->
                        if (read.key in applied) problems += "$label: given twice; the first one is used" else applied[read.key] = read.override
                }
            }
            return IconOverrideFile(tables, extra, hasImage, applied, problems)
        }

        fun tableOf(
            key: String,
            override: IconOverride,
        ): Map<String, Any> =
            linkedMapOf<String, Any>(APP to key).apply {
                when (override) {
                    is IconOverride.Image -> put(IMAGE, override.file)
                    is IconOverride.FromPack -> {
                        put(PACK, override.pack)
                        put(DRAWABLE, override.drawable)
                    }
                }
            }

        fun validKey(key: String) = COMPONENT.matches(key)

        private sealed interface Read {
            class Good(val key: String, val override: IconOverride) : Read

            class Bad(val problem: String) : Read
        }

        private fun read(
            table: Map<String, Any>,
            hasImage: (String) -> Boolean,
        ): Read {
            val key = table[APP] as? String ?: return Read.Bad("needs app = \"package/class\"")
            if (!validKey(key)) return Read.Bad("app is not a package/class")
            val image = table[IMAGE] as? String
            val pack = table[PACK] as? String
            val drawable = table[DRAWABLE] as? String
            return when {
                image != null && (pack != null || drawable != null) -> Read.Bad("has both image and pack; give one")
                image != null ->
                    when {
                        !IconImages.isStoredName(image) -> Read.Bad("image \"$image\" is not an image the launcher stored")
                        !hasImage(image) -> Read.Bad("image \"$image\" is missing from icons/images")
                        else -> Read.Good(key, IconOverride.Image(image))
                    }
                pack == null && drawable == null -> Read.Bad("needs image, or pack and drawable")
                pack == null || drawable == null -> Read.Bad("pack and drawable go together")
                !PACKAGE.matches(pack) -> Read.Bad("pack \"$pack\" is not a package name")
                !RESOURCE.matches(drawable) -> Read.Bad("drawable \"$drawable\" is not a resource name")
                else -> Read.Good(key, IconOverride.FromPack(pack, drawable))
            }
        }
    }
}
