package nl.stouthart.tweakerz

import android.content.Context
import android.provider.Settings
import java.io.IOException
import java.util.Base64

/**
 * A system setting: its namespace (global, secure or system), name and value, as `settings list` gives them. Or a
 * system [PROPERTY], as getprop gives them.
 */
internal data class Setting(val ns: String, val key: String, val value: String)

internal val NAMESPACES = listOf("global", "secure", "system")
internal const val PROPERTY = "property"

private val KEY = Regex("""[A-Za-z0-9_.:-]+""")

/** A property's name, as setprop takes one: no "." at either end, nor two in a row. */
private val PROPERTY_KEY = Regex("""[A-Za-z0-9_:@-]+(\.[A-Za-z0-9_:@-]+)*""")

/** Every setting, read by the shell: apps may read few since Android 12. Fails as a whole when a list can't be read. */
private const val LIST =
    "set -o pipefail; for ns in global secure system; do settings list \$ns | sed \"s|^|\$ns |\" || exit; done"

/** Every system property the shell may read. */
private const val PROPERTIES = "set -o pipefail; getprop | sed 's/^/$PROPERTY /'"

/** A change the shell refused, as an invalid value or a property it may not set: a second try would fail alike. */
internal class Refused(message: String) : IOException(message)

/** The settings of every namespace and the system properties, and changing them. Each blocks while it works. */
internal object SystemSettings {
    fun read(context: Context): List<Setting> = listed(output(context, LIST, "settings list"))

    fun properties(context: Context): List<Setting> = listed(output(context, PROPERTIES, "getprop"))

    /**
     * What [script], [what] for its error, printed. Not when cut off: a list with its end missing would show the
     * settings past the cut as gone.
     */
    private fun output(context: Context, script: String, what: String): String {
        val result = Wireless.run(context, script)
        if (result.exit != 0) throw IOException(reason(result.err) ?: "$what: exit ${result.exit}")
        if (result.cut) throw IOException("$what: more output than Tweakerz keeps")
        return result.out
    }

    /**
     * [value] for [key] in [ns], or deletes it for null: a global or secure one by the app itself, with the
     * permission it has, at once; a system one, one the app may not change, and one to delete, by the shell. A
     * property by setprop; it can't be deleted, so null empties it, as getprop shows one that was never set.
     * What it was is read right before, in the same step, for Undo: the list may be older than its last change.
     */
    fun put(context: Context, ns: String, key: String, value: String?): Change {
        if (value != null) putOwn(context, ns, key, value)?.let { return it }
        val k = quote(key)
        val command = when {
            ns == PROPERTY -> "getprop $k && setprop $k ${quote(value.orEmpty())}"
            value == null -> "settings get $ns $k && settings delete $ns $k >/dev/null" // putString would keep it
            else -> "settings get $ns $k && settings put $ns $k ${quote(value)}"
        }
        val result = Wireless.run(context, command)
        if (result.exit != 0) {
            throw Refused(reason(result.err) ?: "${if (ns == PROPERTY) "setprop" else "settings"}: exit ${result.exit}")
        }
        val was = result.out.removeSuffix("\n")
        return Change(ns, key, if (ns == PROPERTY) was else valueOf(was)) // A property never set reads as empty
    }

    /** As put, by the app itself; null where it may not read or write [key] there: the shell may. */
    private fun putOwn(context: Context, ns: String, key: String, value: String): Change? {
        val resolver = context.contentResolver
        return try {
            when (ns) {
                "global" -> Settings.Global.getString(resolver, key).let { was ->
                    Change(ns, key, was).takeIf { Settings.Global.putString(resolver, key, value) }
                }
                "secure" -> Settings.Secure.getString(resolver, key).let { was ->
                    Change(ns, key, was).takeIf { Settings.Secure.putString(resolver, key, value) }
                }
                else -> null
            }
        } catch (e: RuntimeException) { // Refused: the shell may
            null
        }
    }
}

/** A change made in a list, to Undo: the setting or property [key] in [ns], and what it was [then]; null for none. */
internal data class Change(val ns: String, val key: String, val then: String?)

