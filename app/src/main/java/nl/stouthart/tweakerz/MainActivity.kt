package nl.stouthart.tweakerz

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.Dialog
import android.animation.LayoutTransition
import android.app.usage.StorageStatsManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.Settings
import android.text.method.ScrollingMovementMethod
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams
import android.view.ViewGroup.MarginLayoutParams
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import java.io.IOException
import java.util.concurrent.Executors
import kotlin.concurrent.thread

private const val GAUGES_MS = 5_000L // How often the gauges are read while the app is in sight
private const val KEY_TAB = "tab"
private const val KEY_SETTINGS = "settings"
private const val CHOOSE = 2 // The folder picker's request; 1 is local network access's
private const val KEY_OPEN = "open" // The fragment whose card is open, by title; "" for none
private const val SYSTEM = 2 // The System tab's place
private const val BRAND_DP = 597 // From this width, a tablet upright, Settings' head starts with the app's name
private const val POPUP_DP = 482 // A popup is this wide at most
private const val POPUP_SIDES_DP = 64 // And leaves this much of a narrower screen beside it
private const val APPS_DP = 420 // The list of apps to choose from is this tall at most, or 45% of the screen

/** What the popup is for: its title, the label over its lines (null: none), and which parts it shows. */
private enum class Popup(
    val title: Int,
    val lines: Int?,
    val measure: Boolean,
    val confirm: Boolean,
    val delete: Boolean,
    val app: Boolean = false, // Not for a macro: it asks when one of its actions does
) {
    SAVE(R.string.save_title, null, measure = false, confirm = false, delete = false), // A command that went well
    EDIT(R.string.edit_title, R.string.commands_label, measure = true, confirm = true, delete = true, app = true),
    MACRO(R.string.macro_title, R.string.steps_label, measure = true, confirm = false, delete = false), // Picked ones
    EDIT_MACRO(R.string.edit_macro_title, R.string.steps_label, measure = true, confirm = false, delete = true),
}

/**
 * The app's one screen: the head, with the gear for Settings; the tabs, Actions, Commands and System; and Settings in
 * their place when open. Actions has the gauges and the fragments' actions and macros, a card for each that folds, a
 * long press to edit one, and the button to pick actions for a new macro; Commands a command of your own; System
 * every system setting, its backups and Find changes.
 */
class MainActivity : Activity() {
    private lateinit var tabs: Tabs
    private lateinit var pages: Array<View>
    private lateinit var settingsPage: View
    private lateinit var memoryText: TextView
    private lateinit var memoryGauge: Gauge
    private lateinit var storageText: TextView
    private lateinit var storageGauge: Gauge
    private val handler = Handler(Looper.getMainLooper())
    private val back = OnBackInvokedCallback { settings(false) }
    private val stopPicking = OnBackInvokedCallback { pick(false) }
    private var settingsOpen = false

    /** Whether actions are being picked for a macro: a tap then picks or drops one. */
    private var picking = false

    /** The names of the actions picked, in the order picked: the order they will run in. */
    private val picked = ArrayList<String>()

    /** The rows that may be picked, with their action's name; and those that may not, macros, dimmed meanwhile. */
    private val pickable = ArrayList<Pair<Row, String>>()
    private val unpickable = ArrayList<Row>()

    /** The actions a macro may run, by name, in the fragments for this device. */
    private var byName = emptyMap<String, Action>()

    /** The names more than one of those actions has: a macro can't tell which one to run. */
    private var twice = emptySet<String>()

    /** Every system setting, as last read; null before the System tab's first read. */
    private var settingsAll: List<Setting>? = null
    private var reading = false
    private lateinit var settingsShown: SettingsAdapter
    private lateinit var search: EditText
    private lateinit var namespace: Choices
    private lateinit var systemNote: TextView
    private lateinit var toolNote: TextView
    private lateinit var findTool: TextView

    /** Reads the fragments, one read at a time, in order. */
    private val reader = Executors.newSingleThreadExecutor()

    /** The fragments' files as shown, name and text, and why there are none; null before the first read. */
    private var shown: Pair<List<Pair<String, String>>, String?>? = null

    /** A read that came while an action ran: shown when it's done, as its row would go. */
    private var pending: Pair<List<Pair<String, String>>, String?>? = null

    /** The storage's size as sold, as Settings gives it: read once, off the main thread. 0 until then. */
    private var storageTotal = 0L

    /** The row whose action runs, if one does: one at a time. */
    private var running: Row? = null

    /** Whether the app was left while Find changes waited: coming back then compares. */
    private var away = false

    /** What Find changes found, in the list in the settings' place; null while the list shows the settings. */
    private var found: List<Change>? = null

    /** The gauges, read anew while they're in sight. */
    private val tick = object : Runnable {
        override fun run() {
            gauges()
            handler.postDelayed(this, GAUGES_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        uprightOnPhone()
        setContentView(R.layout.activity_main)
        tabs = find(R.id.tabs)
        pages = arrayOf(find(R.id.page_actions), find(R.id.page_commands), find(R.id.page_system))
        settingsPage = find(R.id.page_settings)
        val head = find<Glass>(R.id.head)
        head.behind = find(R.id.behind)
        // The pages start under the head and scroll on under it: as tall as it is, without the tabs on Settings.
        head.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) head.post { under(bottom - top) }
        }
        memoryText = find(R.id.memory_text)
        memoryGauge = find(R.id.memory_gauge)
        storageText = find(R.id.storage_text)
        storageGauge = find(R.id.storage_gauge)
        system()
        if (before != null) { // Still waiting, as the screen was made anew: back in sight, it compares
            findTool.setText(R.string.compare)
            away = true
        }
        for (i in 0 until tabs.childCount) tabs.getChildAt(i).setOnClickListener {
            if (i == SYSTEM && tabs.chosen == SYSTEM) readSettings() // Tapped again: anew
            show(i)
        }
        show(savedInstanceState?.getInt(KEY_TAB) ?: 0)
        find<TextView>(R.id.device).text = Settings.Global.getString(contentResolver, Settings.Global.DEVICE_NAME)
            ?: Build.MODEL
        find<View>(R.id.gear).setOnClickListener { settings(true) }
        find<View>(R.id.pick).setOnClickListener { pick(!picking) }
        find<View>(R.id.save_macro).setOnClickListener { saveMacro() }
        find<View>(R.id.close).setOnClickListener { settings(false) }
        find<View>(R.id.above).apply {
            setOnClickListener { settings(false) }
            contentDescription = getString(R.string.back_to, getString(R.string.app_name))
        }
        commands()
        settingsCards()
        if (savedInstanceState?.getBoolean(KEY_SETTINGS) == true) settings(true)
        thread {
            val total = try {
                getSystemService(StorageStatsManager::class.java).getTotalBytes(StorageManager.UUID_DEFAULT)
            } catch (e: IOException) {
                return@thread
            }
            runOnUiThread {
                storageTotal = total
                gauges()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        handler.post(tick)
        load() // Edited elsewhere meanwhile, maybe
        if (settingsOpen) shellState()
        if (away && before != null) compare()
        away = false
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tick)
        if (before != null) away = true
    }

    override fun onDestroy() {
        super.onDestroy()
        reader.shutdown()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_TAB, tabs.chosen)
        outState.putBoolean(KEY_SETTINGS, settingsOpen)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, results: IntArray) {
        if (results.isNotEmpty() && results.all { it == PackageManager.PERMISSION_GRANTED }) return pair()
        find<TextView>(R.id.shell_state).apply {
            setText(R.string.local_network_needed)
            setTextColor(getColor(R.color.warning))
        }
    }

