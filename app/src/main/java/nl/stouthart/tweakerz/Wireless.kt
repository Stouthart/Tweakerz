package nl.stouthart.tweakerz

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import java.io.Closeable
import java.io.IOException

/**
 * Wireless debugging, adb over Wi-Fi, in Developer options: the door to the shell. The app switches it itself once
 * the shell has granted it WRITE_SECURE_SETTINGS, right after pairing ([grantSelf]): on for a command, off after.
 */
internal object Wireless {
    const val ADB_WIFI_ENABLED = "adb_wifi_enabled" // Settings.Global's, hidden from apps.
    private const val SEARCH_MS = 8_000L // How long adbd may take to show, once switched on or on already
    private const val SWITCHED = "switched_on" // In prefs while it's on for a command: on still after Tweakerz ended

    private fun prefs(context: Context) = context.getSharedPreferences("wireless", Context.MODE_PRIVATE)

    fun developerOptions(context: Context) =
        Settings.Global.getInt(context.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1

    fun isOn(context: Context) = Settings.Global.getInt(context.contentResolver, ADB_WIFI_ENABLED, 0) == 1

    fun canSwitch(context: Context) =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /** Needs [canSwitch]. Android turns it off again without Wi-Fi, and asks first on a network it doesn't know. */
    fun set(context: Context, on: Boolean) {
        val message = context.getString(if (on) R.string.wireless_enable_failed else R.string.wireless_disable_failed)
        val written = try {
            Settings.Global.putInt(context.contentResolver, ADB_WIFI_ENABLED, if (on) 1 else 0)
        } catch (e: SecurityException) {
            throw IOException(message, e)
        }
        if (!written) throw IOException(message)
    }

    /** Developer options with Wireless debugging lit up: no app may open its own screen. */
    fun settings(): Intent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
        .putExtra(":settings:fragment_args_key", "toggle_adb_wireless")
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * [command] as the shell. Switches Wireless debugging on for it if it was off and the app may, and off after; on,
     * it stays on. A key adbd refuses has the app forget the pairing, unless [justPaired]: adbd may take a moment to
     * know it. [showTail] keeps the end of the output for display rather than the beginning for parsing; [lines] has
     * each line of it as it comes, for a command that runs on until [lines] throws; [opened] the connection's socket,
     * before it connects, to close from elsewhere and end the command, or its setup, at once.
     * Blocks, for as long as the command runs. One at a time: one that switched Wireless debugging on must not have it
     * switched off under it by another.
     */
    @Synchronized
    @SuppressLint("ApplySharedPref") // commit(): on disk before it's on, off the main thread
    fun run(
        context: Context,
        command: String,
        showTail: Boolean = false,
        justPaired: Boolean = false,
        lines: ((String) -> Unit)? = null,
        opened: ((Closeable) -> Unit)? = null,
    ): Adb.Result {
        recover(context)
        val key = AdbKey.load(context)
        val wasOn = isOn(context)
        if (!wasOn) {
            if (!canSwitch(context)) throw IOException(context.getString(R.string.wireless_off))
            if (!prefs(context).edit().putBoolean(SWITCHED, true).commit()) {
                throw IOException(context.getString(R.string.wireless_recovery_not_saved))
            }
        }
        try {
            if (!wasOn) set(context, true)
            val port = Discovery.port(context, Discovery.CONNECT, SEARCH_MS)
                ?: restarted(context, wasOn)
                ?: throw IOException(context.getString(R.string.no_connect_service))
            val adb = try {
                Adb.connect(port, key, opened)
            } catch (e: Adb.Refused) {
                if (!justPaired) AdbKey.unpair(context)
                throw e
            }
            return adb.use { it.shell(command, showTail, lines) }
        } finally {
            Thread.interrupted() // A stopped Monitor's interrupt, come too late to end a wait: not to fail what's next
            if (!wasOn) recover(context)
        }
    }

    /**
     * Switches Wireless debugging off when a command had it on as Tweakerz ended, killed in the middle: at its next
     * start. Blocks while a command runs, as when the screen is made anew meanwhile: that one switches it off itself.
     */
    @Synchronized
    @SuppressLint("ApplySharedPref") // Keep the marker until the switch succeeds and its removal is on disk.
    fun recover(context: Context) {
        val prefs = prefs(context)
        if (!prefs.getBoolean(SWITCHED, false)) return
        if (isOn(context)) set(context, false)
        if (!prefs.edit().remove(SWITCHED).commit()) {
            throw IOException(context.getString(R.string.wireless_recovery_not_saved))
        }
    }

    /**
     * The port, once Wireless debugging is switched off and on again, for one that was on, [wasOn], yet didn't show in
     * all of [SEARCH_MS]: after a reboot the setting may still say on while adbd doesn't listen. Not sooner: a slow
     * search would otherwise cut a computer's session with it. Null when the app may not switch it.
     */
    private fun restarted(context: Context, wasOn: Boolean): Int? {
        if (!wasOn || !canSwitch(context)) return null
        set(context, false)
        try {
            Thread.sleep(1_000) // Android must see it off: on again straight away may read as no change.
        } finally {
            set(context, true) // Also when the wait is interrupted, a Monitor stopped: it was on, so on it stays
        }
        return Discovery.port(context, Discovery.CONNECT, SEARCH_MS)
    }

    /** Has the shell grant the app WRITE_SECURE_SETTINGS, with which it switches Wireless debugging itself. */
    fun grantSelf(context: Context) {
        val command = "pm grant ${context.packageName} ${Manifest.permission.WRITE_SECURE_SETTINGS}"
        var attempt = 1
        while (true) {
            val result = try {
                run(context, command, justPaired = true)
            } catch (e: IOException) {
                if (attempt++ == 3) throw e
                Thread.sleep(1_000) // adbd may take a moment to know a key it has just paired.
                continue
            }
            if (result.exit != 0) throw IOException(reason(result.err) ?: "pm grant: exit ${result.exit}")
            return
        }
    }
}
