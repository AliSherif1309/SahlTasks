package com.sahl.tasks

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.drawable.Drawable
import android.os.Build
import java.text.Collator
import java.util.Locale

data class SahlUnionApp(
    val packageName: String,
    val label: String,
    val order: Int = SahlUnionDiscovery.DEFAULT_ORDER,
    val icon: Drawable? = null,
    val hasBadgeGlyph: Boolean = false
)

object SahlUnionDiscovery {
    const val ACTION_SAHL_UNION_APP = "com.sahl.action.UNION_APP"
    const val META_SHORT_LABEL = "com.sahl.union.short_label"
    const val META_ORDER = "com.sahl.union.order"
    const val META_BADGE_ICON = "com.sahl.union.badge_icon"
    const val DEFAULT_ORDER = 100

    @Volatile private var catalog: List<UnionCatalogEntry>? = null

    @JvmStatic
    fun discoverInstalledSahlApps(context: Context): List<SahlUnionApp> {
        val pm = context.packageManager
        val locale = context.resources.configuration.locales[0] ?: Locale.getDefault()
        val self = context.packageName
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val launchable = queryActivities(pm, launcherIntent, 0)
            .filter { it.activityInfo.exported }
            .mapTo(HashSet()) { it.activityInfo.packageName }
        launchable.remove(self)

        val registered = queryActivities(pm, Intent(ACTION_SAHL_UNION_APP), PackageManager.GET_META_DATA)
            .filter { it.activityInfo.exported && it.activityInfo.packageName in launchable }
            .sortedBy { it.activityInfo.name }
            .map { registration(context, it) }

        val entries = catalog ?: context.assets.open("union-catalog.json")
            .bufferedReader().use { parseUnionCatalog(it.readText()) }.also { catalog = it }
        val registeredPackages = registered.mapTo(HashSet()) { it.packageName }
        val legacy = entries.flatMap { entry ->
            entry.packageNames.mapNotNull { pkg ->
                if (pkg in registeredPackages || pkg !in launchable) return@mapNotNull null
                SahlUnionApp(pkg, entry.label(locale.language), entry.order, launcherIcon(pm, pkg))
            }
        }
        return mergeUnionApps(self, locale, registered, legacy)
    }

    @JvmStatic
    fun launch(context: Context, packageName: String): Boolean = try {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
        if (intent == null) {
            false
        } else {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    @Suppress("DEPRECATION")
    private fun queryActivities(pm: PackageManager, intent: Intent, flags: Int): List<ResolveInfo> =
        if (Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(flags.toLong()))
        } else {
            pm.queryIntentActivities(intent, flags)
        }

    @Suppress("DEPRECATION")
    private fun registration(context: Context, match: ResolveInfo): SahlUnionApp {
        val activity = match.activityInfo
        val pkg = activity.packageName
        val metadata = activity.metaData
        val pm = context.packageManager
        val shortLabel = when (val value = metadata?.get(META_SHORT_LABEL)) {
            is CharSequence -> value.toString()
            is Int -> localizedText(context, pkg, value)
            else -> null
        }
        val label = shortLabel?.trim()?.takeIf { it.isNotEmpty() }
            ?: localizedText(context, match.resolvePackageName ?: pkg, match.labelRes)
            ?: activity.nonLocalizedLabel?.toString()
            ?: localizedText(context, pkg, activity.labelRes)
            ?: localizedText(context, pkg, activity.applicationInfo.labelRes)
            ?: match.loadLabel(pm).toString().takeIf { it.isNotBlank() }
            ?: pkg
        val badge = metadata?.getInt(META_BADGE_ICON, 0)?.takeIf { it != 0 }?.let {
            pm.getDrawable(pkg, it, activity.applicationInfo)
        }
        return SahlUnionApp(
            pkg, label, metadata?.getInt(META_ORDER, DEFAULT_ORDER) ?: DEFAULT_ORDER,
            badge ?: launcherIcon(pm, pkg), badge != null
        )
    }

    private fun localizedText(context: Context, pkg: String, id: Int): String? {
        if (id == 0) return null
        return try {
            val config = Configuration().apply { setLocales(context.resources.configuration.locales) }
            context.createPackageContext(pkg, 0).createConfigurationContext(config)
                .getString(id).trim().takeIf { it.isNotEmpty() }
        } catch (_: PackageManager.NameNotFoundException) {
            null
        } catch (_: Resources.NotFoundException) {
            null
        }
    }

    private fun launcherIcon(pm: PackageManager, pkg: String): Drawable? = try {
        pm.getApplicationIcon(pkg)
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }
}

internal fun mergeUnionApps(
    self: String,
    locale: Locale,
    registered: List<SahlUnionApp>,
    legacy: List<SahlUnionApp>
): List<SahlUnionApp> {
    val collator = Collator.getInstance(locale)
    val comparator = compareBy<SahlUnionApp> { it.order }
        .thenComparator { a, b -> collator.compare(a.label, b.label) }
        .thenBy { it.packageName }
        .thenBy { it.label }
    return (registered.sortedWith(comparator) + legacy.sortedWith(comparator))
        .filter { it.packageName != self }
        .distinctBy { it.packageName }
        .sortedWith(comparator)
}
