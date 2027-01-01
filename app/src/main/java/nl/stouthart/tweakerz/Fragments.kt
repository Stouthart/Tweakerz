package nl.stouthart.tweakerz

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.IOException
import java.security.MessageDigest

/** What an action measures: the memory available, or the free storage. */
internal enum class Measure { MEMORY, STORAGE }

/**
 * An action from a fragment: its name, the line under it, its commands as the shell, and its tags; [app]: it asks
 * which app first, for $app. [index] is its place among its file's actions, [first] and [last] the lines it takes
 * there, [block] those lines as read: an edit replaces them. A [macro], from Macros.txt, names actions instead.
 */
internal class Action(
    val name: String,
    val about: String,
    val commands: String,
    val measure: Measure? = null,
    val confirm: Boolean = false,
    val app: Boolean = false,
    val index: Int = 0,
    val first: Int = 0,
    val last: Int = 0,
    val block: String = "",
    val macro: Boolean = false,
)

/**
 * A fragment file's actions, under its title; for the devices in [models] only, or for every one when empty. [file] is
 * its name in the folder. In the file of [macros], Macros.txt, each action names actions to run in its place.
 */
internal class Fragment(val file: String, val models: List<String>, val actions: List<Action>) {
    val title = title(file)
    val macros = macros(file)

    fun isFor(model: String) = models.isEmpty() || models.any { it.equals(model, ignoreCase = true) }
}

internal data class RowKey(val file: String, val block: String, val occurrence: Int)

/** Identifies the same row after a reload, even when several actions share a name. */
internal fun rowKeys(fragment: Fragment): List<RowKey> {
    val occurrences = HashMap<String, Int>()
    return fragment.actions.map { action ->
        val occurrence = occurrences.getOrDefault(action.block, 0)
        occurrences[action.block] = occurrence + 1
        RowKey(fragment.file, action.block, occurrence)
    }
}

/**
 * What the head's function key runs: the action or macro [name] in fragment file [file]; [hash], that of its lines, what
 * it says it does too, tells it from others of that name there.
 */
internal data class FunctionKey(val file: String, val name: String, val hash: String) {
    /** Its file among [all]: by name, or by title where only its number changed. */
    private fun fragment(all: List<Fragment>) =
        all.find { it.file == file } ?: all.singleOrNull { it.title == title(file) }

    /**
     * Its fragment and action among [all]; null when it's no longer there. The only one of its name is it, changed or
     * not: [Seen] has a change show itself first. Of more, one that is as it was: never another in its place.
     */
    fun find(all: List<Fragment>): Pair<Fragment, Action>? {
        val fragment = fragment(all) ?: return null
        val named = fragment.actions.filter { it.name == name }
        return (named.singleOrNull() ?: named.find { hash(it) == hash })?.let { fragment to it }
    }

    /** The key with its action as it is among [all] now: a copy of how it was, back beside it, doesn't take its place. */
    fun now(all: List<Fragment>) = find(all)?.let { (fragment, action) -> of(fragment, action) } ?: this

    /**
     * The key once [edited], an action of [fragment], one of [all], has become [block], or is deleted for null: it
     * stays with its action, renamed too, or with one just like it there, unchanged; null when the only one is deleted.
     */
    fun after(all: List<Fragment>, fragment: Fragment, edited: Action, block: String?): FunctionKey? {
        val (own, action) = find(all) ?: return this
        if (own !== fragment || action !== edited) return this
        if (own.actions.any { it !== edited && it.block == edited.block }) return this
        return block?.let { fragment(own.file, it).actions.firstOrNull() }?.let { of(own, it) }
    }

    companion object {
        /** The key for [action] of [fragment]. */
        fun of(fragment: Fragment, action: Action) = FunctionKey(fragment.file, action.name, hash(action))

        private fun hash(action: Action) = sha256(action.block)
    }
}

