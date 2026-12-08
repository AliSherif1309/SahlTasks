package com.sahl.tasks

import android.app.Activity

/** Keeps update prompts and permission-return handling bound to the current activity. */
class AppUpdates(private val activity: Activity) {
    private var resumed = false
    private var busy = false
    private var waitingForPermission = false
    private var offer: Updater.Release? = null
    var onStatus: ((String) -> Unit)? = null

    fun onResume() {
        resumed = true
        if (waitingForPermission) {
            waitingForPermission = false
            if (activity.packageManager.canRequestPackageInstalls()) {
                if (!Updater.install(activity)) offer?.let { Updater.openPage(activity, it) }
            } else offer?.let { Updater.openPage(activity, it) }
        }
    }
    fun onPause() { resumed = false }
    fun check(manual: Boolean) {
        if (busy) return
        if (manual) { busy = true; onStatus?.invoke(activity.getString(R.string.update_checking)) }
        Updater.check(activity, manual) { result ->
            busy = false
            result.fold({ release ->
                offer = release
                onStatus?.invoke(if (release == null) activity.getString(R.string.update_current) else activity.getString(R.string.update_available, release.tag))
                if (release != null && resumed) showOffer(release)
            }, { if (manual) onStatus?.invoke(activity.getString(R.string.update_error)) })
        }
    }
    private fun showOffer(release: Updater.Release) {
        SahlUi.dialog(activity, activity.getString(R.string.update_available, release.tag), release.notes,
            actions = listOf(
                SahlUi.Action(activity.getString(R.string.update_later)),
                SahlUi.Action(activity.getString(R.string.update_now), primary = true) { download(release) }
            ))
    }
    private fun download(release: Updater.Release) {
        val p = SahlUi.palette(activity)
        val progress = SahlUi.label(activity, activity.getString(R.string.update_downloading), p, 15f)
        val dialog = SahlUi.dialog(activity, activity.getString(R.string.update_now), content = progress, actions = emptyList())
        dialog.setCancelable(false)
        Updater.download(activity, release, { percent ->
            progress.text = activity.getString(R.string.update_progress, percent)
        }, { success ->
            dialog.dismiss()
            if (!success) {
                SahlUi.dialog(activity, activity.getString(R.string.update_error), activity.getString(R.string.update_open_browser),
                    actions = listOf(SahlUi.Action(activity.getString(R.string.update_later)),
                        SahlUi.Action(activity.getString(R.string.update_browser), primary = true) { Updater.openPage(activity, release) }))
            } else {
                waitingForPermission = !activity.packageManager.canRequestPackageInstalls()
                if (!Updater.install(activity)) { waitingForPermission = false; Updater.openPage(activity, release) }
            }
        })
    }
}