/** [changes] as one line of text to keep, each field in base64: a value may hold anything, and prefs are XML. */
internal fun kept(changes: List<Change>) = changes.joinToString(";") { change ->
    listOfNotNull(change.ns, change.key, change.then).joinToString(",") {
        Base64.getEncoder().encodeToString(it.toByteArray())
    }
}

/** What [kept] made, back as changes: those it can't read left out. */
internal fun changes(kept: String): List<Change> = kept.split(';').filter { it.isNotEmpty() }.mapNotNull { line ->
    val fields = try {
        line.split(',').map { String(Base64.getDecoder().decode(it)) }
    } catch (e: IllegalArgumentException) {
        return@mapNotNull null
    }
    when (fields.size) {
        2 -> Change(fields[0], fields[1], null)
        3 -> Change(fields[0], fields[1], fields[2])
        else -> null
    }
}

private val THROWN = Regex("""^[\w.$]+(?:Exception|Error): (.+)""")

/**
 * What the shell said went wrong, [err], in short: the message of an exception a command as `settings` prints with all
 * its stack, as "Invalid value: 2 for setting: accelerometer_rotation"; else its first line. Null when it said nothing.
 */
internal fun reason(err: String): String? {
    val lines = err.lines().map { it.trim() }.filter { it.isNotEmpty() }
    return lines.firstNotNullOfOrNull { THROWN.find(it)?.groupValues?.get(1) } ?: lines.firstOrNull()
}

/** "null", as `settings list` shows a setting without a value, as null. */
internal fun valueOf(s: String?) = s.takeUnless { it == "null" }

/**
 * The shell's list, a line per setting with its namespace first, as settings, by name; or a line per property, as
 * "property [name]: [value]". A line that doesn't start with a name and "=", or a property's "[name]: [", goes on the
 * value before of the same kind: a value over more lines, as JSON, whose lines may hold a "=" of their own.
 */
internal fun listed(out: String): List<Setting> {
    val list = ArrayList<Setting>()
    for (line in out.lines()) {
        val ns = line.substringBefore(' ', "")
        val rest = line.substringAfter(' ')
        val name = when (ns) {
            in NAMESPACES -> rest.substringBefore('=', "").takeIf(KEY::matches)
            PROPERTY -> if (rest.startsWith('[') && "]: [" in rest) rest.substring(1, rest.indexOf("]: [")) else null
            else -> continue
        }
        if (name != null) {
            list += Setting(ns, name, if (ns == PROPERTY) rest.substringAfter("]: [") else rest.substringAfter('='))
        } else if (list.lastOrNull()?.ns == ns) {
            list[list.lastIndex] = list.last().let { it.copy(value = it.value + "\n" + rest) }
        }
    }
    return list.map { if (it.ns == PROPERTY) it.copy(value = it.value.removeSuffix("]")) else it }.sortedWith(BY_NAME)
}

/** Settings in the list's order: by name, then namespace. */
internal val BY_NAME = compareBy<Setting>({ it.key.lowercase() }, { it.ns })

/** The settings in [ns], or all for null, whose name or value holds [query]: those it's in the name of first. */
internal fun matching(all: List<Setting>, query: String, ns: String?): List<Setting> {
    val q = query.trim()
    // In one pass, keeping the list's order within each: it is by name already
    val (names, rest) = all.filter { ns == null || it.ns == ns }.partition { it.key.contains(q, true) }
    return names + rest.filter { it.value.contains(q, true) }
}

/**
 * [query] as a new setting's name, or a new property's for [ns] [PROPERTY]: where it could be one, and nothing in
 * [ns] (any, for null) has it.
 */
internal fun newKey(all: List<Setting>, query: String, ns: String?): String? {
    val q = query.trim()
    if (!(if (ns == PROPERTY) PROPERTY_KEY else KEY).matches(q)) return null
    return q.takeIf { all.none { it.key == q && (ns == null || it.ns == ns) } }
}

/** [s] as one word for the shell, whatever it holds. */
internal fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"