private fun sha256(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
    .joinToString("") { "%02x".format(it) }

private val MODEL = Regex("""^#\s*Models?\s*:(.*)""", RegexOption.IGNORE_CASE)
private val TAG = Regex("""\s*\[(memory|storage|confirm|app)]\s*$""", RegexOption.IGNORE_CASE)

/** A fragment's file name as its title: without .txt, in any case, nor a prefix for the order such as "1_". */
internal fun title(file: String) = file.replace(Regex("^[0-9]+_|\\.txt$", RegexOption.IGNORE_CASE), "")

/** Whether fragment file [file] is the one of macros, Macros.txt, by its title. */
internal fun macros(file: String) = title(file).equals(title(Folder.MACROS), ignoreCase = true)

/**
 * Fragment file [file]: "# Model:" lines before the first action; then each action, a line "## Name: what it does
 * [tags]" with its commands under it, up to the next. An action with nothing to run, only comments, is left out.
 */
internal fun fragment(file: String, text: String): Fragment {
    val lines = text.lines()
    val macro = macros(file)
    val models = ArrayList<String>()
    val actions = ArrayList<Action>()
    var head = -1
    fun close(end: Int) {
        if (head < 0) return
        var last = end - 1
        while (last > head && lines[last].isBlank()) last--
        val body = lines.subList(head + 1, last + 1).dropWhile { it.isBlank() }
        if (body.all { it.isBlank() || it.trimStart().startsWith('#') }) return // Nothing to run
        var line = lines[head].removePrefix("## ")
        var measure: Measure? = null
        var confirm = false
        var app = false
        while (true) {
            val tag = TAG.find(line) ?: break
            when (tag.groupValues[1].lowercase()) {
                "memory" -> measure = Measure.MEMORY
                "storage" -> measure = Measure.STORAGE
                "app" -> app = true
                else -> confirm = true
            }
            line = line.substring(0, tag.range.first)
        }
        val name = line.substringBefore(':').trim()
        if (name.isEmpty()) return
        actions += Action(name, line.substringAfter(':', "").trim(), body.joinToString("\n"), measure, confirm, app,
            actions.size, head, last, lines.subList(head, last + 1).joinToString("\n"), macro)
    }
    for ((i, line) in lines.withIndex()) {
        if (line.startsWith("## ")) {
            close(i)
            head = i
        } else if (head < 0) {
            MODEL.find(line)?.let { m -> models += m.groupValues[1].split(',', ' ').filter { it.isNotBlank() } }
        }
    }
    close(lines.size)
    return Fragment(file, models, actions)
}

/** A macro's actions, by name: its lines but the empty ones and comments. */
internal fun steps(macro: Action) =
    macro.commands.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }

/**
 * Commands that run one after another, as one, up to the first that fails: each in a subshell of its own, so that an
 * exit ends only it, and on lines of their own, so that a comment at the end doesn't hide what follows.
 */
internal fun chain(commands: List<String>) = commands.joinToString(" &&\n") { "(\n$it\n)" }

/**
 * An action as a fragment's lines: its head, then its commands. A ':' would end its name early; a command line that
 * starts as a head would start an action of its own: indented, it's a comment still.
 */
internal fun block(name: String, about: String, commands: String, measure: Measure?, confirm: Boolean,
    app: Boolean = false): String {
    val what = about.trim().let { if (it.isEmpty()) "" else ": $it" }
    val tags = listOfNotNull(measure?.name?.lowercase(), "confirm".takeIf { confirm }, "app".takeIf { app })
        .joinToString("") { " [$it]" }
    val body = commands.lines().dropWhile { it.isBlank() }.dropLastWhile { it.isBlank() }
        .joinToString("\n") { if (it.startsWith("## ")) " $it" else it }
    return "## ${name.replace(':', ' ').trim()}$what$tags\n$body"
}

private val EMPTY_RUN = Regex("""\n(?:[ \t]*\n){2,}""") // Two empty lines or more, after a line's end
private val SPACE_RUN = Regex("""[ \t]{33,}""")

/** Letters that show as nothing: the Hangul fillers and the blank Braille pattern. */
private val BLANK_LETTERS = intArrayOf(0x115F, 0x1160, 0x3164, 0xFFA0, 0x2800)

/**
 * [commands] to look at, with nothing in them out of sight: two empty lines or more as one that counts them, a long
 * run of spaces as words that count it, and each character that shows as nothing or moves what follows, as a control,
 * a format character, a line separator, a space other than the plain one or a blank letter, as its code: \u202E,
 * which turns the text after it around, or \u00A0, a space that lines of nothing but it would hide what follows with.
 */
