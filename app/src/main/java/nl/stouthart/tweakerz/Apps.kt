package nl.stouthart.tweakerz

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager

/** An app for an action to run on: its package name, its name, whether it's the system's, and whether it's on. */
internal class App(val pkg: String, val label: String, val system: Boolean, val on: Boolean)

/** The apps on this device by name, disabled ones too; Tweakerz not: an action on it would end itself. */
internal fun apps(context: Context): List<App> {
    val pm = context.packageManager
    val flags = PackageManager.MATCH_DISABLED_COMPONENTS or PackageManager.MATCH_DISABLED_UNTIL_USED_COMPONENTS
    return pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(flags.toLong()))
        .filter { it.packageName != context.packageName }
        .map {
            val label = it.loadLabel(pm).toString().trim().ifEmpty { it.packageName }
            App(it.packageName, label, it.flags and ApplicationInfo.FLAG_SYSTEM != 0, it.enabled)
        }
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
}

/** Those of [apps] whose name or package holds [query]; the system's too only with [all]. */
internal fun appsMatching(apps: List<App>, query: String, all: Boolean): List<App> {
    val q = query.trim()
    return apps.filter {
        (all || !it.system) && (q.isEmpty() || it.label.contains(q, ignoreCase = true) ||
            it.pkg.contains(q, ignoreCase = true))
    }
}
