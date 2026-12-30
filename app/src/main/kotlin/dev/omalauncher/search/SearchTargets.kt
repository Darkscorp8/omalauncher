package dev.omalauncher.search

import dev.omalauncher.theme.Toml
import java.net.URLEncoder

enum class TargetKind(
    val wire: String,
) {
    SEARCH("search"),
    SEND("send"),
    PLACE("place"),
}

enum class TextIntent(
    val wire: String,
    val action: String,
    val extra: String,
    val type: String? = null,
) {
    SEARCH("search", "android.intent.action.SEARCH", "query"),
    SHARE("share", "android.intent.action.SEND", "android.intent.extra.TEXT", "text/plain"),
    PROCESS_TEXT("process-text", "android.intent.action.PROCESS_TEXT", "android.intent.extra.PROCESS_TEXT", "text/plain"),
    WEB_SEARCH("web-search", "android.intent.action.WEB_SEARCH", "query"),
    PLAY("play", "android.media.action.MEDIA_PLAY_FROM_SEARCH", "query"),
}

data class SearchTarget(
    val id: String,
    val name: String,
    val kind: TargetKind,
    val url: String?,
    val intent: TextIntent?,
    val pkg: String?,
    val web: String?,
    val names: List<String>,
    val codes: List<String>,
    val suggest: Boolean,
    val file: String,
) {
    val builtIn: Boolean get() = file == SearchTargets.BUILT_IN_FILE

    val webTemplate: String? get() = web ?: url?.takeIf(SearchUrls::isTemplate)

    fun reachable(installed: (String) -> Boolean): Boolean = pkg == null || installed(pkg)

    fun webUrl(query: String): String? {
        val template = webTemplate ?: return null
        return if (query.isBlank()) "https://" + template.substringAfter("://").substringBefore('/') else SearchTargets.fill(template, query)
    }
}

object SearchTargets {
    const val DIR = "search"
    const val BUILT_IN = "builtin.toml"
    const val BUILT_IN_FILE = "$DIR/$BUILT_IN"
    const val KEY = "target"
    const val PROBLEM_PREFIX = "$DIR/"

    val ID = Regex("^[a-z0-9][a-z0-9._-]*$")
    private val PACKAGE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")
    private val SCHEME = Regex("^([a-z][a-z0-9+.-]*):\\S+$", RegexOption.IGNORE_CASE)
    private val CODE = Regex("^[\\p{L}\\p{N}]+$")
    private val BLOCKED_SCHEMES = setOf("intent", "javascript", "file", "content", "data", "package", "android-app")
    private val KEYS = setOf("id", "name", "kind", "url", "intent", "package", "web", "names", "codes", "suggest")

    class Source(
        val file: String,
        val text: String,
    )

    class Loaded(
        val targets: List<SearchTarget>,
        val problems: List<String>,
    )

    private class Invalid(
        message: String,
    ) : Exception(message)

    private class LoadState(
        val problems: ArrayList<String> = ArrayList(),
        val tables: LinkedHashMap<String, Pair<String, Map<String, Any>>> = LinkedHashMap(),
        val valid: LinkedHashMap<String, SearchTarget> = LinkedHashMap(),
    )

    internal class PreparedBuiltIn(source: Source) {
        private val base = LoadState().also { append(listOf(source), it) }

        fun load(sources: List<Source>): Loaded {
            val state = LoadState(ArrayList(base.problems))
            append(sources, state, base)
            val targets = ArrayList<SearchTarget>(base.valid.size + state.valid.size)
            for ((id, target) in base.valid) {
                targets += state.valid[id] ?: target.copy(names = target.names.toList(), codes = target.codes.toList())
            }
            for ((id, target) in state.valid) if (id !in base.valid) targets += target
            state.problems += clashes(targets)
            return Loaded(targets, state.problems)
        }
    }

    fun load(sources: List<Source>): Loaded {
        val state = LoadState()
        append(sources, state)
        state.problems += clashes(state.valid.values)
        return Loaded(state.valid.values.toList(), state.problems)
    }

