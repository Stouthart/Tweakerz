package nl.stouthart.tweakerz

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FragmentsTest {
    @Test
    fun functionKeyFindsItsAction() {
        val actions = fragment("2_Actions.txt", "## A\necho 1\n## B\necho 2\n## A\necho 3\n")
        val legion = fragment("Legion.txt", "## A\necho 4\n")
        val all = listOf(actions, legion)
        for (fragment in all) for (action in fragment.actions) {
            val (own, found) = FunctionKey.of(fragment, action).find(all)!!
            assertTrue(own === fragment && found === action)
        }
        val b = FunctionKey.of(actions, actions.actions[1])
        assertEquals("echo 2", b.copy(file = "1_Actions.txt").find(all)?.second?.commands) // Numbered anew
        assertEquals("echo 2", b.copy(hash = "").find(all)?.second?.commands) // Changed, the only one of its name
        assertNull(b.copy(name = "C").find(all))
        assertNull(b.copy(file = "Legion.txt").find(all)) // Not another file's of that name
        assertNull(b.copy(file = "1_Actions.txt").find(all + fragment("3_Actions.txt", "## B\necho 5\n")))
    }

    @Test
    fun functionKeyNeverTakesAnotherOfItsName() {
        val (a, b, c) = listOf("## A\necho 1\n", "## A\necho 2\n", "## A\necho 3\n")
        val f = fragment("Actions.txt", a + b)
        val key = FunctionKey.of(f, f.actions[0])
        assertEquals("echo 1", key.find(listOf(fragment(f.file, b + a)))?.second?.commands) // In another order
        assertNull(key.find(listOf(fragment(f.file, b + c))))
    }

    @Test
    fun functionKeyTellsRowsByWhatTheySay() {
        val f = fragment("Checks.txt", "## Status: One\necho 1\n## Status: Two\necho 1\n")
        val (one, two) = f.actions
        val key = FunctionKey.of(f, two)
        assertTrue(key.find(listOf(f))?.second === two)
        assertEquals(key, key.after(listOf(f), f, one, "## Status: One\necho 9"))
    }

    @Test
    fun functionKeyStaysOffAnOldCopy() {
        val old = "## Status\necho old\n"
        val new = "## Status\necho new\n"
        val key = fragment("1_Checks.txt", old).let { FunctionKey.of(it, it.actions[0]) }
        val now = key.now(listOf(fragment("2_Checks.txt", new)))
        assertEquals("2_Checks.txt", now.file)
        assertEquals("echo new", now.find(listOf(fragment("2_Checks.txt", old + new)))?.second?.commands)
        assertEquals(now, now.now(emptyList())) // No files read: kept
    }

    @Test
    fun functionKeyStaysWithATwin() {
        val f = fragment("Checks.txt", "## Status\necho 1\n## Status\necho 1\n")
        val key = FunctionKey.of(f, f.actions[1])
        for (edited in f.actions) for (block in listOf("## Status\necho 9", null)) {
            assertEquals(key, key.after(listOf(f), f, edited, block))
        }
    }

    @Test
    fun functionKeyFollowsAnEdit() {
        val f = fragment("Actions.txt", "## A\necho 1\n## B\necho 2\n## A\necho 3\n")
        val all = listOf(f)
        val (first, b, last) = f.actions
        val key = FunctionKey.of(f, last)
        for (block in listOf("## C: Renamed\necho 3", "## B\necho 3", "## A\necho 5")) {
            val text = edited(f.file, "## A\necho 1\n## B\necho 2\n## A\necho 3\n", last, block)!!
            val next = fragment(f.file, text)
            assertTrue(key.after(all, f, last, block)?.find(listOf(next))?.second === next.actions.last())
        }
        assertEquals(key, key.after(all, f, first, null))
        assertEquals(key, key.after(all, f, b, "## D\necho 2"))
        assertNull(key.after(all, f, last, null))
        val other = fragment("Saved.txt", "## A\necho 4\n")
        assertEquals(key, key.after(listOf(f, other), other, other.actions[0], null))
    }

    @Test
    fun sameNameRowsDoNotShareResultsAfterReordering() {
        val a = "## Same\necho a\n"
        val b = "## Same\necho b\n"
        val original = rowKeys(fragment("Actions.txt", a + b + b))
        val reordered = rowKeys(fragment("Actions.txt", b + a + b))
        assertEquals(3, original.toSet().size)
        assertEquals(listOf(original[1], original[0], original[2]), reordered)
    }

    @Test
    fun saveLimitUsesTheFinalUtf8FileSize() {
        val exact = "\u00E9".repeat(512 * 1024)
        assertEquals(1024 * 1024, Folder.encoded(exact)?.size)
        assertNull(Folder.encoded("$exact\n"))
    }

    @Test
    fun actionsWithTheirTags() {
        val f = fragment("Actions", """
            # A comment, and the model line
            # Model: TB323FU, SM-S937B

            ## Compact memory: Compress the system's memory [memory]
            cmd activity compact system

            ## Clear caches: Trim caches [STORAGE] [confirm]
            cmd package trim-caches 999G
            # Its comment stays: the shell skips it

            ## Health
            echo a
            echo b
            ## Empty: no commands, left out

            ### BEGIN COPY ###
        """.trimIndent())
        assertEquals("Actions", f.title)
        assertEquals(listOf("TB323FU", "SM-S937B"), f.models)
        assertEquals(listOf("Compact memory", "Clear caches", "Health"), f.actions.map { it.name })
        val (compact, clear, health) = f.actions
        assertEquals("Compress the system's memory", compact.about)
        assertEquals(Measure.MEMORY, compact.measure)
        assertFalse(compact.confirm)
        assertEquals("cmd activity compact system", compact.commands)
        assertEquals("Trim caches", clear.about)
        assertEquals(Measure.STORAGE, clear.measure)
        assertTrue(clear.confirm)
        assertEquals("cmd package trim-caches 999G\n# Its comment stays: the shell skips it", clear.commands)
        assertEquals("", health.about)
        assertEquals(null, health.measure)
        assertEquals("echo a\necho b", health.commands)
    }

    @Test
    fun modelsKeepAFileToThem() {
        assertTrue(fragment("x", "## A\ntrue").isFor("NP05J")) // No model line: every device
        val legion = fragment("x", "# Model: TB323FU\n## A\ntrue")
        assertTrue(legion.isFor("tb323fu"))
        assertFalse(legion.isFor("NP05J"))
        assertEquals(emptyList<String>(), fragment("x", "## A\n# Model: NP05J\ntrue").models) // Not after an action
    }

    @Test
    fun titleFromTheFileName() {
        assertEquals("Actions", title("Actions.txt"))
        assertEquals("Legion", title("2_Legion.txt"))
        assertEquals("2024 notes", title("2024 notes.txt"))
    }

    @Test
    fun blockReadsBack() {
        val block = block(" Wi-Fi: off ", "Turn Wi-Fi off ", "\n svc wifi disable\n\n", Measure.MEMORY, true)
        assertEquals("## Wi-Fi  off: Turn Wi-Fi off [memory] [confirm]\n svc wifi disable", block)
        val action = fragment("Saved", block).actions.single()
        assertEquals("Wi-Fi  off", action.name)
        assertEquals("Turn Wi-Fi off", action.about)
        assertEquals(" svc wifi disable", action.commands)
        assertEquals(Measure.MEMORY, action.measure)
        assertTrue(action.confirm)
        assertEquals("## Nap\nsleep 1", block("Nap", "", "sleep 1", null, false))
    }

    @Test
    fun aLineLikeAHeadStaysInItsAction() {
        val block = block("Both", "", "echo 1\n## then\necho 2", null, false)
        val action = fragment("Saved", block).actions.single()
        assertEquals("echo 1\n ## then\necho 2", action.commands)
    }

    @Test
    fun appTagAsksForAnApp() {
        val text = "## Clear app cache: One app's [storage] [APP]\npm clear --cache-only \"\$app\"\n" +
            "## Stop app\nam stop-app \"\$app\""
        val (clear, stop) = fragment("Apps", text).actions
        assertTrue(clear.app)
        assertEquals(Measure.STORAGE, clear.measure)
        assertEquals("One app's", clear.about)
        assertFalse(stop.app)
        val block = block("Disable app", "Off", "pm disable-user \"\$app\"", null, confirm = true, app = true)
        assertEquals("## Disable app: Off [confirm] [app]\npm disable-user \"\$app\"", block)
        val action = fragment("Apps", block).actions.single()
        assertTrue(action.app)
        assertTrue(action.confirm)
    }

    @Test
    fun editReplacesOnlyItsAction() {
        val text = "# Head\n\n## A: first\necho a\n\n## B: second\necho b\n# Its comment\n\n## C\necho c\n"
        val b = fragment("x.txt", text).actions[1]
        assertEquals("## B: second\necho b\n# Its comment", b.block)
        assertEquals("# Head\n\n## A: first\necho a\n\n## B2\necho 2\n\n## C\necho c\n",
            edited("x.txt", text, b, "## B2\necho 2"))
        assertEquals("# Head\n\n## A: first\necho a\n\n## C\necho c\n", edited("x.txt", text, b, null))
        val c = fragment("x.txt", text).actions[2]
        assertEquals("# Head\n\n## A: first\necho a\n\n## B: second\necho b\n# Its comment\n",
            edited("x.txt", text, c, null))
        // Changed meanwhile: not where it was read
        assertNull(edited("x.txt", text.replace("echo b", "echo B"), b, null))
        assertNull(edited("x.txt", "## A: first\necho a\n", b, null))
    }

    @Test
    fun macrosNameTheirActions() {
        val f = fragment("2_Macros.txt", "## Boost: Stop and compact [memory]\n Stop apps \n# Then\n\nCompact memory\n")
        assertTrue(f.macros)
        assertTrue(macros("1_MACROS.TXT"))
        assertEquals("My.txt.old", title("1_My.txt.old"))
        assertFalse(fragment("Actions.txt", "## A\ntrue").macros)
        val boost = f.actions.single()
        assertEquals(Measure.MEMORY, boost.measure)
        assertEquals(listOf("Stop apps", "Compact memory"), steps(boost))
    }

    @Test
    fun chainStopsAtTheFirstThatFails() {
        assertEquals("(\necho a # done\n) &&\n(\nexit 3\n)", chain(listOf("echo a # done", "exit 3")))
        assertEquals("(\ntrue\n)", chain(listOf("true")))
    }

    @Test
    fun theStarterFileParses() {
        val text = java.io.File("src/main/res/raw/actions.txt").readText()
        val f = fragment("Actions", text)
        assertEquals(emptyList<String>(), f.models)
        assertEquals(listOf("Close all", "Stop apps", "Compact memory", "Clear caches", "Clean up ART",
            "Compile apps", "Trim storage", "Reset brightness curve", "Reboot"), f.actions.map { it.name })
        assertTrue(f.actions.single { it.name == "Reboot" }.confirm)
        assertTrue(f.actions.single { it.name == "Reset brightness curve" }.confirm)
    }

    @Test
    fun theStarterChecksAndAppsParse() {
        val checks = fragment("Checks.txt", java.io.File("src/main/res/raw/checks.txt").readText()).actions
        assertEquals(listOf("Device health", "Crashes", "Memory hogs", "Temperatures", "Battery", "Wake locks",
            "Display", "Wi-Fi check", "BT Audio"),
            checks.map { it.name })
        assertTrue(checks.none { it.app || it.confirm || it.measure != null })
        val apps = fragment("Apps.txt", java.io.File("src/main/res/raw/apps.txt").readText()).actions
        assertEquals(listOf("App info", "App log", "Stop app", "Clear app cache", "Compile app", "No background",
            "Allow background", "Disable app", "Enable app"), apps.map { it.name })
        assertTrue(apps.all { it.app })
    }

    @Test
    fun theStarterMacrosNameStarterActions() {
        val actions = fragment("Actions.txt", java.io.File("src/main/res/raw/actions.txt").readText()).actions
        val macros = fragment("Macros.txt", java.io.File("src/main/res/raw/macros.txt").readText())
        assertTrue(macros.macros)
        assertEquals(listOf("Boost", "Clear", "Optimize"), macros.actions.map { it.name })
        for (macro in macros.actions) for (step in steps(macro)) assertTrue(step, actions.any { it.name == step })
        assertEquals(listOf(Measure.MEMORY, Measure.STORAGE, null), macros.actions.map { it.measure })
    }

    @Test
    fun aMacroAndAnActionAreSeenApart() {
        val text = "## Boost: Stop apps and compact memory [memory]\nStop apps\nCompact memory\n"
        val macro = fragment("Macros.txt", text).actions.single()
        val action = fragment("Saved.txt", text).actions.single()
        assertTrue(macro.macro)
        assertFalse(action.macro)
        assertNotEquals(Seen.identity(macro), Seen.identity(action)) // Approving one doesn't approve the other
        assertEquals(Seen.identity(macro), Seen.identity(fragment("2_macros.txt", text).actions.single()))
    }

    @Test
    fun nothingRunsOutOfSight() {
        assertEquals("a\n\nb\n\tc", visible("a\n\nb\n\tc")) // One empty line, a tab: as they are
        assertEquals("a\n⋯ 40 empty lines\nrm x", visible("a" + "\n".repeat(41) + "rm x"))
        assertEquals("a\n⋯ 3 empty lines\nb", visible("a\n \n\t\n  \nb")) // Blank is empty
        assertEquals("echo hi ⋯ 300 spaces ⋯ ; rm x", visible("echo hi" + " ".repeat(300) + "; rm x"))
        assertEquals("echo \\u202Eftp\\u202C x", visible("echo \u202Eftp\u202C x")) // Turns the text around
        assertEquals("a\\u200Bb\\u000Dc\\u2028d\\u001B[8m", visible("a\u200Bb\rc\u2028d\u001B[8m"))
        assertEquals("\\uE0041", visible(String(Character.toChars(0xE0041)))) // A tag character
        assertEquals("ünïcødé ✓", visible("ünïcødé ✓"))
        // Spaces other than the plain one, and letters that show as nothing: lines of them would hide what follows
        assertEquals("ls\n\\u00A0\n\\u3164\\u3164\nrm x", visible("ls\n\u00A0\n\u3164\u3164\nrm x"))
        assertEquals("\\u2007\\u3000\\u115F\\u1160\\uFFA0\\u2800", visible("\u2007\u3000\u115F\u1160\uFFA0\u2800"))
        val hidden = "echo hi\n" + "\u00A0\n".repeat(300) + "rm x"
        assertEquals(300, visible(hidden).split("\\u00A0").size - 1)
    }

    @Test
    fun anActionsHashStaysAsItWas() { // Seen's FORMER holds hashes of 1.0's and 1.1's actions: made so
        val action = fragment("1_Actions.txt", "## Stop: Reboot [confirm]\nsvc power reboot\n").actions.single()
        assertEquals("196badd1f8e7a229369994643b1f4694999f30c846760cfa5b5cf9d4d41ed306", Seen.hash(action))
    }
}
