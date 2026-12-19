package nl.stouthart.tweakerz

import java.io.IOException
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.SocketException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.FormatStyle
import java.util.Locale

/** How long the device has been up, [seconds] of it, as "6d 8h 22m": days and hours only once there are any. */
internal fun uptime(seconds: Long): String {
    val m = "${seconds % 3600 / 60}m"
    if (seconds < 3600) return m
    val h = "${seconds % 86400 / 3600}h $m"
    return if (seconds < 86400) h else "${seconds / 86400}d $h"
}

/** The newest of Android's names in [known], the list of them it knows, as "Cinnamon Bun"; "" for none. */
internal fun codename(known: String) =
    known.substringAfterLast(',').trim().replace(Regex("(?<=[a-z])(?=[A-Z])"), " ")

/**
 * The security update [date], 2026-10-05, as "October 5, 2026" in [locale], or not [long] as "Oct 5, 2026", so
 * Android's line is less likely to wrap on a phone's card; "" for what isn't a date.
 */
internal fun patchDate(date: String, locale: Locale, long: Boolean): String = try {
    val style = if (long) FormatStyle.LONG else FormatStyle.MEDIUM
    LocalDate.parse(date).format(DateTimeFormatter.ofLocalizedDate(style).withLocale(locale))
} catch (e: DateTimeParseException) {
    ""
}

/** The system property [name], as getprop gives it to any app; "" where it can't. Blocks for its process. */
internal fun getprop(name: String): String = try {
    ProcessBuilder("getprop", name).start().inputStream.bufferedReader().use { it.readText().trim() }
} catch (e: IOException) {
    ""
}

/** The device's IPv4 address on Wi-Fi; null without one. */
internal fun wifiAddress(): String? = try {
    NetworkInterface.getByName("wlan0")?.inetAddresses?.toList()?.firstOrNull { it is Inet4Address }?.hostAddress
} catch (e: SocketException) {
    null
}