    private fun append(sources: List<Source>, state: LoadState, base: LoadState? = null) {
        val problems = state.problems
        val tables = state.tables
        val valid = state.valid
        for (source in sources) {
            for (table in read(source, problems)) {
                val id = (table["id"] as? String)?.trim()
                if (id == null || !ID.matches(id)) {
                    problems += "${source.file}: a [[$KEY]] needs an id of a-z, digits, dots and dashes; left out"
                    continue
                }
                (table.keys - KEYS).forEach { problems += "${source.file}: $id: $it isn't a key of a [[$KEY]]; ignored" }
                val merged = merge((tables[id] ?: base?.tables?.get(id))?.second, table)
                try {
                    valid[id] = decode(id, merged, source.file)
                    tables[id] = source.file to merged
                } catch (e: Invalid) {
                    problems += "${source.file}: $id: ${e.message}; ${if (id in valid || base?.valid?.containsKey(id) == true) "keeping it as it was" else "left out"}"
                }
            }
        }
    }

    fun read(
        source: Source,
        problems: MutableList<String>,
    ): List<Map<String, Any>> {
        val table =
            try {
                Toml.parse(source.text)
            } catch (e: Toml.Error) {
                problems += "${source.file}: ${e.message}; nothing in it was applied"
                return emptyList()
            }
        (table.keys - KEY).forEach { problems += "${source.file}: $it is outside a [[$KEY]]; ignored" }
        @Suppress("UNCHECKED_CAST")
        val targets = (table[KEY] as? List<*>)?.filterIsInstance<Map<*, *>>().orEmpty() as List<Map<String, Any>>
        if (targets.isEmpty()) problems += "${source.file}: no [[$KEY]] in it"
        return targets
    }

    private fun merge(
        base: Map<String, Any>?,
        own: Map<String, Any>,
    ): Map<String, Any> {
        if (base == null) return own
        val kept =
            when {
                "url" in own -> base - "intent"
                "intent" in own -> base - "url"
                else -> base
            }
        return kept + own
    }