internal fun visible(commands: String): String {
    val shown = StringBuilder()
    commands.codePoints().forEach { c ->
        val hidden = c != '\n'.code && c != '\t'.code && c != ' '.code && when (Character.getType(c).toByte()) {
            Character.CONTROL, Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR,
            Character.SPACE_SEPARATOR -> true
            else -> c in BLANK_LETTERS
        }
        if (hidden) shown.append("\\u%04X".format(c)) else shown.appendCodePoint(c)
    }
    return shown.toString()
        .replace(EMPTY_RUN) { "\n⋯ ${it.value.count { c -> c == '\n' } - 1} empty lines\n" }
        .replace(SPACE_RUN) { " ⋯ ${it.value.length} spaces ⋯ " }
}

/**
 * Fragment file [file]'s [text] with [action] replaced by [block], or taken out, with the empty lines after it, for
 * null. Null when the file no longer holds the action as it was read.
 */
internal fun edited(file: String, text: String, action: Action, block: String?): String? {
    val now = fragment(file, text).actions.getOrNull(action.index)
    if (now == null || now.block != action.block) return null
    val lines = text.lines()
    var after = now.last + 1
    if (block == null) while (after < lines.size && lines[after].isBlank()) after++
    val out = lines.subList(0, now.first) + (block?.lines() ?: emptyList()) + lines.subList(after, lines.size)
    return out.joinToString("\n").trimEnd() + "\n"
}

/**
 * The folder of fragments, picked in Settings: its .txt files, read and written through the system's document
 * provider, with the access it gave kept across reboots.
 */
internal object Folder {
    const val ACTIONS = "Actions.txt"
    const val SAVED = "Saved.txt"
    const val MACROS = "Macros.txt"
    const val APPS = "Apps.txt"
    const val CHECKS = "Checks.txt"
    private const val KEY = "folder"
    private const val SAVED_HEAD = "# Commands saved from Tweakerz's Commands tab. Edit them as in any fragment.\n"
    private const val MACROS_HEAD = "# Macros: each runs the actions it names, one per line, in that order, as " +
        "one; it stops at the first\n# that fails. Its own tag measures it as a whole. It confirms first when one " +
        "of its actions does.\n"
    private const val ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    private const val MAX_BYTES = 1024 * 1024 // Tweakerz's own four files together are under 40 KB
    private const val MAX_TOTAL = 4 * MAX_BYTES // All files together: many of nearly MAX_BYTES would end Tweakerz too

    private fun prefs(context: Context) = context.getSharedPreferences("fragments", Context.MODE_PRIVATE)

    fun get(context: Context): Uri? = prefs(context).getString(KEY, null)?.let(Uri::parse)

    /** Keeps the access to [tree], and lets go of the folder before. */
    fun set(context: Context, tree: Uri) {
        val resolver = context.contentResolver
        resolver.takePersistableUriPermission(tree, ACCESS)
        val old = get(context)
        if (old != null && old != tree) {
            try {
                resolver.releasePersistableUriPermission(old, ACCESS)
            } catch (e: SecurityException) {
                // Already gone
            }
        }
        prefs(context).edit().putString(KEY, tree.toString()).apply()
    }

    /** The folder as its path on the storage, as the picker showed it. */
    fun name(tree: Uri): String = DocumentsContract.getTreeDocumentId(tree).substringAfter(':').ifEmpty { "/" }

    private class File(val name: String, val id: String, val uri: Uri, val dir: Boolean)

