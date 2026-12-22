package com.sahl.tasks

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.util.Log
import java.security.SecureRandom

/**
 * SAF glue for per-device folder sync. The user picks a shared folder once (e.g. one watched by
 * Sahl Sync); this install then writes ONLY `sahl_tasks_<deviceId>.json` there and reads everyone's
 * files to merge with [FolderSyncEngine]. Other devices' files are never modified.
 */
class FolderSyncManager private constructor(private val app: Context) {
    companion object {
        const val ACTION_FOLDER_CHANGED = "com.sahl.sync.ACTION_FOLDER_CHANGED"
        const val EXTRA_FOLDER_URI = "folder_uri"
        const val SAHL_SYNC_PACKAGE = "com.aly.sahlsync"
        private const val SAHL_SYNC_RECEIVER = "com.aly.sahlsync.FolderChangedReceiver"
        const val DEBOUNCE_MS = 1500L
        private const val PREFS = "sahl_tasks_sync"
        private const val MAX_FILE_BYTES = 32 * 1024 * 1024

        @Volatile private var instance: FolderSyncManager? = null
        fun get(c: Context): FolderSyncManager {
            val app = c.applicationContext
            instance?.let { if (it.app === app) return it }
            return synchronized(this) { instance?.takeIf { it.app === app } ?: FolderSyncManager(app).also { instance = it } }
        }

        /** Short, URL/file-safe, stable per install. */
        fun newDeviceId(): String {
            val alphabet = "abcdefghijkmnpqrstuvwxyz23456789"
            val r = SecureRandom()
            return (1..10).map { alphabet[r.nextInt(alphabet.length)] }.joinToString("")
        }
    }

    enum class Status { NEVER, OK, ERROR, NO_ACCESS }

    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val repo = TaskRepo.get(app)
    private val main = Handler(Looper.getMainLooper())
    private val exportRunnable = Runnable { exportNow() }

    val deviceId: String
        get() = prefs.getString("device_id", null) ?: newDeviceId().also { prefs.edit().putString("device_id", it).apply() }

    val folderUri: Uri? get() = prefs.getString("folder_uri", null)?.let { Uri.parse(it) }
    val isConnected: Boolean get() = folderUri != null
    val lastSyncAt: Long get() = prefs.getLong("last_sync_at", 0)
    val lastStatus: Status get() = runCatching { Status.valueOf(prefs.getString("last_status", "NEVER")!!) }.getOrDefault(Status.NEVER)
    val lastFileCount: Int get() = prefs.getInt("last_files", 0)

    fun pickFolderIntent(): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
    )

    fun onFolderPicked(uri: Uri): Boolean = try {
        app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        prefs.edit().putString("folder_uri", uri.toString()).apply()
        true
    } catch (e: Exception) {
        Log.w("SahlTasks", "Cannot persist folder permission", e); false
    }

    fun disconnect() {
        main.removeCallbacks(exportRunnable)
        folderUri?.let { uri ->
            runCatching { app.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        }
        prefs.edit().remove("folder_uri").putString("last_status", Status.NEVER.name).putLong("last_sync_at", 0).apply()
    }

    /** Debounced (1500 ms) export of this device's snapshot after any local change. */
    fun scheduleExport() {
        if (!isConnected) return
        main.removeCallbacks(exportRunnable)
        main.postDelayed(exportRunnable, DEBOUNCE_MS)
    }

    private fun exportNow() {
        val tree = folderUri ?: return
        val id = deviceId
        repo.io({ db -> writeOwnFile(tree, FolderSyncEngine.toJson(db.snapshot(id, System.currentTimeMillis()))) }, { ok ->
            if (ok) broadcastChanged(tree)
        })
    }

    /** Scans every `sahl_tasks_*.json`, merges, writes our own file. [done] gets `true` if local data changed. */
    fun syncNow(done: (changed: Boolean, ok: Boolean) -> Unit = { _, _ -> }) {
        val tree = folderUri ?: return done(false, false)
        main.removeCallbacks(exportRunnable)
        val id = deviceId
        repo.io({ db ->
            val files = listFiles(tree) ?: return@io Triple(false, Status.NO_ACCESS, 0)
            val remotes = files.mapNotNull { (name, doc) ->
                if (FolderSyncEngine.deviceIdFromFileName(name) == null) null
                else readText(doc)?.let { FolderSyncEngine.parseOrNull(it) } // malformed/partial files are skipped
            }
            val local = db.snapshot(id, System.currentTimeMillis())
            val result = FolderSyncEngine.merge(local, remotes)
            if (result.changed) {
                db.applyAll(result.changedLists, result.changedTasks, result.changedItems, result.changedHabits, result.changedLogs)
                repo.refreshSurfaces(db)
            }
            val wrote = writeOwnFile(tree, FolderSyncEngine.toJson(result.merged))
            Triple(result.changed, if (wrote) Status.OK else Status.ERROR, remotes.size)
        }, { (changed, status, count) ->
            prefs.edit().putString("last_status", status.name).putInt("last_files", count)
                .apply { if (status == Status.OK) putLong("last_sync_at", System.currentTimeMillis()) }.apply()
            if (status == Status.OK) broadcastChanged(tree)
            if (changed) CloudSyncManager.get(app).onLocalWrite()
            done(changed, status == Status.OK)
        }, {
            prefs.edit().putString("last_status", Status.ERROR.name).apply()
            done(false, false)
        })
    }

    // ------------------------------------------------------------------ SAF helpers (background thread)

    private fun treeDocUri(tree: Uri): Uri =
        DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    /** (displayName, documentUri) of direct children, or null when access was lost. */
    private fun listFiles(tree: Uri): List<Pair<String, Uri>>? = try {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val cols = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        app.contentResolver.query(children, cols, null, null, null)?.use { c ->
            buildList {
                while (c.moveToNext()) {
                    val name = c.getString(1) ?: continue
                    add(name to DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)))
                }
            }
        }
    } catch (e: Exception) {
        Log.w("SahlTasks", "Cannot list sync folder", e); null
    }

    private fun readText(doc: Uri): String? = try {
        app.contentResolver.openInputStream(doc)?.use { input ->
            val bytes = input.readBytes()
            if (bytes.size > MAX_FILE_BYTES) null else String(bytes, Charsets.UTF_8)
        }
    } catch (e: Exception) { null }

    private fun writeOwnFile(tree: Uri, json: String): Boolean = try {
        val name = FolderSyncEngine.fileNameFor(deviceId)
        val existing = listFiles(tree)?.firstOrNull { it.first == name }?.second
        val doc = existing ?: DocumentsContract.createDocument(app.contentResolver, treeDocUri(tree), "application/json", name)
        if (doc == null) false else {
            app.contentResolver.openOutputStream(doc, "wt")?.use { it.write(json.toByteArray(Charsets.UTF_8)) } != null
        }
    } catch (e: Exception) {
        Log.w("SahlTasks", "Cannot write own sync file", e); false
    }

    /** Optional nudge so Sahl Sync can upload immediately (same-key Sahl Union apps only). */
    internal fun broadcastChanged(tree: Uri) {
        runCatching {
            app.sendBroadcast(
                Intent(ACTION_FOLDER_CHANGED)
                    .setComponent(ComponentName(SAHL_SYNC_PACKAGE, SAHL_SYNC_RECEIVER))
                    .putExtra(EXTRA_FOLDER_URI, tree.toString()),
                SahlCore.UNION,
            )
        }
    }
}