    private fun decode(
        id: String,
        table: Map<String, Any>,
        file: String,
    ): SearchTarget {
        fun text(key: String): String? =
            table[key]?.let { value -> (value as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: throw Invalid("$key takes text in quotes") }

        fun words(key: String): List<String> {
            val value = table[key] ?: return emptyList()
            val list = (value as? List<*>)?.map { (it as? String)?.trim()?.lowercase() }
            if (list == null || list.any { it.isNullOrEmpty() }) throw Invalid("$key takes a list of words in quotes")
            return list.filterNotNull().distinct()
        }
        val name = text("name") ?: throw Invalid("needs a name")
        val kind = text("kind")?.let { word -> TargetKind.entries.firstOrNull { it.wire == word } ?: throw Invalid("kind takes ${oneOf(TargetKind.entries.map { it.wire })}") } ?: TargetKind.SEARCH
        val intent = text("intent")?.let { word -> TextIntent.entries.firstOrNull { it.wire == word } ?: throw Invalid("intent takes ${oneOf(TextIntent.entries.map { it.wire })}") }
        val url = text("url")
        val pkg = text("package")
        val web = text("web")
        if ((url == null) == (intent == null)) throw Invalid("needs either url or intent")
        if (intent != null && pkg == null) throw Invalid("intent needs package")
        if (url != null) linkProblem(url)?.let { throw Invalid("url $it") }
        if (web != null && !SearchUrls.isTemplate(web)) throw Invalid("web takes an https link with {q}")
        if (pkg != null && !PACKAGE.matches(pkg)) throw Invalid("package takes an Android package, such as \"org.videolan.vlc\"")
        val codes = words("codes")
        codes.firstOrNull { !CODE.matches(it) }?.let { throw Invalid("codes takes letters and digits only, not \"$it\"") }
        val suggest = table["suggest"]?.let { it as? Boolean ?: throw Invalid("suggest takes true or false") } ?: (pkg != null)
        return SearchTarget(id, name, kind, url, intent, pkg, web, (listOf(name.lowercase()) + words("names")).distinct(), codes, suggest, file)
    }

    fun linkProblem(url: String): String? {
        val scheme = SCHEME.matchEntire(url)?.groupValues?.get(1)?.lowercase()
        return when {
            "{q}" !in url -> "needs {q} where the text goes"
            scheme == null -> "takes a link such as \"https://example.com/search?q={q}\", without spaces"
            scheme in BLOCKED_SCHEMES -> "can't be a $scheme: link"
            else -> null
        }
    }

    private fun oneOf(words: List<String>) = "one of " + words.joinToString(", ") { "\"$it\"" }

    private fun clashes(targets: Collection<SearchTarget>): List<String> =
        targets
            .filter { !it.builtIn }
            .flatMap { target -> target.codes.map { it to target } }
            .groupBy({ it.first }, { it.second })
            .filterValues { it.size > 1 }
            .map { (code, owners) -> "${winner(owners).file}: !$code is a code of ${owners.joinToString(" and ") { it.id }}; ${winner(owners).id} has it" }

    private fun winner(owners: List<SearchTarget>) = owners.lastOrNull { !it.builtIn } ?: owners.first()

    fun fill(
        template: String,
        query: String,
    ): String = template.replace("{q}", URLEncoder.encode(query.trim(), Charsets.UTF_8.name()).replace("+", "%20"))

    class Found(
        val target: SearchTarget,
        val query: String,
    )

    fun find(
        text: String,
        targets: List<SearchTarget>,
        reachable: (SearchTarget) -> Boolean,
    ): Found? = byCode(text, targets) ?: byName(text, targets.filter(reachable))

    private fun byCode(
        text: String,
        targets: List<SearchTarget>,
    ): Found? {
        val words = text.trim().split(SPACES)
        val at = words.indexOfFirst { it.length > 1 && it[0] == '!' && ofCode(it.drop(1), targets) != null }
        if (at < 0) return null
        return Found(ofCode(words[at].drop(1), targets) ?: return null, words.filterIndexed { i, _ -> i != at }.joinToString(" "))
    }

    private fun ofCode(
        code: String,
        targets: List<SearchTarget>,
    ): SearchTarget? = targets.filter { code.lowercase() in it.codes }.takeIf { it.isNotEmpty() }?.let(::winner)

    private fun byName(
        text: String,
        targets: List<SearchTarget>,
    ): Found? {
        val typed = text.trim()
        return targets
            .flatMap { target -> target.names.map { it to target } }
            .filter { (name, _) -> typed.length > name.length && typed.startsWith(name, ignoreCase = true) && typed[name.length] in NAME_ENDS }
            .maxByOrNull { (name, _) -> name.length }
            ?.let { (name, target) -> Found(target, typed.drop(name.length).trimStart(*NAME_ENDS)) }
            ?.takeIf { it.query.isNotBlank() }
    }

    fun startingWith(
        code: String,
        targets: List<SearchTarget>,
    ): List<SearchTarget> {
        val typed = code.trim().lowercase()
        return targets.filter { target -> target.codes.any { it.startsWith(typed) } }
    }

    fun suggested(
        targets: List<SearchTarget>,
        off: List<String>,
        installed: (String) -> Boolean,
        score: (SearchTarget) -> Double,
    ): Map<TargetKind, List<SearchTarget>> {
        val disabled = off.toHashSet()
        return targets
            .filter { it.suggest && it.id !in disabled && it.reachable(installed) }
            .map { it to score(it) }
            .sortedByDescending { it.second }
            .groupBy({ it.first.kind }, { it.first })
            .toSortedMap()
    }

    fun idOf(
        name: String,
        taken: Set<String>,
    ): String {
        val base = name.trim().lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "target" }
        return generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base-$it" }.first { it !in taken }
    }

    fun encode(tables: List<Map<String, Any>>): String = Toml.write(linkedMapOf(KEY to tables))

    private val SPACES = Regex("\\s+")
    private val NAME_ENDS = charArrayOf(' ', ',', ':')
}