    /** What folder [parent] of [tree] holds, files and folders. */
    private fun children(context: Context, tree: Uri, parent: String): List<File> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        val list = ArrayList<File>()
        val cursor = context.contentResolver.query(children, columns, null, null, null)
            ?: throw IOException(name(tree))
        cursor.use {
            while (it.moveToNext()) {
                val id = it.getString(0)
                val name = it.getString(1) ?: continue
                list += File(name, id, DocumentsContract.buildDocumentUriUsingTree(tree, id),
                    it.getString(2) == Document.MIME_TYPE_DIR)
            }
        }
        return list
    }

    private fun txt(file: File) = !file.dir && file.name.endsWith(".txt", ignoreCase = true)

    /** The .txt files in [tree] itself, by name: not those in a folder in it. */
    private fun files(context: Context, tree: Uri): List<File> =
        children(context, tree, DocumentsContract.getTreeDocumentId(tree)).filter(::txt)
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })

    /** [file]'s bytes; null when there are more than [max], far more than fragments take: not read on. */
    private fun bytes(context: Context, file: File, max: Int = MAX_BYTES): ByteArray? {
        val bytes = (context.contentResolver.openInputStream(file.uri) ?: throw IOException(file.name))
            .use { it.readNBytes(max + 1) }
        return if (bytes.size > max) null else bytes
    }

    private fun read(context: Context, file: File): String = bytes(context, file)?.toString(Charsets.UTF_8)
        ?: throw IOException(context.getString(R.string.too_big, file.name))

    /**
     * Every .txt file in [tree], by name, as name and text; and the names of those over [MAX_BYTES], or past
     * [MAX_TOTAL] with those before them, left out: any app may put files in the folder, and one of gigabytes, or
     * hundreds of a megabyte, would end Tweakerz at each start.
     */
    fun read(context: Context, tree: Uri): Pair<List<Pair<String, String>>, List<String>> {
        var room = MAX_TOTAL
        val read = files(context, tree).map { file ->
            val data = bytes(context, file, minOf(MAX_BYTES, room))?.also { room -= it.size }
            file.name to data?.toString(Charsets.UTF_8)
        }
        return read.mapNotNull { (name, text) -> text?.let { name to it } } to
            read.filter { it.second == null }.map { it.first }
    }

    internal fun encoded(text: String): ByteArray? = text.toByteArray().takeIf { it.size <= MAX_BYTES }

    /** [text] as file [name] in [tree], made if it isn't there. */
    private fun write(context: Context, tree: Uri, name: String, text: String) {
        val bytes = encoded(text) ?: throw IOException(context.getString(R.string.save_too_big, name))
        val resolver = context.contentResolver
        val uri = files(context, tree).firstOrNull { it.name == name }?.uri
            ?: DocumentsContract.createDocument(resolver,
                DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree)),
                "text/plain", name)
            ?: throw IOException(name)
        (resolver.openOutputStream(uri, "wt") ?: throw IOException(name)).use { it.write(bytes) }
    }

    /** A folder without .txt files gets the [starters], Tweakerz's own actions and macros, to start from. */
    fun seed(context: Context, tree: Uri) {
        if (files(context, tree).isNotEmpty()) return
        for ((name, text) in starters(context)) write(context, tree, name, text)
    }

    /**
     * Adds [block], an action, to [file], [SAVED] or [MACROS], made if it isn't there: found by title, as its card,
     * so "3_Macros.txt" is the one.
     */
    fun add(context: Context, tree: Uri, file: String, block: String) {
        val found = files(context, tree).firstOrNull { title(it.name).equals(title(file), ignoreCase = true) }
        val before = if (found != null) read(context, found).trimEnd() + "\n" else if (file == MACROS) MACROS_HEAD
        else SAVED_HEAD
        write(context, tree, found?.name ?: file, "$before\n$block\n")
    }

    /** Puts [block] in [action]'s place in [file], or takes it out for null; false if the file changed meanwhile. */
    fun edit(context: Context, tree: Uri, file: String, action: Action, block: String?): Boolean {
        val found = files(context, tree).firstOrNull { it.name == file } ?: return false
        write(context, tree, file, edited(file, read(context, found), action, block) ?: return false)
        return true
    }

    /**
     * Tweakerz's own actions and macros, as name and text: a new folder's files, and what shows without one. Numbered
     * for the cards' order: the macros, the actions they're made of, those on one app, then the checks, which only read.
     */
    fun starters(context: Context): List<Pair<String, String>> =
        listOf("1_$MACROS" to R.raw.macros, "2_$ACTIONS" to R.raw.actions, "3_$APPS" to R.raw.apps,
            "4_$CHECKS" to R.raw.checks)
            .map { (name, id) -> name to context.resources.openRawResource(id).bufferedReader().use { it.readText() } }
}

/**
 * The actions Tweakerz has seen, as they run: name, tags and commands, a macro's actions in their order. Its own, those
 * its editor wrote, and those run after a look at them. Any others, new in the folder or changed outside Tweakerz, show
 * themselves before they first run: whoever can write to the folder could otherwise have Tweakerz run anything as the
 * shell at a tap on a name that looks the same, or the same commands without their confirm.
 */
