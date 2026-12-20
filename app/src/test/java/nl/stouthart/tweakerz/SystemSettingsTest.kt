package nl.stouthart.tweakerz

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    // getprop's list, as the shell reads it for Properties: "[name]: [value]", a value over more lines too
    private val properties = listed("""
        property [ro.build.id]: [CP1A]
        property [init.svc.vendor.x@1.0-service]: [running]
        property [multi]: [first
        property second]
        property [debug.empty]: []
    """.trimIndent())

    @Test
    fun propertiesByName() {
        assertEquals(listOf(
            Setting(PROPERTY, "debug.empty", ""),
            Setting(PROPERTY, "init.svc.vendor.x@1.0-service", "running"),
            Setting(PROPERTY, "multi", "first\nsecond"),
            Setting(PROPERTY, "ro.build.id", "CP1A"),
        ), properties)
        assertEquals(listOf("ro.build.id"), matching(properties, "cp1a", PROPERTY).map { it.key })
    }

    @Test
    fun addAPropertyOnlyForANameSetpropTakes() {
        assertEquals("persist.log.tag", newKey(properties, " persist.log.tag ", PROPERTY))
        assertEquals("vendor.x@1.0", newKey(properties, "vendor.x@1.0", PROPERTY)) // @ is fine in a property
        assertNull(newKey(all, "vendor.x@1.0", "global")) // Not in a setting
        assertNull(newKey(properties, "ro.build.id", PROPERTY))
        for (bad in listOf(".log", "log.", "log..tag", "two words", "")) {
            assertNull(bad, newKey(properties, bad, PROPERTY))
        }
        // A setting by the same name isn't a property
        assertEquals("wifi_on", newKey(all, "wifi_on", PROPERTY))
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
    fun undosKeptAndReadBack() {
        val changes = listOf(Change("global", "wifi_on", "1"), Change("secure", "new_key", null),
            Change("system", "odd", "a,b;c\nd=é"), Change(PROPERTY, "debug.x", ""))
        assertEquals(changes, changes(kept(changes)))
        assertEquals(emptyList<Change>(), changes(""))
        assertEquals(listOf(Change("global", "a", null)), changes("Z2xvYmFs,YQ==;!!;eA==")) // Unreadable ones go
    }
}