    /** The folder chosen: kept, given the starter files if it has no fragments yet, and read. */
    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val tree = data?.data
        if (requestCode != CHOOSE || resultCode != RESULT_OK || tree == null) return
        try {
            Folder.set(this, tree)
        } catch (e: SecurityException) {
            return note(find(R.id.folder), e.message ?: e.toString(), R.color.warning)
        }
        folderState()
        reader.execute {
            try {
                Folder.seed(this, tree)
            } catch (e: Exception) {
                // The read after says what's wrong with the folder.
            }
        }
        load()
    }

    private fun <T : View> find(id: Int): T = findViewById(id)

    /** Room at the top of what scrolls on each page for the head, [height] tall, over it. */
    private fun under(height: Int) {
        val scrolling = listOf(pages[0], pages[1], find(R.id.system_list), settingsPage)
        for (v in scrolling) v.setPadding(v.paddingLeft, height, v.paddingRight, v.paddingBottom)
    }

    private fun note(view: TextView, text: String, color: Int) {
        view.text = text
        view.setTextColor(getColor(color))
        view.shown = true
    }

    /**
     * No box keeps the keyboard or the focus: the root takes it, unseen, as a tab or Settings takes the page's place.
     */
    private fun letGo() {
        val root = find<View>(R.id.root)
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(root.windowToken, 0)
        root.requestFocus()
    }

    private fun show(tab: Int) {
        letGo()
        tabs.choose(tab)
        for ((i, page) in pages.withIndex()) page.shown = i == tab
        if (tab != 0) pick(false) else gauges() // Not read while out of sight: now in sight
        icons()
        if (tab == SYSTEM && settingsAll == null && before == null) readSettings() // Else the compare reads them
    }

    /**
     * The head's buttons: pick, on Actions, or Undo, on System while there's something to undo, and the gear, 8dp
     * apart, the first 16dp from the name; ✕ on Settings in their place.
     */
    private fun icons() {
        val pick = find<View>(R.id.pick)
        val undo = find<View>(R.id.undo)
        val gear = find<View>(R.id.gear)
        pick.shown = !settingsOpen && tabs.chosen == 0
        undo.shown = !settingsOpen && tabs.chosen == SYSTEM && undos.isNotEmpty()
        gear.shown = !settingsOpen
        find<View>(R.id.close).shown = settingsOpen
        val margin = ((if (pick.shown || undo.shown) 8 else 16) * resources.displayMetrics.density).toInt()
        val params = gear.layoutParams as MarginLayoutParams
        if (params.marginStart != margin) {
            params.marginStart = margin
            gear.layoutParams = params
        }
    }

    /**
     * Settings in the tabs' and pages' place, or back; the head says which: "Settings", after the app's name in green
     * where the screen has room for both; the app's name alone, green, without it. Back closes it.
     */
    private fun settings(open: Boolean) {
        if (open == settingsOpen) return
        settingsOpen = open
        letGo()
        settingsPage.shown = open
        tabs.shown = !open
        for ((i, page) in pages.withIndex()) page.shown = !open && i == tabs.chosen
        brand()
        find<TextView>(R.id.heading).apply {
            setText(if (open) R.string.settings else R.string.app_name)
            setTextColor(getColor(if (open) R.color.text else R.color.success))
        }
        find<View>(R.id.device).shown = !open
        icons()
        if (open) pick(false)
        if (open) {
            shellState()
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, back)
        } else {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(back)
            gauges() // Not read while out of sight: maybe in sight again
        }
    }

    /** On Settings, the app's name before it, where the screen has room for both. */
    private fun brand() {
        val brand = settingsOpen && resources.configuration.screenWidthDp >= BRAND_DP
        find<View>(R.id.above).shown = brand
        find<View>(R.id.sep).shown = brand
    }

    /**
     * Turned, or resized beside another app: the screen stays as it is, a run, an open card and the settings read
     * kept, rather than made anew. Only the head changes with the width.
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        brand()
    }

    /**
     * Memory and storage: what is free of how much, and the gauges filled as far as is in use; read only while they're
     * in sight. Storage's free space is what the data partition has left, caches not counted as free: clearing them
     * shows.
     */
    private fun gauges() {
        if (!pages[0].shown) return
        val memory = ActivityManager.MemoryInfo()
        getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
        memoryText.text = getString(R.string.free_of, gigabytes(memory.availMem), gigabytes(memory.totalMem))
        memoryGauge.fraction = 1f - memory.availMem.toFloat() / memory.totalMem
        if (storageTotal == 0L) return
        val free = StatFs(Environment.getDataDirectory().path).availableBytes
        storageText.text = getString(R.string.free_of, gigabytes(free), gigabytes(storageTotal))
        storageGauge.fraction = 1f - free.toFloat() / storageTotal
    }

    /** Every action's row, the macros' too. */
    private val allRows get() = pickable.map { it.first } + unpickable

    /** An action's row, and what it says under its name: one row says something at a time, the latest. */
    private inner class Row(val view: View) {
        private val said: TextView = view.findViewById(R.id.said)
        private val spinner: ProgressBar = view.findViewById(R.id.spinner)
        private val order: TextView = view.findViewById(R.id.order)

        fun say(text: String, kind: Kind) {
            for (row in allRows) if (row !== this) row.clear()
            said.text = text
            said.setTextColor(getColor(when (kind) {
                Kind.GOOD -> R.color.success
                Kind.PLAIN -> R.color.text2
                Kind.BAD -> R.color.warning
            }))
            said.shown = true
            spinner.shown = false
        }

        fun busy() {
            say(getString(R.string.working), Kind.PLAIN)
            spinner.shown = true
        }

        fun clear() {
            said.shown = false
            spinner.shown = false
        }

        /** While picking: a ring, or its [place] in the macro from 1; null when not picking. */
        fun mark(place: Int?) {
            order.shown = place != null
            if (place == null) return
            order.text = if (place > 0) "$place" else ""
            order.setBackgroundResource(if (place > 0) R.drawable.pick_on else R.drawable.pick_off)
        }
    }

    /**
     * Rows in [list] for [items], name and what it does, under a card's head: the last with the card's bottom corners,
     * a line of the page's ground above each.
     */
    private fun rows(list: LinearLayout, items: List<Pair<String, String>>): List<Row> {
        val gap = resources.displayMetrics.density.toInt().coerceAtLeast(1)
        return items.mapIndexed { i, (title, about) ->
            val view = layoutInflater.inflate(R.layout.row, list, false)
            view.setBackgroundResource(if (i == items.lastIndex) R.drawable.list_last else R.drawable.list_mid)
            (view.layoutParams as MarginLayoutParams).topMargin = gap
            view.findViewById<TextView>(R.id.title).text = title
            view.findViewById<TextView>(R.id.meta).apply {
                text = about
                shown = about.isNotEmpty()
            }
            list.addView(view)
            Row(view)
        }
    }

    /** Reads the fragments' folder, or takes Tweakerz's own files without one, and shows them if they changed. */
    private fun load() = reader.execute {
        val tree = Folder.get(this)
        val read = try {
            (if (tree == null) Folder.starters(this) else Folder.read(this, tree)) to null
        } catch (e: Exception) { // The provider's: access gone, folder gone, and more
            emptyList<Pair<String, String>>() to (e.message ?: e.toString())
        }
        runOnUiThread {
            if (isDestroyed) return@runOnUiThread
            // While an action runs, the latest read waits: none, when the files are back as shown.
            if (running != null) pending = read.takeIf { it != shown } else if (read != shown) fragments(read)
        }
    }

    /** The fragments' cards: one open at a time, as last opened; the first before any was. */
    private val sections get() = getSharedPreferences("sections", MODE_PRIVATE)

    /**
     * Each fragment for this device: a card with its title, which opens to its actions as rows and closes again; or
     * why there are none.
     */
    private fun fragments(read: Pair<List<Pair<String, String>>, String?>) {
        shown = read
        val (files, error) = read
        val list = find<LinearLayout>(R.id.fragments)
        list.removeAllViews()
        val fragments = files.map { (name, text) -> fragment(name, text) }
            .filter { it.isFor(Build.MODEL) && it.actions.isNotEmpty() }
        pickable.clear()
        unpickable.clear()
        val actions = fragments.filter { !it.macros }.flatMap { it.actions }
        byName = actions.associateBy { it.name }
        twice = actions.groupingBy { it.name }.eachCount().filterValues { it > 1 }.keys
        val chosen = sections.getString(KEY_OPEN, null)
        val open = if (chosen == "" || fragments.any { it.title == chosen }) chosen else fragments.firstOrNull()?.title
        val folds = ArrayList<(Boolean, Boolean) -> Unit>()
        for ((index, fragment) in fragments.withIndex()) {
            val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            list.addView(card, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                if (index > 0) topMargin = (8 * resources.displayMetrics.density).toInt()
            })
            val head = layoutInflater.inflate(R.layout.section, card, false)
            val title = head.findViewById<TextView>(R.id.section_title)
            val chevron = head.findViewById<View>(R.id.section_chevron)
            title.text = fragment.title
            val n = fragment.actions.size
            val count = if (fragment.macros) R.plurals.macros_count else R.plurals.actions_count
            head.findViewById<TextView>(R.id.section_meta).apply {
                text = "%d".format(n) // The number alone: the title and rows say what they are
                contentDescription = resources.getQuantityString(count, n, n) // TalkBack: "8 actions"
            }
            card.addView(head)
            val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            card.addView(body, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            var scroll: LayoutTransition.TransitionListener? = null // An open still to scroll into view
            val fold = { on: Boolean, slide: Boolean ->
                scroll?.let { card.layoutTransition.removeTransitionListener(it) }
                scroll = null
                body.shown = on
                head.setBackgroundResource(if (on) R.drawable.list_first else R.drawable.list_one)
                title.setTextColor(getColor(if (on) R.color.accent_text else R.color.text))
                if (slide) chevron.animate().rotation(if (on) 180f else 0f).duration = MOVE_MS
                else chevron.rotation = if (on) 180f else 0f
                head.stateDescription = getString(if (on) R.string.expanded else R.string.collapsed)
            }
            folds += fold
            fold(fragment.title == open, false)
            head.setOnClickListener {
                val on = !body.shown
                for (f in folds) if (f !== fold) f(false, true)
                fold(on, true)
                if (on) scroll = into(card) { scroll === it }.also { card.layoutTransition.addTransitionListener(it) }
                sections.edit().putString(KEY_OPEN, if (on) fragment.title else "").apply()
            }
            val rows = rows(body, fragment.actions.map { it.name to it.about })
            for ((row, action) in rows.zip(fragment.actions)) {
                row.view.setOnClickListener { if (fragment.macros) tapMacro(row, action) else tap(row, action) }
                row.view.setOnLongClickListener {
                    edit(row, fragment.file, action, fragment.macros)
                    true
                }
                if (fragment.macros) unpickable += row else pickable += row to action.name
            }
            card.layoutTransition = LayoutTransition().apply {
                setDuration(MOVE_MS)
                // The card grows while its rows fade in, and shrinks while they fade out: not one after the other.
                setStartDelay(LayoutTransition.APPEARING, 0)
                setStartDelay(LayoutTransition.CHANGE_DISAPPEARING, 0)
            }
        }
        picked.retainAll(byName.keys) // Gone from the files meanwhile
        marks()
        val note = find<TextView>(R.id.fragments_note)
        when {
            error != null -> note(note, getString(R.string.folder_error, error), R.color.warning)
            fragments.isEmpty() -> note(note, getString(R.string.no_actions), R.color.text2)
            else -> note.shown = false
        }
    }

    /**
     * Scrolls all of [card] into view, with the margin below it and clear of the head, once it has grown. Not before:
     * while the card and the page grow, animated, a scroll stops at their height so far. [current]: the open is still
     * the latest.
     */
    private fun into(card: ViewGroup, current: (LayoutTransition.TransitionListener) -> Boolean) =
        object : LayoutTransition.TransitionListener {
            private var done = false

            override fun startTransition(t: LayoutTransition, c: ViewGroup?, v: View?, type: Int) = Unit

            override fun endTransition(t: LayoutTransition, c: ViewGroup?, v: View?, type: Int) {
                if (done || type != LayoutTransition.CHANGE_APPEARING || t.isChangingLayout) return
                done = true
                card.post { t.removeTransitionListener(this) } // Not while it calls its listeners
                if (!current(this)) return
                val gap = (16 * resources.displayMetrics.density).toInt()
                card.requestRectangleOnScreen(Rect(0, -pages[0].paddingTop, card.width, card.height + gap), false)
            }
        }

    /**
     * A tap on [row], [action]'s: [go] when nothing else runs and Tweakerz is paired; for one that asks for an [app],
     * with the one chosen in the popup for it; for a [confirm] one, once Run in the popup that asks first is tapped.
     * Of what it runs, the [unseen] actions, new or changed outside Tweakerz, show themselves in that popup first.
     */
    private fun tapped(row: Row, action: Action, confirm: Boolean, app: Boolean, unseen: List<Action>,
        go: (App?) -> Unit) {
        if (running != null) return
        if (AdbKey.paired(this) == null) return row.say(getString(R.string.pair_first), Kind.BAD)
        fun then(chosen: App?) {
            if (!confirm && unseen.isEmpty()) {
                if (running == null) go(chosen)
                return
            }
            val name = if (chosen == null) action.name else "${action.name}: ${chosen.label}"
            if (unseen.isEmpty()) return ask(name, action.about, getString(R.string.run)) {
                if (running == null) go(chosen)
            }
            val lines = unseen.joinToString("\n\n") { // As in their files, tags and all
                block(it.name, it.about, it.commands, it.measure, it.confirm, it.app)
            }
            ask(name, getString(R.string.unseen), getString(R.string.run), commands = lines) {
                Seen.add(this, unseen)
                if (running == null) go(chosen)
            }
        }
        if (app) chooseApp(::then) else then(null)
    }

    /** Of [actions], those whose commands Tweakerz hasn't seen: see [Seen]. */
    private fun unseen(actions: List<Action>) = actions.distinct().filter { !Seen.has(this, it) }

    /**
     * A popup that asks before [go]: [name], [text] under it, [commands] to look at if any, Cancel, and [ok] to go on,
     * red for a [risky] one.
     */
    private fun ask(name: String, text: String, ok: String, risky: Boolean = false, commands: String? = null,
        go: () -> Unit) {
        val view = layoutInflater.inflate(R.layout.ask, FrameLayout(this), false)
        view.findViewById<TextView>(R.id.popup_name).text = name
        view.findViewById<TextView>(R.id.ask_text).apply {
            this.text = text
            shown = text.isNotEmpty()
        }
        view.findViewById<TextView>(R.id.ask_commands).apply {
            this.text = commands
            shown = commands != null
            maxHeight = resources.displayMetrics.heightPixels * 2 / 5 // Long ones scroll: the buttons stay in sight
            movementMethod = ScrollingMovementMethod.getInstance()
        }
        val button = view.findViewById<TextView>(R.id.ask_ok)
        button.text = ok
        if (risky) { // As the editor's Delete: red on the gray pill, which reads in the dark too
            button.setBackgroundResource(R.drawable.pill)
            button.setTextColor(getColor(R.color.warning))
        }
        val dialog = popup(view)
        view.findViewById<View>(R.id.ask_cancel).setOnClickListener { dialog.dismiss() }
        button.setOnClickListener {
            dialog.dismiss()
            go()
        }
        open(dialog, typing = false)
    }

    private fun tap(row: Row, action: Action) {
        if (picking) {
            if (!picked.remove(action.name)) picked += action.name
            return marks()
        }
        tapped(row, action, action.confirm, action.app, unseen(listOf(action))) { app ->
            start(row, app?.label) { Actions.run(this, action, app?.pkg) }
        }
    }

    /**
     * A macro: its actions found by name, then run as one; it confirms first, or asks for an app, when one of them
     * does, or itself. Not when a name is in more than one file: which one runs mustn't depend on the files' order.
     */
    private fun tapMacro(row: Row, macro: Action) {
        if (picking || running != null) return
        val names = steps(macro)
        names.firstOrNull { it !in byName }?.let { return row.say(getString(R.string.missing_step, it), Kind.BAD) }
        names.firstOrNull { it in twice }?.let { return row.say(getString(R.string.twice_step, it), Kind.BAD) }
        val steps = names.map { byName.getValue(it) }
        tapped(row, macro, macro.confirm || steps.any { it.confirm }, macro.app || steps.any { it.app },
            unseen(listOf(macro) + steps)) { app ->
            start(row, app?.label) { Actions.macro(this, macro, steps, app?.pkg) }
        }
    }

    /** Picking actions for a macro, or done with it: by the button in the head, Back, another tab or Settings. */
    private fun pick(on: Boolean) {
        if (on == picking) return
        picking = on
        picked.clear()
        if (on) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, stopPicking)
        } else {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(stopPicking)
        }
        find<TextView>(R.id.pick_note).apply {
            setText(R.string.pick_hint)
            setTextColor(getColor(R.color.text2))
        }
        marks()
    }

    /** Each row's ring or number while picking, the rest dimmed; the button lit; the bar, Save once one is picked. */
    private fun marks() {
        for ((row, name) in pickable) row.mark(if (picking) picked.indexOf(name) + 1 else null)
        for (row in unpickable) row.view.alpha = if (picking) 0.5f else 1f
        find<ImageView>(R.id.pick).apply {
            backgroundTintList = if (picking) ColorStateList.valueOf(getColor(R.color.chosen)) else null
            imageTintList = if (picking) ColorStateList.valueOf(getColor(R.color.accent_text)) else null
            isSelected = picking // TalkBack says so
        }
        find<View>(R.id.pick_bar).shown = picking
        find<View>(R.id.save_macro).apply {
            isEnabled = picked.isNotEmpty()
            alpha = if (isEnabled) 1f else 0.5f
        }
    }

    /** The picked actions as a new macro, in Macros.txt: a name, what it does and what it measures first. */
    private fun saveMacro() {
        if (picked.isEmpty()) return
        val tree = Folder.get(this)
            ?: return note(find(R.id.pick_note), getString(R.string.needs_folder), R.color.warning)
        editor(Popup.MACRO, null, picked.joinToString("\n"), Folder.MACROS) { block ->
            Folder.add(this, tree, Folder.MACROS, block ?: return@editor null) // No Delete here
            Seen.wrote(this, Folder.MACROS, block)
            runOnUiThread { pick(false) }
            null
        }
    }

    /**
     * [job] off the main thread, the row busy meanwhile; then what it said, or its error, after the name of the app it
     * ran on, [label], if any; the gauges anew, and the fragments if they changed meanwhile.
     */
    private fun start(row: Row, label: String?, job: () -> Said) {
        running = row
        row.busy()
        thread {
            val said = try {
                job()
            } catch (e: Exception) {
                Said(e.message ?: e.toString(), Kind.BAD)
            }
            runOnUiThread {
                running = null
                if (isDestroyed) return@runOnUiThread
                row.say(if (label == null) said.text else "$label: ${said.text}", said.kind)
                gauges()
                pending?.let {
                    pending = null
                    if (it != shown) fragments(it)
                }
            }
        }
    }

    /**
     * The command box: Run, or Go on the keyboard; what the command printed, and its exit code. Save beside Run, for a
     * command that went well while the box holds it: in Saved.txt, as an action.
     */
    private fun commands() {
        val box = find<EditText>(R.id.command)
        val run = find<TextView>(R.id.run)
        val save = find<TextView>(R.id.save)
        val output = find<TextView>(R.id.output)
        val saveNote = find<TextView>(R.id.save_note)
        var good: String? = null // The command that went well
        fun savable(on: Boolean) {
            save.isEnabled = on
            save.alpha = if (on) 1f else 0.5f
        }
        fun go() {
            val line = box.text.toString().trim()
            if (line.isEmpty() || !run.isEnabled) return
            output.shown = true
            saveNote.shown = false
            good = null
            savable(false)
            fun show(text: String, ok: Boolean) {
                output.text = text
                output.setTextColor(getColor(if (ok) R.color.text else R.color.warning))
            }
            if (AdbKey.paired(this) == null) return show(getString(R.string.pair_first), ok = false)
            run.isEnabled = false
            run.alpha = 0.5f
            show(getString(R.string.running), ok = true)
            thread {
                val (text, ok) = try {
                    val result = Wireless.run(this, line)
                    // Each on a line of its own: output without a newline at its end would run into the next.
                    listOf(printed(result.out), printed(result.err), getString(R.string.exit_code, result.exit))
                        .filter { it.isNotEmpty() }.joinToString("\n") to (result.exit == 0)
                } catch (e: Exception) {
                    (e.message ?: e.toString()) to false
                }
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    show(text, ok)
                    run.isEnabled = true
                    run.alpha = 1f
                    good = if (ok) line else null
                    savable(ok && box.text.toString().trim() == line)
                }
            }
        }
        run.setOnClickListener { go() }
        box.setOnEditorActionListener { _, action, _ -> (action == EditorInfo.IME_ACTION_GO).also { if (it) go() } }
        box.changed { savable(good != null && it.trim() == good) } // Save is for the command that ran
        box.clearedBy(find(R.id.command_clear))
        save.setOnClickListener {
            val command = good ?: return@setOnClickListener
            val tree = Folder.get(this)
                ?: return@setOnClickListener note(saveNote, getString(R.string.needs_folder), R.color.warning)
            editor(Popup.SAVE, null, command, Folder.SAVED) { block ->
                Folder.add(this, tree, Folder.SAVED, block ?: return@editor null) // No Delete here
                Seen.wrote(this, Folder.SAVED, block)
                runOnUiThread {
                    good = null
                    savable(false)
                    note(saveNote, getString(R.string.saved, Folder.SAVED), R.color.success)
                }
                null
            }
        }
    }

    /** Long-pressed: [action] of fragment file [file], a [macro] or not, in the popup, to edit or delete. */
    private fun edit(row: Row, file: String, action: Action, macro: Boolean) {
        if (picking || running == row) return
        val tree = Folder.get(this) ?: return row.say(getString(R.string.needs_folder), Kind.BAD)
        editor(if (macro) Popup.EDIT_MACRO else Popup.EDIT, action, action.commands, file) { block ->
            if (!Folder.edit(this, tree, file, action, block)) return@editor getString(R.string.changed_meanwhile)
            if (block != null) Seen.wrote(this, file, block) // In sight while edited
            null
        }
    }

    /**
     * The popup for an action or a macro, as [popup] is for: [action] to edit or delete, or a new one for [commands],
     * a command that went well or the picked actions' names; [file] the one it's in. [write] gets the action's lines,
     * or null to delete it, off the main thread; it says what went wrong, or null when done: then the popup goes and
     * the fragments are read anew. Delete asks first, in a popup of its own.
     */
    private fun editor(popup: Popup, action: Action?, commands: String, file: String, write: (String?) -> String?) {
        val view = layoutInflater.inflate(R.layout.editor, FrameLayout(this), false)
        val name = view.findViewById<EditText>(R.id.edit_name)
        val about = view.findViewById<EditText>(R.id.edit_about)
        val lines = view.findViewById<EditText>(R.id.edit_commands)
        val measure = view.findViewById<Choices>(R.id.edit_measure)
        val confirm = view.findViewById<Choices>(R.id.edit_confirm)
        val app = view.findViewById<Choices>(R.id.edit_app)
        val note = view.findViewById<TextView>(R.id.edit_note)
        val delete = view.findViewById<TextView>(R.id.edit_delete)
        val save = view.findViewById<TextView>(R.id.edit_save)
        view.findViewById<TextView>(R.id.popup_name).setText(popup.title)
        lines.setText(commands)
        if (popup.lines == null) {
            view.findViewById<View>(R.id.edit_more).shown = false
            about.imeOptions = EditorInfo.IME_ACTION_DONE
        } else {
            view.findViewById<TextView>(R.id.edit_lines_label).setText(popup.lines)
        }
        view.findViewById<View>(R.id.edit_measure_box).shown = popup.measure
        view.findViewById<View>(R.id.edit_confirm_box).shown = popup.confirm // A macro keeps its own tag, unseen
        view.findViewById<View>(R.id.edit_app_box).shown = popup.app // The same
        if (!popup.delete) delete.visibility = View.INVISIBLE // Keeps Cancel and Save at the end
        if (action != null) {
            name.setText(action.name)
            about.setText(action.about)
        }
        measure.choose(when (action?.measure) {
            null -> 0
            Measure.MEMORY -> 1
            Measure.STORAGE -> 2
        })
        confirm.choose(if (action?.confirm == true) 1 else 0)
        app.choose(if (action?.app == true) 1 else 0)
        for (choices in listOf(measure, confirm, app)) for (i in 0 until choices.childCount) {
            choices.getChildAt(i).setOnClickListener { if (i != choices.chosen) choices.choose(i, slide = true) }
        }
        val dialog = popup(view)
        fun busy(on: Boolean) {
            for (v in listOf(save, delete)) {
                v.isEnabled = !on
                v.alpha = if (on) 0.5f else 1f
            }
        }
        fun go(block: String?) {
            busy(true)
            thread {
                val error = try {
                    write(block)
                } catch (e: Exception) {
                    e.message ?: e.toString()
                }
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    busy(false)
                    if (error != null) return@runOnUiThread note(note, error, R.color.warning)
                    dialog.dismiss()
                    load()
                }
            }
        }
        fun save() {
            val title = name.text.toString().trim()
            if (title.isEmpty()) {
                name.requestFocus()
                return
            }
            if (lines.text.isBlank()) {
                lines.requestFocus()
                return
            }
            val tag = listOf(null, Measure.MEMORY, Measure.STORAGE)[measure.chosen]
            go(block(title, about.text.toString(), lines.text.toString(), tag, confirm.chosen == 1, app.chosen == 1))
        }
        delete.setOnClickListener {
            ask(action?.name.orEmpty(), getString(R.string.delete_from, file),
                getString(R.string.delete), risky = true) { go(null) }
        }
        save.setOnClickListener { save() }
        about.setOnEditorActionListener { _, id, _ -> (id == EditorInfo.IME_ACTION_DONE).also { if (it) save() } }
        view.findViewById<View>(R.id.edit_cancel).setOnClickListener { dialog.dismiss() }
        if (action == null) name.requestFocus()
        open(dialog, typing = action == null)
    }

    /**
     * The popup to choose an app in, for an action that asks for one: the apps you installed, or all of them, by
     * name, to search by name or package; a tap on one is [go] with it.
     */
    private fun chooseApp(go: (App) -> Unit) {
        val view = layoutInflater.inflate(R.layout.apps, FrameLayout(this), false)
        val search = view.findViewById<EditText>(R.id.apps_search)
        val which = view.findViewById<Choices>(R.id.apps_which)
        val list = view.findViewById<ListView>(R.id.apps_list)
        val note = view.findViewById<TextView>(R.id.apps_note)
        view.findViewById<TextView>(R.id.popup_name).setText(R.string.choose_app)
        list.layoutParams.height = minOf((APPS_DP * resources.displayMetrics.density).toInt(),
            resources.displayMetrics.heightPixels * 45 / 100)
        var all: List<App>? = null // Till read
        var listed = emptyList<App>()
        val adapter = object : BaseAdapter() {
            override fun getCount() = listed.size
            override fun getItem(position: Int) = listed[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = convertView ?: layoutInflater.inflate(R.layout.setting_row, parent, false)
                val app = listed[position]
                row.findViewById<TextView>(R.id.key).text = app.label
                row.findViewById<TextView>(R.id.value).text =
                    if (app.on) app.pkg else getString(R.string.app_disabled, app.pkg)
                return row
            }
        }
        list.adapter = adapter
        fun filter() {
            val read = all ?: return
            listed = appsMatching(read, search.text.toString(), which.chosen == 1)
            adapter.notifyDataSetChanged()
            if (listed.isEmpty()) note(note, getString(R.string.no_app_matches), R.color.text2) else note.shown = false
        }
        which.choose(0)
        for (i in 0 until which.childCount) which.getChildAt(i).setOnClickListener {
            if (i == which.chosen) return@setOnClickListener
            which.choose(i, slide = true)
            filter()
        }
        search.changed { filter() }
        search.setOnEditorActionListener { v, id, _ -> searched(v, id) }
        search.clearedBy(view.findViewById(R.id.apps_search_clear))
        val dialog = popup(view)
        list.setOnItemClickListener { _, _, position, _ ->
            dialog.dismiss()
            go(listed[position])
        }
        view.findViewById<View>(R.id.apps_cancel).setOnClickListener { dialog.dismiss() }
        note(note, getString(R.string.reading_apps), R.color.text2)
        thread {
            val read = runCatching { apps(this) } // The package manager's error, said: not an end to the app
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                read.onSuccess {
                    all = it
                    filter()
                }.onFailure { note(note, it.message ?: it.toString(), R.color.warning) }
            }
        }
        open(dialog, typing = false)
    }

    /** Search on the keyboard, in a search box: done typing, the keyboard goes, out of the list's way. */
    private fun searched(box: View, id: Int) = (id == EditorInfo.IME_ACTION_SEARCH).also {
        if (it) getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(box.windowToken, 0)
    }

    /** A popup holding [view], a card with a head (popup_head.xml), whose ✕ closes it; shown by [open]. */
    private fun popup(view: View) = Dialog(this, R.style.Ask).apply {
        setContentView(view)
        view.findViewById<View>(R.id.popup_close).setOnClickListener { dismiss() }
    }

    /** Shows [dialog], 482dp wide at most, or the screen's width less 64dp; the keyboard up when [typing]. */
    private fun open(dialog: Dialog, typing: Boolean) {
        dialog.show()
        dialog.window?.apply {
            val density = resources.displayMetrics.density
            val wide = minOf((POPUP_DP * density).toInt(), resources.displayMetrics.widthPixels -
                (POPUP_SIDES_DP * density).toInt())
            setLayout(wide, WindowManager.LayoutParams.WRAP_CONTENT)
            if (typing) setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }
    }

    /**
     * System: the search and the namespaces over every system setting, read by the shell the first time the tab
     * shows, and anew on a tap on it there; a tap on a setting, or on Add for a new one, opens its popup. Under the
     * search, Find changes; Undo in the head.
     */
    private fun system() {
        val list = find<ListView>(R.id.system_list)
        val head = layoutInflater.inflate(R.layout.system_head, list, false)
        list.addHeaderView(head, null, false)
        list.itemsCanFocus = true // The search keeps the keyboard as the list changes under it
        settingsShown = SettingsAdapter()
        list.adapter = settingsShown
        list.setOnItemClickListener { _, _, position, _ -> settingsShown.tapped(position - list.headerViewsCount) }
        search = head.findViewById(R.id.search)
        namespace = head.findViewById(R.id.namespace)
        systemNote = head.findViewById(R.id.system_note)
        toolNote = head.findViewById(R.id.tool_note)
        findTool = head.findViewById(R.id.find_changes)
        findTool.setOnClickListener { findChanges() }
        find<View>(R.id.undo).setOnClickListener { undo() }
        tools()
        namespace.choose(0)
        for (i in 0 until namespace.childCount) namespace.getChildAt(i).setOnClickListener {
            if (i == namespace.chosen) return@setOnClickListener
            namespace.choose(i, slide = true)
            filter()
        }
        search.changed { filter() }
        search.setOnEditorActionListener { v, id, _ -> searched(v, id) }
        search.clearedBy(head.findViewById(R.id.search_clear))
    }

    /** Every setting, by the shell, off the main thread; then those the search and namespace pick. */
    private fun readSettings() {
        if (reading) return
        if (AdbKey.paired(this) == null) return note(systemNote, getString(R.string.pair_first), R.color.warning)
        reading = true
        tools() // They'd wait for the read
        note(systemNote, getString(R.string.reading), R.color.text2)
        thread {
            val (read, error) = try {
                SystemSettings.read(this) to null
            } catch (e: Exception) {
                null to (e.message ?: e.toString())
            }
            runOnUiThread {
                reading = false
                if (isDestroyed) return@runOnUiThread
                tools()
                if (read == null) return@runOnUiThread note(systemNote, error.orEmpty(), R.color.warning)
                settingsAll = read
                filter()
            }
        }
    }

    /**
     * The settings the search and namespace pick, Add for a name no setting there has, and how many show; or what Find
     * changes found that they pick.
     */
    private fun filter() {
        val ns = if (namespace.chosen <= 0) null else NAMESPACES[namespace.chosen - 1]
        val query = search.text.toString()
        found?.let { changes ->
            val picked = matchingChanges(changes, query, ns)
            settingsShown.show(picked)
            val n = picked.size
            return note(systemNote, when {
                changes.isEmpty() -> getString(R.string.nothing_changed)
                n == changes.size -> resources.getQuantityString(R.plurals.changes_count, n, n)
                else -> resources.getQuantityString(R.plurals.changes_count_of, changes.size, n, changes.size)
            }, R.color.text2)
        }
        val all = settingsAll ?: return
        settingsShown.show(matching(all, query, ns), newKey(all, query, ns))
        val n = settingsShown.items.size
        note(systemNote, if (n == all.size) resources.getQuantityString(R.plurals.count, n, n)
        else resources.getQuantityString(R.plurals.count_of, all.size, n, all.size), R.color.text2)
    }

    /** The settings shown, a row each, as one card; last, Add, for a new one. Or what Find changes found. */
    private inner class SettingsAdapter : BaseAdapter() {
        var items = emptyList<Setting>()
            private set
        private var add: String? = null
        private var changes: List<Change>? = null

        fun show(items: List<Setting>, add: String?) {
            this.items = items
            this.add = add
            changes = null
            notifyDataSetChanged()
        }

        fun show(changes: List<Change>) {
            items = emptyList()
            add = null
            this.changes = changes
            notifyDataSetChanged()
        }

        override fun getCount() = changes?.size ?: (items.size + if (add != null) 1 else 0)
        override fun getItem(position: Int): Any = changes?.get(position) ?: items.getOrNull(position) ?: add.orEmpty()
        override fun getItemId(position: Int) = position.toLong()

        /** A change to a property or a flag can't be set here: its row takes no tap. */
        override fun isEnabled(position: Int) = changes?.get(position)?.ns?.let { it in NAMESPACES } ?: true
        override fun areAllItemsEnabled() = false

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: layoutInflater.inflate(R.layout.setting_row, parent, false)
            view.setBackgroundResource(when {
                count == 1 -> R.drawable.list_one
                position == 0 -> R.drawable.list_first
                position == count - 1 -> R.drawable.list_last
                else -> R.drawable.list_mid
            })
            changes?.get(position)?.let {
                view.findViewById<TextView>(R.id.key).text = it.key
                view.findViewById<TextView>(R.id.value).text =
                    getString(R.string.now_then, it.ns, shortly(it.then), shortly(it.now)) // As was → now
                return view
            }
            val setting = items.getOrNull(position)
            view.findViewById<TextView>(R.id.key).text = setting?.key ?: getString(R.string.add_setting, add)
            view.findViewById<TextView>(R.id.value).text = if (setting == null) getString(R.string.new_setting)
            else "${setting.ns} · ${setting.value.ifEmpty { getString(R.string.nothing) }}"
            return view
        }

        fun tapped(position: Int) {
            changes?.getOrNull(position)?.let { change ->
                settingsAll?.firstOrNull { it.ns == change.ns && it.key == change.key }?.let { change(it, it.key) }
                return
            }
            val setting = items.getOrNull(position)
            if (setting != null) change(setting, setting.key) else add?.let { change(null, it) }
        }
    }

    /**
     * The popup for setting [key]: [old] as it stands, its namespace and value, or, for a new one, the namespace to
     * put it in; its value to change. Saved, the list shows it at once, without a read.
     */
    private fun change(old: Setting?, key: String) {
        if (reading) return // Busy: [old] may be about to change, and Save would keep the wrong one for Undo
        val view = layoutInflater.inflate(R.layout.setting, FrameLayout(this), false)
        val was = view.findViewById<TextView>(R.id.set_was)
        val where = view.findViewById<Choices>(R.id.set_ns)
        val value = view.findViewById<EditText>(R.id.set_value)
        val note = view.findViewById<TextView>(R.id.set_note)
        val save = view.findViewById<TextView>(R.id.set_save)
        view.findViewById<TextView>(R.id.popup_name).apply {
            text = key
            setTextIsSelectable(true)
        }
        if (old != null) {
            was.text = getString(R.string.ns_was, old.ns, old.value.ifEmpty { getString(R.string.nothing) })
            value.setText(old.value)
            value.setSelection(value.text.length)
        } else {
            was.setText(R.string.new_setting)
            where.shown = true
            where.choose(maxOf(0, namespace.chosen - 1)) // The namespace looked in, or Global
            for (i in 0 until where.childCount) where.getChildAt(i).setOnClickListener {
                if (i != where.chosen) where.choose(i, slide = true)
            }
        }
        val dialog = popup(view)
        fun save() {
            if (reading) return note(note, getString(R.string.working), R.color.text2) // One write at a time
            val ns = old?.ns ?: NAMESPACES[where.chosen]
            val text = value.text.toString()
            reading = true
            tools()
            save.isEnabled = false
            save.alpha = 0.5f
            thread {
                val error = try {
                    SystemSettings.put(this, ns, key, text)
                    null
                } catch (e: Exception) {
                    e.message ?: e.toString()
                }
                runOnUiThread {
                    reading = false
                    if (isDestroyed) return@runOnUiThread
                    save.isEnabled = true
                    save.alpha = 1f
                    if (error == null && old?.value != text) {
                        undos += listOf(Change(ns, key, text, old?.let { valueOf(it.value) }))
                    }
                    tools()
                    if (error != null) { // Under Find changes when the popup was closed meanwhile
                        return@runOnUiThread note(if (dialog.isShowing) note else toolNote, error, R.color.warning)
                    }
                    applied(ns, key, text)
                    filter()
                    dialog.dismiss()
                }
            }
        }
        save.setOnClickListener { save() }
        value.setOnEditorActionListener { _, id, _ -> (id == EditorInfo.IME_ACTION_DONE).also { if (it) save() } }
        view.findViewById<View>(R.id.set_cancel).setOnClickListener { dialog.dismiss() }
        value.requestFocus()
        open(dialog, typing = true)
    }

    /**
     * Find changes, and the head's Undo, shown while there's something to undo: off and dimmed while the settings are
     * read or put.
     */
    private fun tools() {
        for (tool in listOf(findTool, find<View>(R.id.undo))) {
            tool.isEnabled = !reading
            tool.alpha = if (reading) 0.5f else 1f
        }
        icons()
    }

    /** [value] in a row's gray line: on one line, cut short when long; – for none, "" for an empty one. */
    private fun shortly(value: String?): String {
        if (value == null) return getString(R.string.nothing)
        if (value.isEmpty()) return "\"\""
        val line = value.replace(Regex("""\s+"""), " ").trim()
        return if (line.length > 40) line.take(39) + "…" else line
    }

    /**
     * [value] for [key] in [ns] as it now is, or none for null: in the list without a read, and in what Find changes
     * found, which a change set back as it was leaves.
     */
    private fun applied(ns: String, key: String, value: String?) {
        settingsAll = settingsAll?.let { all ->
            val rest = all.filterNot { it.ns == ns && it.key == key }
            (if (value == null) rest else rest + Setting(ns, key, value)).sortedWith(BY_NAME)
        }
        found = found?.mapNotNull {
            if (it.ns != ns || it.key != key) it else it.copy(now = value).takeIf { c -> c.now != c.then }
        }
    }

    /**
     * Undo: the latest change still to undo, one made in the list or what Find changes found, put back as it was, off
     * the main thread; what it did shows under Find changes, the list back at its top to show it.
     */
    private fun undo() {
        val step = undos.lastOrNull() ?: return
        if (reading) return
        reading = true
        tools()
        find<ListView>(R.id.system_list).smoothScrollToPositionFromTop(0, 0) // Not setSelection: no header by keys
        note(toolNote, getString(R.string.undoing), R.color.text2)
        thread {
            val (failed, error) = try {
                SystemSettings.putAll(this, step) to null
            } catch (e: Exception) { // As without Wi-Fi: it stays, to try again
                null to (e.message ?: e.toString())
            }
            runOnUiThread {
                reading = false
                if (failed != null) undos.removeIf { it === step } // Done; what didn't go wouldn't on a second try
                if (isDestroyed) return@runOnUiThread
                tools()
                if (failed == null) return@runOnUiThread note(toolNote, error.orEmpty(), R.color.warning)
                for (c in step) if (c !in failed) applied(c.ns, c.key, c.then)
                if (failed.isEmpty()) {
                    note(toolNote, resources.getQuantityString(R.plurals.undone, step.size, step.size), R.color.success)
                } else {
                    val names = failed.joinToString(", ") { "${it.ns}/${it.key}" }
                    note(toolNote, getString(R.string.undo_failed, names), R.color.warning)
                }
                filter()
            }
        }
    }

    /**
     * Find changes: a tap notes every setting, property and flag; coming back to the app, or a tap on Compare, shows
     * what changed since in the list, as was → now; Show all, the list again.
     */
    private fun findChanges() {
        when {
            found != null -> {
                found = null
                toolNote.shown = false
                findTool.setText(R.string.find_changes)
                filter()
            }
            before != null -> compare()
            else -> snapshot(null)
        }
    }

    /** Find changes' snapshot, off the main thread: kept as [before], or, with [then] the one before, compared. */
    private fun snapshot(then: List<Setting>?) {
        if (AdbKey.paired(this) == null) return note(toolNote, getString(R.string.pair_first), R.color.warning)
        if (reading) return
        reading = true
        away = false
        tools()
        note(toolNote, getString(if (then == null) R.string.noting else R.string.looking), R.color.text2)
        thread {
            val (now, error) = try {
                SystemSettings.dump(this) to null
            } catch (e: Exception) {
                null to (e.message ?: e.toString())
            }
            runOnUiThread {
                reading = false
                if (isDestroyed) return@runOnUiThread
                tools()
                if (now == null) return@runOnUiThread note(toolNote, error.orEmpty(), R.color.warning)
                settingsAll = now.filter { it.ns in NAMESPACES } // As read for it: the list too
                if (then == null) {
                    before = now
                    note(toolNote, getString(R.string.watching), R.color.text2)
                    findTool.setText(R.string.compare)
                } else {
                    before = null
                    found = changed(then, now)
                    val undoable = found.orEmpty().filter { it.ns in NAMESPACES && it.undoable }
                    if (undoable.isNotEmpty()) undos += undoable
                    tools()
                    toolNote.shown = false
                    findTool.setText(R.string.show_all)
                }
                filter()
            }
        }
    }

    /** What changed since Find changes' snapshot: in the list, in the settings' place. */
    private fun compare() {
        snapshot(before ?: return)
    }

    /** Settings: Wireless debugging Off and On, Pair; the fragments' folder; Appearance and the version. */
    private fun settingsCards() {
        val wireless = find<Choices>(R.id.wireless)
        for (i in 0 until wireless.childCount) wireless.getChildAt(i).setOnClickListener {
            if (!Wireless.canSwitch(this) || i == wireless.chosen) return@setOnClickListener
            wireless.choose(i, slide = true) {
                Wireless.set(this, i == 1)
                shellState()
            }
        }
        find<View>(R.id.pair).setOnClickListener { pair() }
        folderState()
        find<View>(R.id.choose_folder).setOnClickListener { chooseFolder() }
        val appearance = find<Choices>(R.id.appearance)
        appearance.choose(Appearance.get(this))
        for (i in 0 until appearance.childCount) appearance.getChildAt(i).setOnClickListener {
            if (i == appearance.chosen) return@setOnClickListener
            // The pill slides first: a new mode has Android rebuild the screen, which would cut the slide short.
            appearance.choose(i, slide = true) { Appearance.set(this, i) }
        }
        find<TextView>(R.id.copyright).text = getString(R.string.copyright, BuildConfig.VERSION_NAME)
    }

    /** The fragments' folder, or none yet, and this device's model for a fragment's Model line. */
    private fun folderState() {
        val tree = Folder.get(this)
        note(find(R.id.folder), if (tree == null) getString(R.string.folder_none)
        else Folder.name(tree), R.color.text2)
        find<TextView>(R.id.model).text = getString(R.string.model_is, Build.MODEL)
    }

    /** The system's folder picker, at the folder chosen before if there is one. */
    @Suppress("DEPRECATION") // The framework Activity's own; no AndroidX here
    private fun chooseFolder() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        Folder.get(this)?.let { intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, it) }
        startActivityForResult(intent, CHOOSE)
    }

    /** Wireless debugging as it stands, which Tweakerz may switch once paired; and how pairing stands. */
    private fun shellState() {
        val wireless = find<Choices>(R.id.wireless)
        val on = if (Wireless.isOn(this)) 1 else 0
        if (wireless.chosen != on) wireless.choose(on)
        val can = Wireless.canSwitch(this)
        wireless.alpha = if (can) 1f else 0.5f
        for (i in 0 until wireless.childCount) wireless.getChildAt(i).isEnabled = can // TalkBack: disabled
        val (text, color) = when {
            !Wireless.developerOptions(this) -> R.string.developer_off to R.color.warning
            AdbKey.paired(this) == null -> R.string.not_paired to R.color.text2
            !can -> R.string.paired_no_switch to R.color.warning
            else -> R.string.paired_ok to R.color.text2 // As it should be: no news
        }
        find<TextView>(R.id.shell_state).apply {
            setText(text)
            setTextColor(getColor(color))
        }
        val pair = find<View>(R.id.pair) // Not while paired: back once adbd refuses the key, or the grant is gone
        pair.isEnabled = AdbKey.paired(this) == null || !can
        pair.alpha = if (pair.isEnabled) 1f else 0.5f
    }

    /**
     * Opens Developer options with [PairActivity] beside it. Asks first for local network access, which finding the
     * pairing dialog needs on Android 17.
     */
    private fun pair() {
        if (Build.VERSION.SDK_INT >= 37 && !Discovery.allowed(this)) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_LOCAL_NETWORK), 1)
            return
        }
        PairActivity.open(this)
    }

    private companion object {
        /**
         * Find changes' snapshot, while it waits for changes; main thread only. Kept beyond the screen: a change of
         * dark theme, font size or display size, the very changes it may wait for, makes the screen anew.
         */
        var before: List<Setting>? = null

        /** What Undo puts back, the latest last: each a change in the list, or what Find changes found. */
        val undos = ArrayList<List<Change>>()
    }
}
