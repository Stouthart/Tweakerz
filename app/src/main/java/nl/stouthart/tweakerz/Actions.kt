package nl.stouthart.tweakerz

import android.content.Context
import java.util.Locale

/** Whether what an action says is good news, just what it found, or a failure: green, gray or red. */
internal enum class Kind { GOOD, PLAIN, BAD }

/** What an action says when it's done. */
internal class Said(val text: String, val kind: Kind)

/** Running an action from a fragment, and what it says of it. Each blocks while it runs. */
internal object Actions {
    /** [action] as the shell, $self set, and $app to [app]; measured if it's tagged so. */
    fun run(context: Context, action: Action, app: String?) = run(context,
        script(context.packageName, app, if (action.confirm) begun(action.commands) else action.commands),
        action.measure, action.confirm)

    /** [macro]'s [steps], one after another as one, up to the first that fails; measured whole if it's tagged so. */
    fun macro(context: Context, macro: Action, steps: List<Action>, app: String?) = run(context,
        script(context.packageName, app, chained(steps.map { it.commands to it.confirm }, macro.confirm)),
        macro.measure, macro.confirm || steps.any { it.confirm })

    /**
     * [script] as the shell, measured; a [confirm] one done when it takes the connection down once it has said
     * [BEGUN], as a reboot does: not when the connection drops before, during the steps ahead of it.
     */
    private fun run(context: Context, script: String, measure: Measure?, confirm: Boolean): Said {
        val result = try {
            Wireless.run(context, (if (confirm) "exec 3>&1\n" else "") + when (measure) {
                Measure.MEMORY -> measure(script, MEMORY, settle = 4)
                Measure.STORAGE -> measure(script, STORAGE, settle = 0)
                null -> script
            }, showTail = measure == null).let { if (confirm) Adb.Result(unbegun(it.out), it.err, it.exit, it.cut) else it }
        } catch (e: Adb.Dropped) {
            if (confirm && BEGUN in e.out.lines()) return Said(context.getString(R.string.done), Kind.GOOD)
            throw e
        }
        if (measure != null) return measured(context, result)
        if (result.exit != 0) return failed(context, result, result.out)
        val out = printed(result.out)
        return if (out.isEmpty()) Said(context.getString(R.string.done), Kind.GOOD) else Said(tail(out), Kind.PLAIN)
    }

    private fun measured(context: Context, result: Adb.Result): Said {
        val (exit, mb) = freed(result.out) ?: return failed(context, result)
        return when {
            exit != 0 -> Said(context.getString(R.string.failed_exit, exit), Kind.BAD)
            mb > 0 -> Said(context.getString(R.string.freed, mb), Kind.GOOD)
            else -> Said(context.getString(R.string.nothing_freed), Kind.PLAIN)
        }
    }

    /** "Failed (exit N)", then [out], what the command printed if it's worth showing, and its errors. */
    private fun failed(context: Context, result: Adb.Result, out: String = ""): Said {
        val status = context.getString(R.string.failed_exit, result.exit)
        val output = tail(listOf(printed(out), printed(result.err)).filter { it.isNotEmpty() }.joinToString("\n"))
        return Said(if (output.isEmpty()) status else "$status\n$output", Kind.BAD)
    }
}

/**
 * What a confirm action prints as it begins, on fd 3: the shell's own stdout, which [measure] doesn't silence. A
 * connection that drops after it counts as done.
 */
internal const val BEGUN = "tweakerz: confirmed action begun"

/** [commands] that say [BEGUN] first. */
internal fun begun(commands: String) = "echo '$BEGUN' >&3\n$commands"

/**
 * [steps], commands and whether each confirms, [chain]ed: the first that confirms says [BEGUN] as it begins; [whole],
 * a macro tagged so itself: the first step.
 */
internal fun chained(steps: List<Pair<String, Boolean>>, whole: Boolean): String {
    val first = if (whole) 0 else steps.indexOfFirst { it.second }
    return chain(steps.mapIndexed { i, (commands, _) -> if (i == first) begun(commands) else commands })
}

/** [out] without the line [BEGUN]. */
internal fun unbegun(out: String) = out.lines().filter { it != BEGUN }.joinToString("\n")

/** A sample for [measure], in kB: the memory available. */
internal const val MEMORY = "sed -n 's/^MemAvailable: *\\([0-9]*\\).*/\\1/p' /proc/meminfo"

/** A sample for [measure], in kB: the data partition's free space. */
internal const val STORAGE = "df -k /data | awk 'NR == 2 { print \$4 }'"

/**
 * [command] between two [sample]s, the second [settle] seconds after it, as memory settles; prints the first sample,
 * the command's exit code and the second. Its own output goes nowhere. In a subshell, an exit ends only the command; it
 * ends on a line of its own, so a comment at its end doesn't hide the parenthesis.
 */
internal fun measure(command: String, sample: String = MEMORY, settle: Int = 4) =
    "m(){ $sample;};m;(\n$command\n) >/dev/null 2>&1;echo \$?;sleep $settle;m"

/** From [measure]'s output: the command's exit code and the MB it freed; null when that isn't what it printed. */
internal fun freed(out: String): Pair<Int, Int>? {
    val lines = out.trim().lines().map { it.trim() }
    if (lines.size != 3) return null
    val before = lines[0].toLongOrNull() ?: return null
    val exit = lines[1].toIntOrNull() ?: return null
    val after = lines[2].toLongOrNull() ?: return null
    return exit to ((after - before) / 1024).toInt()
}

/** A size in GB, as the gauges show it: one decimal below 100. */
internal fun gigabytes(bytes: Long): String {
    val gb = bytes / 1e9
    return String.format(Locale.getDefault(), if (gb >= 100) "%.0f GB" else "%.1f GB", gb)
}

/** [commands] with $self set to [self], Tweakerz's package, and $app to [app], the app chosen for them, if any. */
internal fun script(self: String, app: String?, commands: String) =
    "self=${quote(self)}\n" + (app?.let { "app=${quote(it)}\n" } ?: "") + commands

/** What a command printed, [out], without the empty lines around it: the first line keeps its indent, as the rest. */
internal fun printed(out: String) = out.lines().dropWhile { it.isBlank() }.joinToString("\n").trimEnd()

/** The most of a command's output shown, in characters: a screen lays all it shows out at once, megabytes too. */
internal const val MAX_SHOWN = 64 * 1024

/**
 * [text] as shown: when it's longer than [MAX_SHOWN], its end, with a line that says so. Start from a whole line
 * unless skipping the partial line would discard more than half the available text.
 */
internal fun tail(text: String): String {
    if (text.length <= MAX_SHOWN) return text
    val within = text.length - MAX_SHOWN
    val nextLine = text.indexOf('\n', within - 1) + 1
    val from = if (nextLine in within..within + MAX_SHOWN / 2) nextLine
        else if (text[within].isLowSurrogate()) within + 1 else within
    return "… cut off before the last ${MAX_SHOWN / 1024} KB\n" + text.substring(from)
}
