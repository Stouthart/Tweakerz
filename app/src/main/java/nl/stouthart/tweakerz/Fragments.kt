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

private val MODEL = Regex("""^#\s*Models?\s*:(.*)""", RegexOption.IGNORE_CASE)
private val TAG = Regex("""\s*\[(memory|storage|confirm|app)]\s*$""", RegexOption.IGNORE_CASE)

/** A fragment's file name as its title: without .txt, nor a prefix for the order such as "1_". */
internal fun title(file: String) = file.removeSuffix(".txt").replace(Regex("^[0-9]+_"), "")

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

    private fun read(context: Context, file: File): String =
        context.contentResolver.openInputStream(file.uri)?.bufferedReader()?.use { it.readText() }
            ?: throw IOException(file.name)

    /** Every .txt file in [tree], by name, as name and text. */
    fun read(context: Context, tree: Uri): List<Pair<String, String>> =
        files(context, tree).map { it.name to read(context, it) }

    /** [text] as file [name] in [tree], made if it isn't there. */
    private fun write(context: Context, tree: Uri, name: String, text: String) {
        val resolver = context.contentResolver
        val uri = files(context, tree).firstOrNull { it.name == name }?.uri
            ?: DocumentsContract.createDocument(resolver,
                DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree)),
                "text/plain", name)
            ?: throw IOException(name)
        (resolver.openOutputStream(uri, "wt") ?: throw IOException(name)).use { it.write(text.toByteArray()) }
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
     * for the cards' order: the actions, the macros made of them, those on one app, then the checks, which only read.
     */
    fun starters(context: Context): List<Pair<String, String>> =
        listOf("1_$ACTIONS" to R.raw.actions, "2_$MACROS" to R.raw.macros, "3_$APPS" to R.raw.apps,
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

    private fun prefs(context: Context) = context.getSharedPreferences("fragments", Context.MODE_PRIVATE)

    /**
     * All of [action] that decides what a tap does, not what it says it does: a macro's lines name actions, the same
     * lines in another file run as the shell.
     */
    internal fun identity(action: Action) = listOf(action.macro, action.name, action.measure, action.confirm,
        action.app, action.commands).joinToString("\u0000")

    private fun hash(action: Action) = MessageDigest.getInstance("SHA-256").digest(identity(action).toByteArray())
        .joinToString("") { "%02x".format(it) }

    fun has(context: Context, action: Action): Boolean {
        val own = own ?: Folder.starters(context).flatMap { (name, text) -> fragment(name, text).actions }
            .map(::identity).toSet().also { own = it }
        return identity(action) in own || hash(action) in prefs(context).getStringSet(KEY, null).orEmpty()
    }

    @Synchronized
    fun add(context: Context, actions: List<Action>) {
        val prefs = prefs(context)
        prefs.edit().putStringSet(KEY, prefs.getStringSet(KEY, null).orEmpty() + actions.map(::hash)).apply()
    }

    /** [block], an action's or a macro's lines as the editor wrote them into [file]: seen. */
    fun wrote(context: Context, file: String, block: String) = add(context, fragment(file, block).actions)
}