internal object Seen {
    private const val KEY = "seen"
    private var own: Set<String>? = null

    /**
     * Tweakerz's own actions as 1.0 and 1.1 had them, where later ones changed them, by [hash]: a folder from then
     * holds them so. From 1.2 on, those of the running version are kept as seen at its first look ([has]).
     */
    private val FORMER = setOf(
        "ed1bff405ae17847e4ada68a27674890109d42ad2d21ecce6d87dc27a6291fa0", // 1.0 Stop apps
        "56a7ea3d0d8e449c22f1dfc03ef8a639a5fde53cf0f471142a39d87f2b37fed4", // 1.0 Clean up ART
        "9ff8ea129f53b1e46ff99de9ad13e18a796bf0188c57f18724a90245a1148efd", // 1.0 Compile apps
        "9fd3e5ed6643d899d862e4d3963a3fb236d772451d6ec2f48304722d04e37d73", // 1.0 Stop app
        "8a9a14764810751e262885808e873d8a5a205b8b454e3aa5600b44e6869673ea", // 1.0 Clear app cache
        "a08672c900535bba61a33cc19c2ab063b21840aba7298166401440411dce7221", // 1.0 Disable app
        "3c363c831dbd04dd64e48419afd35c39105bc9bdb2b8bfabd09c549ed662965d", // 1.0 Enable app
        "a99b0d164650ad3e112fcd8080721446d03e94f64bd6ff7b7fbf6308c8f6841e", // 1.0 Device health
        "b3ad21e35dd25081429f15c627aed785fa56140caeebdaee87dccd94a8ff8e2f", // 1.0 Memory hogs
        "2ea22c4052ec27dd066af5ad6b8e56c892d490d306117705c2dae0337dc00e25", // 1.0 Temperatures
        "554f9af83806e95ffe316b772615fd6eca01ddb88bfa0abbf04cd99e4847df1f", // 1.0 Battery
        "c085fe2ae2dc21ce1203bb44738b18e5afbdef3efb63b8511cdd0442138f0437", // 1.0 Wi-Fi check
        "9f34aa630b766d0f94aa3500b90078f5e7237bc5b4e7974b438dc61595101bd3", // 1.0 App info
        "0181286a5f39727e403c416ff3b80462a2edf2bbab5eb55404812fddcbb26d2e", // 1.1 Stop apps
        "7d6cc094b18947adc72390fcc5fd960f262a2bdf70ae7b06bf22c86d60a7ade2", // 1.1 Stop app
    )

    private fun prefs(context: Context) = context.getSharedPreferences("fragments", Context.MODE_PRIVATE)

    /**
     * All of [action] that decides what a tap does, not what it says it does: a macro's lines name actions, the same
     * lines in another file run as the shell.
     */
    internal fun identity(action: Action) = listOf(action.macro, action.name, action.measure, action.confirm,
        action.app, action.commands).joinToString("\u0000")

    internal fun hash(action: Action) = sha256(identity(action))

    /** Whether [action] is one of Tweakerz's own, of this version or [FORMER], or one seen before. */
    fun has(context: Context, action: Action): Boolean {
        val own = own ?: Folder.starters(context).flatMap { (name, text) -> fragment(name, text).actions }
            .also { add(context, it) } // Seen still once a later version changes them
            .map(::identity).toSet().also { own = it }
        if (identity(action) in own) return true
        val hash = hash(action)
        return hash in FORMER || hash in prefs(context).getStringSet(KEY, null).orEmpty()
    }

    @Synchronized
    fun add(context: Context, actions: List<Action>) {
        val prefs = prefs(context)
        val seen = prefs.getStringSet(KEY, null).orEmpty()
        val now = seen + actions.map(::hash)
        if (now.size > seen.size) prefs.edit().putStringSet(KEY, now).apply()
    }

    /**
     * [block], an action's or a macro's lines as the editor wrote them into [file]: seen, unless its commands hold what
     * the editor doesn't show, as [visible] would show it: its popup shows that at the next tap.
     */
    fun wrote(context: Context, file: String, block: String) =
        add(context, fragment(file, block).actions.filter { visible(it.commands) == it.commands })
}
