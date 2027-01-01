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
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.os.SystemClock
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.Settings
import android.text.method.ScrollingMovementMethod
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams
import android.view.ViewGroup.MarginLayoutParams
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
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
private const val PROPERTIES = 3 // And Properties'
private const val MONITOR = 4 // And Monitor's
private const val BRAND_DP = 597 // From this width, a tablet upright, a tab's head names its page after the app
private const val POPUP_DP = 482 // A popup is this wide at most
private const val POPUP_SIDES_DP = 64 // And leaves this much of a narrower screen beside it
private const val KEY = "function_key" // What the function key runs: the preferences' name, and their keys
private const val KEY_FILE = "file"
private const val KEY_NAME = "name"
private const val KEY_HASH = "hash"
private const val APPS_DP = 420 // A popup's list of apps or actions is this tall at most, or 45% of the screen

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
 * The app's one screen: the head, with the gear for Settings; the tabs, Actions, Commands, System and Properties; and
 * Settings in their place when open. Actions has this device with its gauges and the fragments' actions and macros, a
 * card for each that folds, a long press to edit one, and in the head the button to pick actions for a new macro and
 * the function key, which runs the one chosen for it; Commands a
 * command of your own; System every system setting, and Properties every system property, each with Undo in the head.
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
    private var networkDenied = false // Local network access, just now: Android may not ask again

    /** Whether actions are being picked for a macro: a tap then picks or drops one. */
    private var picking = false

    /** The names of the actions picked, in the order picked: the order they will run in. */
    private val picked = ArrayList<String>()

    /** The rows that may be picked, with their action's name; and those that may not, macros, dimmed meanwhile. */
    private val pickable = ArrayList<Pair<Row, String>>()
    private val unpickable = ArrayList<Row>()

    /** The fragments as their cards show them; and for each action its row, and its card opened to that row. */
    private var fragments = emptyList<Fragment>()
    private val places = HashMap<Action, Place>()

    private class Place(val row: Row, val open: () -> Unit)

    /** The actions a macro may run, by name, in the fragments for this device. */
    private var byName = emptyMap<String, Action>()

    /** The names more than one of those actions has: a macro can't tell which one to run. */
    private var twice = emptySet<String>()

    /** Monitor's page: the CPU, the GPU and the battery, each second while it shows. */
    private lateinit var monitor: MonitorPage
    private var resumed = false // Between onResume and onPause: Monitor reads only then

    /** System's list of settings and Properties' of properties. */
    private lateinit var system: Listing
    private lateinit var properties: Listing

    /** Reads the fragments, one read at a time, in order. */
    private val reader = Executors.newSingleThreadExecutor()

    /** The fragments' files as shown, name and text, and why there are none; null before the first read. */
    private var loaded: Pair<List<Pair<String, String>>, String?>? = null // Only the reader accesses this.

    /** The rows by their [Row.key]: the row of the [job] that runs, and of what it said, as the cards are made anew. */
    private val keyed = HashMap<RowKey, Row>()

    /** The storage's size as sold, as Settings gives it: read once, off the main thread. 0 until then. */
    private var storageTotal = 0L

    /** Android's name, as "Cinnamon Bun": read once with the storage's size; "" until then, or where it can't be. */
    private var codename = ""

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
        pages = arrayOf(find(R.id.page_actions), find(R.id.page_commands), find(R.id.page_system),
            find(R.id.page_properties), find(R.id.page_monitor))
        monitor = MonitorPage(this, pages[MONITOR], ::waits)
        settingsPage = find(R.id.page_settings)
        val head = find<Glass>(R.id.head)
        head.behind = find(R.id.behind)
        // The pages start under the head and scroll on under it: as tall as it is, without the tabs on Settings.
        head.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) head.post { under(bottom - top) }
        }
        val bar = find<Glass>(R.id.pick_bar)
        bar.behind = head.behind
        // Actions ends over the bar while it shows, as tall as it is, and scrolls on under it.
        bar.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) bar.post { foot() }
        }
        memoryText = find(R.id.memory_text)
        memoryGauge = find(R.id.memory_gauge)
        storageText = find(R.id.storage_text)
        storageGauge = find(R.id.storage_gauge)
        job?.screen = this // Made anew while an action runs: it ends here
        if (!undosRead) {
            undosRead = true
            val kept = getSharedPreferences(UNDO, MODE_PRIVATE)
            settingUndos += changes(kept.getString(UNDO_SETTINGS, null).orEmpty())
            propertyUndos += changes(kept.getString(UNDO_PROPERTIES, null).orEmpty())
        }
        system = Listing(R.id.system_list, properties = false, settingUndos)
        properties = Listing(R.id.properties_list, properties = true, propertyUndos)
        find<View>(R.id.undo).setOnClickListener { listing(tabs.chosen)?.undo() }
        for (i in 0 until tabs.childCount) tabs.getChildAt(i).setOnClickListener {
            if (i == tabs.chosen) listing(i)?.read() // Tapped again: anew
            show(i)
        }
        show(savedInstanceState?.getInt(KEY_TAB) ?: 0)
        find<View>(R.id.mark_icon).rounded(7)
        find<View>(R.id.gear).setOnClickListener { settings(true) }
        find<View>(R.id.pick).setOnClickListener { pick(!picking) }
        find<View>(R.id.save_macro).setOnClickListener { saveMacro() }
        find<View>(R.id.function_key).apply {
            setOnClickListener { runKey() }
            setOnLongClickListener {
                chooseKey()
                true
            }
            accessibilityDelegate = longPress(R.string.key_choose)
        }
        find<View>(R.id.close).setOnClickListener { settings(false) }
        for (id in listOf(R.id.above, R.id.mark)) find<View>(id).setOnClickListener { settings(false) }
        find<View>(R.id.mark).contentDescription = getString(R.string.back_to, getString(R.string.app_name))
        trail()
        commands()
        settingsCards()
        if (savedInstanceState?.getBoolean(KEY_SETTINGS) == true) settings(true)
        thread {
            try {
                Wireless.recover(applicationContext)
            } catch (_: IOException) {
                // Its mark stays: the next action tries again first, and says why on its row when it can't.
            }
        }
        thread {
            val name = codename(getprop("ro.build.version.known_codenames"))
            val total = try {
                getSystemService(StorageStatsManager::class.java).getTotalBytes(StorageManager.UUID_DEFAULT)
            } catch (e: IOException) {
                0L
            }
            runOnUiThread {
                codename = name
                storageTotal = total
                device()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        device() // Renamed, or on another Wi-Fi, meanwhile maybe
        handler.post(tick)
        load() // Edited elsewhere meanwhile, maybe
        if (settingsOpen) shellState()
        resumed = true
        monitor.inSight(!settingsOpen && tabs.chosen == MONITOR)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tick)
        resumed = false
        monitor.inSight(false)
    }

    override fun onDestroy() {
        super.onDestroy()
        monitor.stop()
        reader.shutdown()
        job?.let { if (it.screen === this) it.screen = null }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_TAB, tabs.chosen)
        outState.putBoolean(KEY_SETTINGS, settingsOpen)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, results: IntArray) {
        if (results.isEmpty()) return // Cut short, not answered
        networkDenied = results.any { it != PackageManager.PERMISSION_GRANTED }
        if (networkDenied || AdbKey.paired(this) != null && Wireless.canSwitch(this)) shellState() else pair()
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
        val scrolling = listOf(pages[0], pages[1], find(R.id.system_list), find(R.id.properties_list), pages[MONITOR],
            settingsPage)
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
        monitor.inSight(tab == MONITOR && resumed)
        trail()
        icons()
        listing(tab)?.let { if (it.all == null) it.read() }
    }

    /**
     * The head's buttons: the function key and pick, on Actions, or Undo, on System and Properties while there's
     * something to undo there, off and dimmed while its list is read or written; and the gear, 8dp apart, the first
     * 16dp from the name; ✕ on Settings in their place.
     */
    private fun icons() {
        val pick = find<View>(R.id.pick)
        val undo = find<View>(R.id.undo)
        val gear = find<View>(R.id.gear)
        val listing = listing(tabs.chosen)
        pick.shown = !settingsOpen && tabs.chosen == 0
        find<View>(R.id.function_key).shown = pick.shown
        keyState()
        undo.shown = !settingsOpen && listing != null && listing.undos.isNotEmpty()
        undo.isEnabled = listing?.busy != true
        undo.alpha = if (undo.isEnabled) 1f else 0.5f
        gear.shown = !settingsOpen
        find<View>(R.id.close).shown = settingsOpen
        val margin = ((if (pick.shown || undo.shown) 8 else 16) * resources.displayMetrics.density).toInt()
        val params = gear.layoutParams as MarginLayoutParams
        if (params.marginStart != margin) {
            params.marginStart = margin
            gear.layoutParams = params
        }
    }

    /** Settings in the tabs' and pages' place, or back; the head says which ([trail]). Back closes it. */
    private fun settings(open: Boolean) {
        if (open == settingsOpen) return
        settingsOpen = open
        letGo()
        settingsPage.shown = open
        find<View>(R.id.tabs_row).shown = !open
        for ((i, page) in pages.withIndex()) page.shown = !open && i == tabs.chosen
        trail()
        icons()
        if (open) pick(false)
        monitor.inSight(!open && tabs.chosen == MONITOR && resumed)
        if (open) {
            shellState()
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, back)
        } else {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(back)
            gauges() // Not read while out of sight: maybe in sight again
        }
    }

    /**
     * The head's trail: on a tab's page from [BRAND_DP] on, the tab's name after the app's name in green and its ›;
     * narrower, the app's name alone, in green, as the tabs name the page. On Settings its name, after the app's name
     * and its › where they fit whole (Trail), and a tap on the app's name or its icon goes back.
     */
    private fun trail() {
        val alone = !settingsOpen && resources.configuration.screenWidthDp < BRAND_DP
        find<TextView>(R.id.heading).apply {
            text = when {
                settingsOpen -> getString(R.string.settings)
                alone -> getString(R.string.app_name)
                else -> (tabs.getChildAt(tabs.chosen) as TextView).text
            }
            setTextColor(getColor(if (alone) R.color.success else R.color.text))
        }
        find<View>(R.id.sep).shown = !alone
        find<View>(R.id.above).apply {
            shown = !alone
            isClickable = settingsOpen
            contentDescription = if (settingsOpen) getString(R.string.back_to, getString(R.string.app_name)) else null
        }
        find<View>(R.id.mark).apply {
            if (settingsOpen) setBackgroundResource(R.drawable.flat) else background = null
            isClickable = settingsOpen
            importantForAccessibility =
                if (settingsOpen) View.IMPORTANT_FOR_ACCESSIBILITY_YES else View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }

    /**
     * Turned, or resized beside another app: the screen stays as it is, a run, an open card and the settings read
     * kept, rather than made anew. Only the head changes with the width.
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        trail()
    }

    /**
     * This device on Actions' first card: its name, its model where the name isn't that, its chip and address on Wi-Fi;
     * Android's version, name and security update, its date written out. How long it has been up comes with the gauges.
     */
    private fun device() {
        val name = Settings.Global.getString(contentResolver, Settings.Global.DEVICE_NAME) ?: Build.MODEL
        find<TextView>(R.id.device_name).text = name
        find<TextView>(R.id.device_system).text =
            listOf(Build.MODEL.takeIf { it != name }, Build.SOC_MODEL.takeIf { it != Build.UNKNOWN }, wifiAddress())
                .filterNot { it.isNullOrEmpty() }.joinToString(" · ")
        find<TextView>(R.id.device_android).text = listOf(getString(R.string.android_version, Build.VERSION.RELEASE),
            codename, patchDate(Build.VERSION.SECURITY_PATCH, resources.configuration.locales[0]))
            .filter { it.isNotEmpty() }.joinToString(" · ")
        gauges()
    }

    /**
     * How long the device has been up; memory and storage: what is free of how much, and the gauges filled as far as is
     * in use. Read only while they're in sight. Storage's free space is what the data partition has left, caches not
     * counted as free: clearing them shows.
     */
    private fun gauges() {
        if (!pages[0].shown) return
        find<TextView>(R.id.device_up).text = getString(R.string.up, uptime(SystemClock.elapsedRealtime() / 1000))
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

    /**
     * An action's row, and what it says under its name: one row says something at a time, the latest. [key] finds it
     * again once the cards are made anew.
     */
    private inner class Row(val view: View, val key: RowKey) {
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

        /** While picking: a ring, or its [place] in the macro from 1; null when not picking. TalkBack says which. */
        fun mark(place: Int?) {
            order.shown = place != null
            view.stateDescription = when {
                place == null -> null
                place > 0 -> getString(R.string.picked_as, place)
                else -> getString(R.string.not_picked)
            }
            if (place == null) return
            order.text = if (place > 0) "$place" else ""
            order.setBackgroundResource(if (place > 0) R.drawable.pick_on else R.drawable.pick_off)
        }
    }

    /**
     * Rows in [list] for [fragment], name and what it does, under a card's head: the last with the card's bottom corners,
     * a line of the page's ground above each.
     */
    private fun rows(list: LinearLayout, fragment: Fragment): List<Row> {
        val gap = (resources.displayMetrics.density + 0.5f).toInt() // 1dp, as the lists' lines round it
        val keys = rowKeys(fragment)
        return fragment.actions.mapIndexed { i, action ->
            val view = layoutInflater.inflate(R.layout.row, list, false)
            view.setBackgroundResource(if (i == fragment.actions.lastIndex) R.drawable.list_last else R.drawable.list_mid)
            (view.layoutParams as MarginLayoutParams).topMargin = gap
            view.findViewById<TextView>(R.id.title).text = action.name
            view.findViewById<TextView>(R.id.meta).apply {
                text = action.about
                shown = action.about.isNotEmpty()
            }
            list.addView(view)
            Row(view, keys[i]).also { keyed[it.key] = it }
        }
    }

    /** What a long press does, for TalkBack: [label], as "Edit", not just "long press". */
    private fun longPress(label: Int) = object : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.addAction(AccessibilityAction(AccessibilityNodeInfo.ACTION_LONG_CLICK, getString(label)))
        }
    }

    /**
     * A row's labels at one size: the largest, from 14 sp down to 11, at which the longest fits its share of the row,
     * as a large font size would cut them short (past 11 sp, an ellipsis does).
     */
    private fun fit(row: Choices) {
        val choices = Array(row.childCount) { row.getChildAt(it) as TextView }
        choices[0].addOnLayoutChangeListener { v, l, _, r, _, ol, _, or, _ ->
            if (r - l == or - ol) return@addOnLayoutChangeListener // Only on a new width.
            val t = v as TextView
            val room = t.width - t.paddingLeft - t.paddingRight
            val paint = Paint(t.paint)
            var sp = 14f
            while (sp > 11f) {
                paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics)
                if (choices.all { paint.measureText(it.text.toString()) <= room }) break
                sp -= 0.5f
            }
            t.post { for (c in choices) c.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp) } // Not inside the layout pass.
        }
    }

    /** Reads the fragments' folder, or takes Tweakerz's own files without one, and shows them if they changed. */
    private fun load() = reader.execute {
        val tree = Folder.get(this)
        val read = try {
            if (tree == null) Folder.starters(this) to null
            else Folder.read(this, tree).let { (files, big) ->
                files to big.takeIf { it.isNotEmpty() }?.let { getString(R.string.too_big, it.joinToString(", ")) }
            }
        } catch (e: Exception) { // The provider's: access gone, folder gone, and more
            emptyList<Pair<String, String>>() to getString(R.string.folder_error, e.message ?: e.toString())
        }
        if (read == loaded) return@execute
        val (files, error) = read
        val applicable = files.map { (name, text) -> fragment(name, text) }
            .filter { it.isFor(Build.MODEL) && it.actions.isNotEmpty() }
        loaded = read
        runOnUiThread {
            if (isDestroyed) return@runOnUiThread
            fragments(applicable, error)
        }
    }

    /** The fragments' cards: one open at a time, as last opened; the first before any was. */
    private val sections get() = getSharedPreferences("sections", MODE_PRIVATE)

    /**
     * Each fragment for this device: a card with its title, which opens to its actions as rows and closes again; or
     * why there are none.
     */
    private fun fragments(fragments: List<Fragment>, error: String?) {
        val list = find<LinearLayout>(R.id.fragments)
        list.removeAllViews()
        pickable.clear()
        unpickable.clear()
        keyed.clear()
        places.clear()
        this.fragments = fragments
        functionKey?.let { key -> key.now(fragments).let { if (it != key) functionKey = it } }
        val editLabel = longPress(R.string.edit)
        val actions = fragments.filter { !it.macros }.flatMap { it.actions }
        byName = actions.associateBy { it.name }
        twice = actions.groupingBy { it.name }.eachCount().filterValues { it > 1 }.keys
        val chosen = sections.getString(KEY_OPEN, null)
        val open = if (chosen == "" || fragments.any { it.title == chosen }) chosen else fragments.firstOrNull()?.title
        val folds = ArrayList<(Boolean, Boolean) -> Unit>()
        for ((index, fragment) in fragments.withIndex()) {
            val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            list.addView(card, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                // 8dp between the fragments' cards, one block, as Courant's folders on its Feeds page; the block
                // stands the cards' 16dp from the device card (page_actions.xml)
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
            val turn = { on: Boolean, to: Row? ->
                for (f in folds) if (f !== fold) f(false, true)
                fold(on, true)
                if (on) {
                    scroll = into(card, to) { scroll === it }.also { card.layoutTransition.addTransitionListener(it) }
                }
                sections.edit().putString(KEY_OPEN, if (on) fragment.title else "").apply()
            }
            head.setOnClickListener { turn(!body.shown, null) }
            val rows = rows(body, fragment)
            for ((row, action) in rows.zip(fragment.actions)) {
                row.view.setOnClickListener { if (fragment.macros) tapMacro(row, action) else tap(row, action) }
                row.view.setOnLongClickListener {
                    edit(row, fragment, action)
                    true
                }
                row.view.accessibilityDelegate = editLabel
                if (fragment.macros) unpickable += row else pickable += row to action.name
                places[action] = Place(row) { if (body.shown) reveal(row) else turn(true, row) }
            }
            card.layoutTransition = LayoutTransition().apply {
                setDuration(MOVE_MS)
                // The card grows while its rows fade in, and shrinks while they fade out: not one after the other.
                setStartDelay(LayoutTransition.APPEARING, 0)
                setStartDelay(LayoutTransition.CHANGE_DISAPPEARING, 0)
            }
        }
        picked.retainAll(byName.keys - twice) // Gone from the files meanwhile, or there twice now
        marks()
        job?.let { keyed[it.key]?.busy() } // Its row made anew
        unsaid?.let { (key, text, kind) -> // What an action said as the screen was made anew, on its row now
            unsaid = null
            keyed[key]?.let { row ->
                row.say(text, kind)
                reveal(row)
            }
        }
        val note = find<TextView>(R.id.fragments_note)
        find<View>(R.id.fragments_empty).shown = error != null || fragments.isEmpty()
        find<View>(R.id.fragments_choose).shown = fragments.isEmpty() // Under the cards: a file left out, said only
        if (error != null) note(note, error, R.color.warning)
        else if (fragments.isEmpty()) note(note, getString(R.string.no_actions), R.color.text2)
    }

    /**
     * Scrolls all of [card], or [row] in it when given, into view, with the margin below it and clear of the head, once
     * the card has grown. Not before: while the card and the page grow, animated, a scroll stops at their height so
     * far. [current]: the open is still the latest.
     */
    private fun into(card: ViewGroup, row: Row?, current: (LayoutTransition.TransitionListener) -> Boolean) =
        object : LayoutTransition.TransitionListener {
            private var done = false

            override fun startTransition(t: LayoutTransition, c: ViewGroup?, v: View?, type: Int) = Unit

            override fun endTransition(t: LayoutTransition, c: ViewGroup?, v: View?, type: Int) {
                if (done || type != LayoutTransition.CHANGE_APPEARING || t.isChangingLayout) return
                done = true
                card.post { t.removeTransitionListener(this) } // Not while it calls its listeners
                if (!current(this)) return
                if (row != null) {
                    reveal(row)
                    return
                }
                val gap = (16 * resources.displayMetrics.density).toInt()
                card.requestRectangleOnScreen(Rect(0, -pages[0].paddingTop, card.width, card.height + gap), false)
            }
        }

    /**
     * Scrolls [row] into view once it says what came of its action, laid out: all of it, clear of the head, with the
     * margin below it; one taller than the screen from its top, its name under the head, as a long check's. None when
     * it's in view already, or its card closed meanwhile.
     */
    private fun reveal(row: Row) = row.view.post { // After the layout its new text asked for
        if (!row.view.isShown) return@post
        val gap = (16 * resources.displayMetrics.density).toInt()
        row.view.requestRectangleOnScreen(Rect(0, -pages[0].paddingTop, row.view.width, row.view.height + gap), false)
    }

    /**
     * A tap on [row], [action]'s: [go] when nothing else runs and Tweakerz is paired; for one that asks for an [app],
     * with the one chosen in the popup for it; for a [confirm] one, once Run in the popup that asks first is tapped.
     * Of what it runs, the [unseen] actions, new or changed outside Tweakerz, show themselves in that popup first.
     */
    private fun tapped(row: Row, action: Action, confirm: Boolean, app: Boolean, unseen: List<Action>,
        go: (App?) -> Unit) {
        if (job != null) return
        if (AdbKey.paired(this) == null) return row.say(getString(R.string.pair_first), Kind.BAD)
        fun then(chosen: App?) {
            if (!confirm && unseen.isEmpty()) {
                if (job == null) go(chosen)
                return
            }
            val name = if (chosen == null) action.name else "${action.name}: ${chosen.label}"
            if (unseen.isEmpty()) return ask(name, action.about, getString(R.string.run)) {
                if (job == null) go(chosen)
            }
            val lines = unseen.joinToString("\n\n") { // As in their files, tags and all
                block(it.name, it.about, it.commands, it.measure, it.confirm, it.app)
            }
            ask(name, getString(R.string.unseen), getString(R.string.run), commands = visible(lines)) {
                Seen.add(this, unseen)
                if (job == null) go(chosen)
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
            if (action.name in twice) return row.say(getString(R.string.twice_step, action.name), Kind.BAD)
            if (!picked.remove(action.name)) picked += action.name
            return marks()
        }
        tapped(row, action, action.confirm, action.app, unseen(listOf(action))) { app ->
            start(row, action.name, app?.label) { Actions.run(this, action, app?.pkg) }
        }
    }

    /**
     * A macro: its actions found by name, then run as one; it confirms first, or asks for an app, when one of them
     * does, or itself. Not when a name is in more than one file: which one runs mustn't depend on the files' order.
     */
    private fun tapMacro(row: Row, macro: Action) {
        if (picking || job != null) return
        val names = steps(macro)
        names.firstOrNull { it !in byName }?.let { return row.say(getString(R.string.missing_step, it), Kind.BAD) }
        names.firstOrNull { it in twice }?.let { return row.say(getString(R.string.twice_step, it), Kind.BAD) }
        val steps = names.map { byName.getValue(it) }
        tapped(row, macro, macro.confirm || steps.any { it.confirm }, macro.app || steps.any { it.app },
            unseen(listOf(macro) + steps)) { app ->
            start(row, macro.name, app?.label) { Actions.macro(this, macro, steps, app?.pkg) }
        }
    }

    /** The function key's action, kept on this device; null before one was chosen. */
    private var functionKey: FunctionKey?
        get() {
            val kept = getSharedPreferences(KEY, MODE_PRIVATE)
            val file = kept.getString(KEY_FILE, null) ?: return null
            val name = kept.getString(KEY_NAME, null) ?: return null
            return FunctionKey(file, name, kept.getString(KEY_HASH, null).orEmpty())
        }
        set(key) = getSharedPreferences(KEY, MODE_PRIVATE).edit().run {
            clear()
            if (key != null) putString(KEY_FILE, key.file).putString(KEY_NAME, key.name).putString(KEY_HASH, key.hash)
            apply()
        }

    /** The function key, its name for TalkBack; off and dimmed while an action runs, while picking and with none. */
    private fun keyState() = find<View>(R.id.function_key).run {
        isEnabled = job == null && !picking && fragments.isNotEmpty()
        alpha = if (isEnabled) 1f else 0.5f
        val action = functionKey?.find(fragments)?.second
        contentDescription = if (action == null) getString(R.string.key) else getString(R.string.key_runs, action.name)
    }

    /**
     * A tap on the function key: as one on its action's row, in its card, opened to it, where it says what came of it.
     * With none chosen yet, or one no longer there, it asks which.
     */
    private fun runKey() {
        val (fragment, action) = functionKey?.find(fragments) ?: return chooseKey()
        val place = places[action] ?: return
        if (fragment.macros) tapMacro(place.row, action) else tap(place.row, action)
        place.open()
    }

    /** The popup to choose what the function key runs: every action and macro, to search; None once it has one. */
    private fun chooseKey() {
        val view = layoutInflater.inflate(R.layout.apps, FrameLayout(this), false)
        val search = view.findViewById<EditText>(R.id.apps_search)
        val note = view.findViewById<TextView>(R.id.apps_note)
        view.findViewById<TextView>(R.id.popup_name).setText(R.string.key_title)
        view.findViewById<View>(R.id.apps_which).shown = false
        search.setHint(R.string.search_actions)
        val all = fragments.flatMap { fragment -> fragment.actions.map { fragment to it } }
        val now = functionKey?.name
        var listed = emptyList<Pair<Fragment, Action>?>() // null: None
        val list = view.findViewById<ListView>(R.id.apps_list)
        val rows = popupRows(list, { listed.size }) { at ->
            listed[at]?.let { (fragment, action) ->
                action.name to listOf(fragment.title, action.about).filter { it.isNotEmpty() }.joinToString(" · ")
            } ?: (getString(R.string.none) to getString(R.string.key_none, now))
        }
        fun filter() {
            val query = search.text.toString().trim()
            listed = listOfNotNull(now).filter { query.isEmpty() }.map { null } +
                all.filter { (_, action) -> action.name.contains(query, ignoreCase = true) }
            rows.notifyDataSetChanged()
            note(note, getString(R.string.no_action_matches), R.color.text2)
            note.shown = listed.isEmpty()
        }
        search.changed { filter() }
        search.setOnEditorActionListener { v, id, _ -> searched(v, id) }
        search.clearedBy(view.findViewById(R.id.apps_search_clear))
        filter()
        val dialog = popup(view)
        list.setOnItemClickListener { _, _, position, _ ->
            dialog.dismiss()
            functionKey = listed[position]?.let { (fragment, action) -> FunctionKey.of(fragment, action) }
            keyState()
        }
        view.findViewById<View>(R.id.apps_cancel).setOnClickListener { dialog.dismiss() }
        open(dialog, typing = false)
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
        for (row in unpickable) {
            row.view.alpha = if (picking) 0.5f else 1f
            row.view.isEnabled = !picking // A macro isn't one to pick: TalkBack says it's dimmed
        }
        find<ImageView>(R.id.pick).apply {
            backgroundTintList = if (picking) ColorStateList.valueOf(getColor(R.color.chosen)) else null
            imageTintList = if (picking) ColorStateList.valueOf(getColor(R.color.accent_text)) else null
            isSelected = picking // TalkBack says so
        }
        keyState()
        find<View>(R.id.pick_bar).shown = picking
        foot()
        find<View>(R.id.save_macro).apply {
            isEnabled = picked.isNotEmpty()
            alpha = if (isEnabled) 1f else 0.5f
        }
    }

    /** Room at the foot of Actions for the bar while picking, which it scrolls on under; none without it. */
    private fun foot() {
        val bar = find<View>(R.id.pick_bar)
        val page = pages[0]
        val height = if (bar.shown) bar.height else 0
        if (page.paddingBottom != height) page.setPadding(page.paddingLeft, page.paddingTop, page.paddingRight, height)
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
     * [work], action [name]'s, off the main thread, its row busy meanwhile; then what it said, or its error, after the
     * name of the app it ran on, [label], if any, on its row as the screen now has it; the gauges anew, and what waited.
     */
    private fun start(row: Row, name: String, label: String?, work: () -> Said) {
        val job = Job(row.key, name)
        job.screen = this
        Companion.job = job
        unsaid = null
        row.busy()
        keyState()
        thread {
            val said = try {
                work()
            } catch (e: Exception) {
                Said(e.message ?: e.toString(), Kind.BAD)
            }
            main.post {
                Companion.job = null
                val text = if (label == null) said.text else "$label: ${said.text}"
                val screen = job.screen
                val row = screen?.keyed?.get(job.key)
                if (row != null) {
                    row.say(text, said.kind)
                    screen.reveal(row)
                } else { // A screen made anew that hasn't its rows yet, or none in between: said once they come
                    unsaid = Unsaid(job.key, text, said.kind)
                }
                screen?.keyState()
                screen?.gauges()
                for (go in job.then) go()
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
            show(waits(getString(R.string.running)) { if (!run.isEnabled) show(getString(R.string.running), ok = true) },
                ok = true)
            thread {
                val (text, ok) = try {
                    val result = Wireless.run(this, line, showTail = true)
                    // Each on a line of its own: output without a newline at its end would run into the next.
                    tail(listOf(printed(result.out), printed(result.err), getString(R.string.exit_code, result.exit))
                        .filter { it.isNotEmpty() }.joinToString("\n")) to (result.exit == 0)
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

    /** Long-pressed: [action] of [fragment], in the popup, to edit or delete; the function key follows. */
    private fun edit(row: Row, fragment: Fragment, action: Action) {
        if (picking || job?.key == row.key) return
        val tree = Folder.get(this) ?: return row.say(getString(R.string.needs_folder), Kind.BAD)
        val file = fragment.file
        val all = fragments
        editor(if (fragment.macros) Popup.EDIT_MACRO else Popup.EDIT, action, action.commands, file) { block ->
            if (!Folder.edit(this, tree, file, action, block)) return@editor getString(R.string.changed_meanwhile)
            if (block != null) Seen.wrote(this, file, block) // In sight while edited
            functionKey = functionKey?.after(all, fragment, action, block)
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
        for (row in listOf(measure, confirm, app)) fit(row)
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
            // Saved, it no longer shows itself before it runs: a tap still does, with what doesn't show here.
            if (!Seen.has(this, action)) note(note, getString(R.string.unseen_edit), R.color.warning)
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
            if (!save.isEnabled) return // Done on the keyboard, while it writes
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
            val block = block(title, about.text.toString(), lines.text.toString(), tag, confirm.chosen == 1,
                app.chosen == 1)
            if (fragment(file, block).actions.isEmpty()) { // It would be left out of its card
                return note(note, getString(R.string.nothing_to_run), R.color.warning)
            }
            go(block)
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
        val which = view.findViewById<Choices>(R.id.apps_which).also(::fit)
        val list = view.findViewById<ListView>(R.id.apps_list)
        val note = view.findViewById<TextView>(R.id.apps_note)
        view.findViewById<TextView>(R.id.popup_name).setText(R.string.choose_app)
        var all: List<App>? = null // Till read
        var listed = emptyList<App>()
        val adapter = popupRows(list, { listed.size }) { at ->
            val app = listed[at]
            app.label to if (app.on) app.pkg else getString(R.string.app_disabled, app.pkg)
        }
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

    /**
     * The rows of [list] in a popup (apps.xml), [size] of them, each a name and the line under it, its [texts]; as tall
     * at most as the screen has room for, the same while a search narrows it.
     */
    private fun popupRows(list: ListView, size: () -> Int, texts: (Int) -> Pair<String, String>): BaseAdapter {
        list.layoutParams.height = minOf((APPS_DP * resources.displayMetrics.density).toInt(),
            resources.displayMetrics.heightPixels * 45 / 100)
        return object : BaseAdapter() {
            override fun getCount() = size()
            override fun getItem(position: Int) = position
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = convertView ?: layoutInflater.inflate(R.layout.setting_row, parent, false).apply {
                    val sides = (16 * resources.displayMetrics.density).toInt() // The popup's column, not a card's
                    setPadding(sides, paddingTop, sides, paddingBottom)
                }
                val (name, line) = texts(position)
                row.findViewById<TextView>(R.id.key).text = name
                row.findViewById<TextView>(R.id.value).text = line
                return row
            }
        }.also { list.adapter = it }
    }

    /** Search on the keyboard, in a search box: done typing, the keyboard goes, out of the list's way. */
    private fun searched(box: View, id: Int) = (id == EditorInfo.IME_ACTION_SEARCH).also {
        if (it) getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(box.windowToken, 0)
    }

    /** A popup holding [view], a card with a head (popup_head.xml), whose ✕ closes it; shown by [open]. */
    private fun popup(view: View) = Dialog(this, R.style.Ask).apply {
        view.filterTouchesWhenObscured = true // Not a tap through another app's window over it: Run as the shell
        setContentView(view)
        view.findViewById<View>(R.id.popup_close).setOnClickListener { dismiss() }
    }

    /**
     * Shows [dialog], 482dp wide at most, or the screen's width less 64dp, in the middle of the screen, or of what the
     * keyboard leaves of it, on every device: One UI would put it at the foot. The keyboard up when [typing].
     */
    private fun open(dialog: Dialog, typing: Boolean) {
        dialog.show()
        dialog.window?.apply {
            val density = resources.displayMetrics.density
            val wide = minOf((POPUP_DP * density).toInt(), resources.displayMetrics.widthPixels -
                (POPUP_SIDES_DP * density).toInt())
            setLayout(wide, WindowManager.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.CENTER)
            if (typing) setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }
    }

    /** System's list or Properties', on those tabs. */
    private fun listing(tab: Int) = when (tab) {
        SYSTEM -> system
        PROPERTIES -> properties
        else -> null
    }

    /**
     * A list tab: System, every setting, global, secure and system, or Properties, every system property. Read by the
     * shell the first time the tab shows, and anew on a tap on it there. Over it (list_head.xml) the search, on System
     * the namespaces, how many show, and what Undo did; a tap on a row, or on Add for a new name, opens its popup. The
     * head's Undo puts back the latest change made in it, a step a tap: [undos], the latest last.
     */
    private inner class Listing(listId: Int, private val properties: Boolean, val undos: ArrayList<Change>) {
        val list = find<ListView>(listId)
        private val head = layoutInflater.inflate(R.layout.list_head, list, false)
        private val search = head.findViewById<EditText>(R.id.search)
        private val namespace = head.findViewById<Choices>(R.id.namespace)
        private val countNote = head.findViewById<TextView>(R.id.count_note)
        private val resultNote = head.findViewById<TextView>(R.id.result_note)
        private val rows = Rows()

        /** Every setting or property, as last read; null before the first read. */
        var all: List<Setting>? = null
            private set

        /** Whether the shell reads or writes for it: one at a time. */
        var busy = false
            private set

        init {
            list.addHeaderView(head, null, false)
            list.itemsCanFocus = true // The search keeps the keyboard as the list changes under it
            list.adapter = rows
            list.setOnItemClickListener { _, _, position, _ -> rows.tapped(position - list.headerViewsCount) }
            namespace.shown = !properties
            fit(namespace)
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

        /** The namespace looked in, null for all; [PROPERTY] on Properties. */
        private val ns get() = if (properties) PROPERTY else NAMESPACES.getOrNull(namespace.chosen - 1)

        private fun busy(on: Boolean) {
            busy = on
            icons() // Undo waits meanwhile
        }

        /** [undos] kept beyond the app: Android may end it while you're elsewhere, trying a change out. */
        private fun keep() = getSharedPreferences(UNDO, MODE_PRIVATE).edit()
            .putString(if (properties) UNDO_PROPERTIES else UNDO_SETTINGS, kept(undos)).apply()

        /** Every setting or property, by the shell, off the main thread; then those the search and namespace pick. */
        fun read() {
            if (busy) return
            val context = this@MainActivity
            if (AdbKey.paired(context) == null) return note(countNote, getString(R.string.pair_first), R.color.warning)
            busy(true)
            val reading = getString(if (properties) R.string.reading_properties else R.string.reading)
            note(countNote, waits(reading) { if (busy) note(countNote, reading, R.color.text2) }, R.color.text2)
            thread {
                val (read, error) = try {
                    (if (properties) SystemSettings.properties(context) else SystemSettings.read(context)) to null
                } catch (e: Exception) {
                    null to (e.message ?: e.toString())
                }
                runOnUiThread {
                    busy(false)
                    if (isDestroyed) return@runOnUiThread
                    if (read == null) return@runOnUiThread note(countNote, error.orEmpty(), R.color.warning)
                    all = read
                    filter()
                }
            }
        }

        /** Those the search and namespace pick, Add for a name none there has, and how many show. */
        private fun filter() {
            val all = all ?: return
            val query = search.text.toString()
            rows.show(matching(all, query, ns), newKey(all, query, ns))
            val n = rows.items.size
            val (count, countOf) = if (properties) R.plurals.properties_count to R.plurals.properties_count_of
            else R.plurals.count to R.plurals.count_of
            note(countNote, if (n == all.size) resources.getQuantityString(count, n, n)
            else resources.getQuantityString(countOf, all.size, n, all.size), R.color.text2)
        }

        /** [value] for [key] in [ns] as it now is, or none for null: in the list without a read. */
        private fun applied(ns: String, key: String, value: String?) {
            all = all?.let { all ->
                val rest = all.filterNot { it.ns == ns && it.key == key }
                (if (value == null) rest else rest + Setting(ns, key, value)).sortedWith(BY_NAME)
            }
        }

        /** The rows shown, as one card; last, Add, for a new name. */
        private inner class Rows : BaseAdapter() {
            var items = emptyList<Setting>()
                private set
            private var add: String? = null

            fun show(items: List<Setting>, add: String?) {
                this.items = items
                this.add = add
                notifyDataSetChanged()
            }

            override fun getCount() = items.size + if (add != null) 1 else 0
            override fun getItem(position: Int): Any = items.getOrNull(position) ?: add.orEmpty()
            override fun getItemId(position: Int) = position.toLong()

            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = convertView ?: layoutInflater.inflate(R.layout.setting_row, parent, false)
                view.setBackgroundResource(when {
                    count == 1 -> R.drawable.list_one
                    position == 0 -> R.drawable.list_first
                    position == count - 1 -> R.drawable.list_last
                    else -> R.drawable.list_mid
                })
                val setting = items.getOrNull(position)
                view.findViewById<TextView>(R.id.key).text = setting?.key ?: getString(R.string.add_setting, add)
                view.findViewById<TextView>(R.id.value).text = when {
                    setting == null -> getString(if (properties) R.string.new_property else R.string.new_setting)
                    properties -> setting.value.ifEmpty { getString(R.string.nothing) }
                    else -> "${setting.ns} · ${setting.value.ifEmpty { getString(R.string.nothing) }}"
                }
                return view
            }

            fun tapped(position: Int) {
                val setting = items.getOrNull(position)
                if (setting != null) change(setting, setting.key) else add?.let { change(null, it) }
            }
        }

        /**
         * The popup for setting [key]: [old] as it stands, its namespace and value, or, for a new setting, the
         * namespace to put it in; its value to change. Saved, the list shows it at once, without a read.
         */
        private fun change(old: Setting?, key: String) {
            if (busy) return // [old] may be about to change, and Save would keep the wrong one for Undo
            val view = layoutInflater.inflate(R.layout.setting, FrameLayout(this@MainActivity), false)
            val was = view.findViewById<TextView>(R.id.set_was)
            val where = view.findViewById<Choices>(R.id.set_ns).also(::fit)
            val value = view.findViewById<EditText>(R.id.set_value)
            val note = view.findViewById<TextView>(R.id.set_note)
            val save = view.findViewById<TextView>(R.id.set_save)
            view.findViewById<TextView>(R.id.popup_name).apply {
                text = key
                setTextIsSelectable(true)
            }
            if (old != null) {
                val shown = old.value.ifEmpty { getString(R.string.nothing) }
                was.text = if (properties) getString(R.string.was, shown) else getString(R.string.ns_was, old.ns, shown)
                value.setText(old.value)
                value.setSelection(value.text.length)
            } else {
                was.setText(if (properties) R.string.new_property else R.string.new_setting)
                where.shown = !properties
                where.choose(maxOf(0, namespace.chosen - 1)) // The namespace looked in, or Global
                for (i in 0 until where.childCount) where.getChildAt(i).setOnClickListener {
                    if (i != where.chosen) where.choose(i, slide = true)
                }
            }
            val dialog = popup(view)
            fun save() {
                if (busy) return note(note, getString(R.string.working), R.color.text2) // One write at a time
                val ns = old?.ns ?: if (properties) PROPERTY else NAMESPACES[where.chosen]
                val text = value.text.toString()
                busy(true)
                save.isEnabled = false
                save.alpha = 0.5f
                thread {
                    val (change, error) = try {
                        SystemSettings.put(this@MainActivity, ns, key, text) to null
                    } catch (e: Exception) {
                        null to (e.message ?: e.toString())
                    }
                    runOnUiThread {
                        if (change != null && change.then != text) { // What Undo puts back
                            undos += change
                            keep()
                        }
                        busy(false)
                        if (isDestroyed) return@runOnUiThread
                        save.isEnabled = true
                        save.alpha = 1f
                        if (error != null) { // Under the count when the popup was closed meanwhile
                            return@runOnUiThread note(if (dialog.isShowing) note else resultNote, error,
                                R.color.warning)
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
         * Undo: the latest change still to undo, put back as it was, off the main thread; what it did shows under the
         * count, the list back at its top to show it. One the shell refuses goes: a second try would fail alike.
         */
        fun undo() {
            val step = undos.lastOrNull() ?: return
            if (busy) return
            busy(true)
            list.smoothScrollToPositionFromTop(0, 0) // Not setSelection: no header by keys
            note(resultNote, getString(R.string.undoing), R.color.text2)
            thread {
                val error = try {
                    SystemSettings.put(this@MainActivity, step.ns, step.key, step.then)
                    null
                } catch (e: Exception) { // As without Wi-Fi: it stays, to try again
                    e
                }
                runOnUiThread {
                    if (error == null || error is Refused) {
                        undos.removeIf { it === step }
                        keep()
                    }
                    busy(false)
                    if (isDestroyed) return@runOnUiThread
                    when (error) {
                        null -> {
                            note(resultNote, getString(R.string.undone, step.key), R.color.success)
                            applied(step.ns, step.key, step.then)
                            filter()
                        }
                        is Refused -> note(resultNote, getString(R.string.undo_failed, step.key, error.message),
                            R.color.warning)
                        else -> note(resultNote, error.message ?: error.toString(), R.color.warning)
                    }
                }
            }
        }
    }

    /** Settings: Wireless debugging Off and On, Pair; the fragments' folder; Appearance and the version. */
    private fun settingsCards() {
        val wireless = find<Choices>(R.id.wireless).also(::fit)
        for (i in 0 until wireless.childCount) wireless.getChildAt(i).setOnClickListener {
            if (!Wireless.canSwitch(this) || i == wireless.chosen) return@setOnClickListener
            wireless.choose(i, slide = true) {
                val failed = try {
                    Wireless.set(this, i == 1)
                    null
                } catch (e: IOException) {
                    e.message
                }
                shellState(failed)
            }
        }
        find<View>(R.id.pair).setOnClickListener { pair() }
        folderState()
        for (id in listOf(R.id.choose_folder, R.id.fragments_choose)) {
            find<View>(id).setOnClickListener { chooseFolder() }
        }
        val appearance = find<Choices>(R.id.appearance).also(::fit)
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

    /**
     * Wireless debugging as it stands, which Tweakerz may switch once paired; and how pairing stands, or why switching
     * it just [failed].
     */
    private fun shellState(failed: String? = null) {
        val wireless = find<Choices>(R.id.wireless)
        val on = if (Wireless.isOn(this)) 1 else 0
        if (wireless.chosen != on) wireless.choose(on)
        val can = Wireless.canSwitch(this)
        val network = Discovery.allowed(this)
        wireless.alpha = if (can) 1f else 0.5f
        for (i in 0 until wireless.childCount) wireless.getChildAt(i).isEnabled = can // TalkBack: disabled
        val (text, color) = when {
            !Wireless.developerOptions(this) -> R.string.developer_off to R.color.warning
            !network && networkDenied -> R.string.local_network_denied to R.color.warning
            AdbKey.paired(this) == null -> R.string.not_paired to R.color.text2
            !network -> R.string.local_network_needed to R.color.warning
            !can -> R.string.paired_no_switch to R.color.warning
            else -> R.string.paired_ok to R.color.text2 // As it should be: no news
        }
        find<TextView>(R.id.shell_state).apply {
            if (failed != null) this.text = failed else setText(text)
            setTextColor(getColor(if (failed != null) R.color.warning else color))
        }
        // Not while paired: back once adbd refuses the key, or the grant or local network access is gone
        val pair = find<View>(R.id.pair)
        pair.isEnabled = AdbKey.paired(this) == null || !can || !network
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

    /**
     * An action that runs: its row's [key] and its [name]; [screen], the one to show its end on, while there is one;
     * [then], what waits for it there.
     */
    private class Job(val key: RowKey, val name: String) {
        var screen: MainActivity? = null
        val then = ArrayList<() -> Unit>()
    }

    /** What the action with row [key] said, [text] in [kind], when no screen had that row yet. */
    private data class Unsaid(val key: RowKey, val text: String, val kind: Kind)

    /**
     * [text], what a task says it does; or, while an action runs, that it waits for it, and [then] [text] once the
     * action is done: the shell does one thing at a time.
     */
    private fun waits(text: String, then: () -> Unit): String {
        val job = job ?: return text
        job.then += then
        return getString(R.string.waiting_for, job.name)
    }

    private companion object {
        /**
         * What Undo puts back on System and on Properties, the latest last: each a change made in the list; main thread
         * only. Kept beyond the screen, as a change of dark theme, font size or display size makes it anew; and in
         * [UNDO], read once, beyond the app.
         */
        val settingUndos = ArrayList<Change>()
        val propertyUndos = ArrayList<Change>()
        var undosRead = false
        const val UNDO = "undo"
        const val UNDO_SETTINGS = "settings"
        const val UNDO_PROPERTIES = "properties"

        /** The action that runs, if one does, one at a time: main thread only, and beyond the screen, as the undos. */
        var job: Job? = null

        /** What the last action said while the screen was made anew, until its rows come: main thread only. */
        var unsaid: Unsaid? = null
        val main = Handler(Looper.getMainLooper())
    }
}
