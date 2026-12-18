package nl.stouthart.tweakerz

import android.content.Context
import android.provider.Settings
import java.io.IOException

/**
 * A system setting: its namespace (global, secure or system), name and value, as `settings list` gives them. Or, for
 * Find changes, a [PROPERTY] or a device_config [FLAG], as getprop and device_config give them.
 */
internal data class Setting(val ns: String, val key: String, val value: String)

internal val NAMESPACES = listOf("global", "secure", "system")
internal const val PROPERTY = "property"
internal const val FLAG = "flag"

private val KEY = Regex("""[A-Za-z0-9_.:-]+""")
private val FLAG_KEY = Regex("""[A-Za-z0-9_.:@/-]+""") // Its namespace too: "runtime/flag"

/** Every setting, read by the shell: apps may read few since Android 12. Fails as a whole when a list can't be read. */
private const val LIST =
    "set -o pipefail; for ns in global secure system; do settings list \$ns | sed \"s|^|\$ns |\" || exit; done"

/** The settings of every namespace, and changing them. Each blocks while it works. */
internal object SystemSettings {
    fun read(context: Context): List<Setting> = listed(output(context, LIST, "settings list"))

    /** Find changes' snapshot: every setting, property and flag, as dump.sh lists them. */
    fun dump(context: Context): List<Setting> {
        val script = context.resources.openRawResource(R.raw.dump).bufferedReader().use { it.readText() }
        return listed(output(context, script, "dump"))
    }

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
     * [value] for [key] in [ns]: a global or secure one by the app itself, with the permission it has, at once; a
     * system one, or one the app may not change, by the shell.
     */
    fun put(context: Context, ns: String, key: String, value: String) {
        val resolver = context.contentResolver
        val done = try {
            when (ns) {
                "global" -> Settings.Global.putString(resolver, key, value)
                "secure" -> Settings.Secure.putString(resolver, key, value)
                else -> false
            }
        } catch (e: RuntimeException) { // Refused: the shell may
            false
        }
        if (done) return
        val result = Wireless.run(context, "settings put $ns ${quote(key)} ${quote(value)}")
        if (result.exit != 0) throw IOException(reason(result.err) ?: "settings put: exit ${result.exit}")
    }

    /**
     * Puts back each of [changes] as it was, as [put] does: those it can by the app itself, the rest, and those it
     * deletes, by one script for the shell. Gives those that didn't go, empty when all did.
     */
    fun putAll(context: Context, changes: List<Change>): Set<Change> {
        val resolver = context.contentResolver
        val rest = changes.filterNot {
            try {
                if (it.then == null) false // putString would keep it, without a value
                else when (it.ns) {
                    "global" -> Settings.Global.putString(resolver, it.key, it.then)
                    "secure" -> Settings.Secure.putString(resolver, it.key, it.then)
                    else -> false
                }
            } catch (e: RuntimeException) { // Refused: the shell may
                false
            }
        }
        if (rest.isEmpty()) return emptySet()
        val script = rest.mapIndexed { i, change ->
            "${command(change.ns, change.key, change.then)} >/dev/null 2>&1 || echo $i"
        }.joinToString("\n")
        return failedChanges(rest, output(context, script, "settings put"))
    }
}

/** Those of [attempted] that [out] gives by their place, as a name can be in more than one namespace. */
internal fun failedChanges(attempted: List<Change>, out: String): Set<Change> =
    out.lineSequence().filter { it.isNotBlank() }.map { line ->
        line.toIntOrNull()?.let { attempted.getOrNull(it) } ?: throw IOException("Invalid settings result: $line")
    }.toSet()

/** The shell's command that puts [value] for [key] in [ns], or deletes it for null. */
private fun command(ns: String, key: String, value: String?) =
    if (value == null) "settings delete $ns ${quote(key)}" else "settings put $ns ${quote(key)} ${quote(value)}"

/**
 * A setting that changed, in the list or since Find changes' snapshot: what it is [now] and what it was [then]; null
 * for none.
 */
internal data class Change(val ns: String, val key: String, val now: String?, val then: String?) {
    /** Undo puts it back: all but Wireless debugging's own, which Tweakerz turns on to read and write. */
    val undoable get() = !(ns == "global" && key == Wireless.ADB_WIFI_ENABLED)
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
 * What changed from [before] to [after], two of Find changes' snapshots, by name: as a [Change] whose [Change.then]
 * is what it was, null for one that's new. A setting without a value is as one that's gone.
 */
internal fun changed(before: List<Setting>, after: List<Setting>): List<Change> {
    val was = before.associate { (it.ns to it.key) to valueOf(it.value) }
    val now = after.associate { (it.ns to it.key) to valueOf(it.value) }
    return (was.keys + now.keys).mapNotNull { (ns, key) ->
        val (then, value) = was[ns to key] to now[ns to key]
        if (then == value) null else Change(ns, key, value, then)
    }.sortedWith(compareBy({ it.key.lowercase() }, { it.ns }))
}

/**
 * The shell's list, a line per setting with its namespace first, as settings, by name; dump.sh's properties and flags
 * too. A line that doesn't start with a name and "=", or a property's "[name]: [", goes on the value before of the
 * same kind: a value over more lines, as JSON, whose lines may hold a "=" of their own.
 */
internal fun listed(out: String): List<Setting> {
    val list = ArrayList<Setting>()
    for (line in out.lines()) {
        val ns = line.substringBefore(' ', "")
        val rest = line.substringAfter(' ')
        val name = when (ns) {
            in NAMESPACES -> rest.substringBefore('=', "").takeIf(KEY::matches)
            FLAG -> rest.substringBefore('=', "").takeIf(FLAG_KEY::matches)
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
    return all.filter { (ns == null || it.ns == ns) && (it.key.contains(q, true) || it.value.contains(q, true)) }
        .sortedBy { !it.key.contains(q, true) }
}

/** The [changes] in [ns], or all for null, whose name or values hold [query]: those it's in the name of first. */
internal fun matchingChanges(changes: List<Change>, query: String, ns: String?): List<Change> {
    val q = query.trim()
    return changes.filter {
        (ns == null || it.ns == ns) && (it.key.contains(q, true) || it.now.orEmpty().contains(q, true) ||
            it.then.orEmpty().contains(q, true))
    }.sortedBy { !it.key.contains(q, true) }
}

/** [query] as a new setting's name: where it could be one, and no setting in [ns] (any, for null) has it. */
internal fun newKey(all: List<Setting>, query: String, ns: String?): String? {
    val q = query.trim()
    if (!KEY.matches(q)) return null
    return q.takeIf { all.none { it.key == q && (ns == null || it.ns == ns) } }
}

/** [s] as one word for the shell, whatever it holds. */
internal fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"
