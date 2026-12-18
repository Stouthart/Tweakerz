package nl.stouthart.tweakerz

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class SystemSettingsTest {
    private val all = listed("""
        global wifi_on=1
        global zen_mode=0
        secure ui_night_mode=2
        secure long_value=first line
        secure second line
        secure   "url": "https://example.com/?q=x"
        system font_scale=1.0
        system Wifi_Sleep=a=b
        noise
    """.trimIndent())

    @Test
    fun listedByName() {
        assertEquals(listOf("font_scale", "long_value", "ui_night_mode", "wifi_on", "Wifi_Sleep", "zen_mode"),
            all.map { it.key })
        // Over more lines, one with a "=" of its own
        val long = "first line\nsecond line\n  \"url\": \"https://example.com/?q=x\""
        assertEquals(Setting("secure", "long_value", long), all[1])
        assertEquals("a=b", all.single { it.key == "Wifi_Sleep" }.value) // The first = ends the name
    }

    @Test
    fun dumpWithPropertiesAndFlags() {
        val dump = listed("""
            global adb_wifi_enabled=1
            property [ro.build.id]: [CP1A]
            property [init.svc.vendor.x@1.0-service]: [running]
            property [multi]: [first
            property second]
            flag runtime/flag=true
            flag runtime/json={
            flag   "a=b": 1
            flag }
            secure ui_night_mode=2
            stray line
        """.trimIndent())
        assertEquals(listOf(
            Setting("global", "adb_wifi_enabled", "1"),
            Setting(PROPERTY, "init.svc.vendor.x@1.0-service", "running"),
            Setting(PROPERTY, "multi", "first\nsecond"),
            Setting(PROPERTY, "ro.build.id", "CP1A"),
            Setting(FLAG, "runtime/flag", "true"),
            Setting(FLAG, "runtime/json", "{\n  \"a=b\": 1\n}"),
            Setting("secure", "ui_night_mode", "2"),
        ), dump)
    }

    @Test
    fun changedBetweenTwoSnapshots() {
        val before = listOf(Setting("global", "a", "1"), Setting("global", "b", "2"), Setting(PROPERTY, "c", "3"),
            Setting("secure", "d", "null"))
        val after = listOf(Setting("global", "a", "1"), Setting("global", "b", "5"), Setting(FLAG, "x/e", "4"),
            Setting("secure", "d", "null"))
        assertEquals(listOf(Change("global", "b", "5", "2"), Change(PROPERTY, "c", null, "3"),
            Change(FLAG, "x/e", "4", null)), changed(before, after))
        assertEquals(emptyList<Change>(), changed(before, before))
        val changes = changed(before, after)
        assertEquals(listOf("c"), matchingChanges(changes, "3", null).map { it.key }) // What it was
        assertEquals(listOf("b"), matchingChanges(changes, "", "global").map { it.key })
    }

    @Test
    fun failedUndoKeepsNamespacesApart() {
        val global = Change("global", "same_name", "1", "0")
        val secure = Change("secure", "same_name", "1", "0")
        val attempted = listOf(global, secure)
        assertEquals(setOf(secure), failedChanges(attempted, "1\n"))
        assertThrows(IOException::class.java) { failedChanges(attempted, "2\n") }
    }

    @Test
    fun searchByNameThenValue() {
        assertEquals(listOf("wifi_on", "Wifi_Sleep"), matching(all, " WIFI ", null).map { it.key })
        assertEquals(listOf("Wifi_Sleep"), matching(all, "wifi", "system").map { it.key })
        assertEquals(listOf("ui_night_mode", "zen_mode"), matching(all, "mode", null).map { it.key })
        assertEquals(listOf("long_value"), matching(all, "second", null).map { it.key }) // In the value only
        // A match in the name before one in the value only
        val two = listOf(Setting("global", "a", "night_mode"), Setting("global", "mode_b", "1"))
        assertEquals(listOf("mode_b", "a"), matching(two, "mode", null).map { it.key })
        assertEquals(6, matching(all, "", null).size)
    }

    @Test
    fun addOnlyForANewName() {
        assertEquals("peak_refresh_rate", newKey(all, " peak_refresh_rate ", null))
        assertNull(newKey(all, "wifi_on", null))
        assertEquals("wifi_on", newKey(all, "wifi_on", "secure")) // Global has it, secure not
        assertNull(newKey(all, "two words", null))
        assertNull(newKey(all, "", null))
    }

    @Test
    fun quotedForTheShell() {
        assertEquals("'a b'", quote("a b"))
        assertEquals("'it'\\''s'", quote("it's"))
        assertEquals("''", quote(""))
    }

    @Test
    fun shellErrorsInShort() {
        val err = "Exception occurred while executing 'put':\njava.lang.IllegalArgumentException: Invalid value: 2 " +
            "for setting: accelerometer_rotation\n\tat com.android.providers.settings.SettingsProvider.x(S.java:1)\n"
        assertEquals("Invalid value: 2 for setting: accelerometer_rotation", reason(err))
        assertEquals("settings: not found", reason("\n settings: not found\nmore\n"))
        assertNull(reason(" \n"))
    }

    @Test
    fun changedOverValuesAndNone() {
        val adb = Wireless.ADB_WIFI_ENABLED
        val before = listOf(
            Setting("global", "wifi_on", "1"),
            Setting("global", "same", "1"),
            Setting("secure", "empty", "null"),
            Setting("system", "was_gone", "3"),
            Setting("global", adb, "0"),
        )
        val after = listOf(
            Setting("global", "wifi_on", "0"),
            Setting("global", "same", "1"),
            Setting("system", "new_one", "5"),
            Setting("system", "new_null", "null"),
            Setting("global", adb, "1"),
        )
        // A setting without a value is as one that's gone: "empty" gone and "new_null" new are no change
        val changes = changed(before, after)
        assertEquals(listOf(Change("global", adb, "1", "0"), Change("system", "new_one", "5", null),
            Change("system", "was_gone", null, "3"), Change("global", "wifi_on", "0", "1")), changes)
        assertEquals(listOf(false, true, true, true), changes.map { it.undoable }) // Wireless debugging's own not
    }
}
