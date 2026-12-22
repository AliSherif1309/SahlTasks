package com.sahl.tasks

import android.app.Activity
import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CredentialManagerCallback
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.gms.tasks.Tasks
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.FirebaseApp
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.firestoreSettings
import com.google.firebase.firestore.persistentCacheSettings
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Optional, offline-first Firebase Auth (Google Sign-In via AndroidX Credential Manager) +
 * real-time Firestore bidirectional sync manager.
 *
 * - Keeps SahlTasks 100% usable offline when signed out.
 * - Uses Firestore local offline persistence so queued writes survive offline periods.
 * - On first sign-in / manual sync: merges local SQLite DB with Firestore via [CloudSyncEngine]
 *   (last-write-wins on `updatedAt`, tombstone propagation, zero data loss).
 * - While signed in and foregrounded: subscribes to real-time snapshot listeners on
 *   `users/{uid}/tasks`, `users/{uid}/habits`, and `users/{uid}/habit_logs`, and pushes local
 *   CRUD changes immediately.
 */
class CloudSyncManager private constructor(private val app: Context) {
    companion object {
        private const val TAG = "SahlCloudSync"
        private const val PREFS = "sahl_tasks_cloud_sync"
        private const val KEY_LAST_SYNC_AT = "last_sync_at"
        private const val PUSH_DEBOUNCE_MS = 150L
        private const val BACKGROUND_DETACH_MS = 5_000L
        private const val MAX_BATCH_OPS = 450

        @Volatile private var instance: CloudSyncManager? = null

        fun get(context: Context): CloudSyncManager {
            val app = context.applicationContext
            instance?.let { if (it.app === app) return it }
            return synchronized(this) {
                instance?.takeIf { it.app === app } ?: CloudSyncManager(app).also { instance = it }
            }
        }

        @JvmStatic
        fun install(application: Application) {
            if (Build.FINGERPRINT == "robolectric") return
            runCatching { get(application).ensureLifecycleRegistered(application) }
                .onFailure { Log.w(TAG, "Could not install cloud sync lifecycle", it) }
        }
    }

    data class AccountInfo(
        val uid: String,
        val displayName: String,
        val email: String,
    )

    enum class SyncState {
        SIGNED_OUT,
        SYNCING,
        SYNCED,
        OFFLINE,
        ERROR,
    }

    private data class SyncedStamp(val updatedAt: Long, val deleted: Boolean, val category: String = "")

    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val credentialExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "sahl-cloud-auth").apply { isDaemon = true }
    }

    private val stateListeners = CopyOnWriteArraySet<() -> Unit>()
    private val dataListeners = CopyOnWriteArraySet<() -> Unit>()

    private val lifecycleInstalled = AtomicBoolean(false)
    private val networkRegistered = AtomicBoolean(false)
    private val firestoreConfigured = AtomicBoolean(false)
    private val listenersAttached = AtomicBoolean(false)
    private val fullSyncInFlight = AtomicBoolean(false)

    private var startedActivities = 0
    private var attachedUid: String? = null
    private var tasksReg: ListenerRegistration? = null
    private var habitsReg: ListenerRegistration? = null
    private var habitLogsReg: ListenerRegistration? = null

    private val pushedTasks = ConcurrentHashMap<String, SyncedStamp>()
    private val pushedHabits = ConcurrentHashMap<String, SyncedStamp>()
    private val pushedLogs = ConcurrentHashMap<String, SyncedStamp>()
    @Volatile private var initialSyncComplete = false
    @Volatile private var localWriteWatermark = 0L

    @Volatile var syncState: SyncState = SyncState.SIGNED_OUT
        private set
    @Volatile var lastError: String? = null
        private set

    val lastSyncAt: Long
        get() = prefs.getLong(KEY_LAST_SYNC_AT, 0L)

    private val pushRunnable = Runnable { pushLocalChangesNow() }
    private val detachRunnable = Runnable {
        if (startedActivities <= 0) stopRealtimeSync()
    }

    private fun firebaseAuthOrNull(): FirebaseAuth? = runCatching {
        if (Build.FINGERPRINT == "robolectric") return null
        if (FirebaseApp.getApps(app).isEmpty()) {
            FirebaseApp.initializeApp(app) ?: return null
        }
        FirebaseAuth.getInstance()
    }.getOrNull()

    private fun firestoreOrNull(): FirebaseFirestore? = runCatching {
        if (Build.FINGERPRINT == "robolectric") return null
        if (FirebaseApp.getApps(app).isEmpty()) {
            FirebaseApp.initializeApp(app) ?: return null
        }
        val db = FirebaseFirestore.getInstance()
        if (firestoreConfigured.compareAndSet(false, true)) {
            runCatching {
                db.firestoreSettings = firestoreSettings {
                    setLocalCacheSettings(persistentCacheSettings {
                        setSizeBytes(FirebaseFirestoreSettings.CACHE_SIZE_UNLIMITED)
                    })
                }
            }.onFailure { Log.d(TAG, "Firestore settings already initialized: ${it.message}") }
        }
        db
    }.getOrNull()

    val currentAccount: AccountInfo?
        get() {
            val user = firebaseAuthOrNull()?.currentUser ?: return null
            val email = user.email.orEmpty()
            val name = user.displayName?.takeIf { it.isNotBlank() } ?: email.substringBefore('@')
            return AccountInfo(user.uid, name, email)
        }

    val isSignedIn: Boolean
        get() = currentAccount != null

    fun addStateListener(listener: () -> Unit) {
        stateListeners.add(listener)
    }

    fun removeStateListener(listener: () -> Unit) {
        stateListeners.remove(listener)
    }

    fun addDataListener(listener: () -> Unit) {
        dataListeners.add(listener)
    }

    fun removeDataListener(listener: () -> Unit) {
        dataListeners.remove(listener)
    }

    private fun notifyStateChanged() {
        main.post {
            stateListeners.forEach { runCatching { it() } }
        }
    }

    private fun notifyDataChanged() {
        main.post {
            dataListeners.forEach { runCatching { it() } }
        }
    }

    private fun updateState(state: SyncState, error: String? = null) {
        val changed = syncState != state || lastError != error
        syncState = state
        lastError = error
        if (changed) notifyStateChanged()
    }

    fun isOnline(): Boolean = runCatching {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(true)

    // ------------------------------------------------------------------ lifecycle & connectivity

    private fun ensureLifecycleRegistered(application: Application) {
        if (!lifecycleInstalled.compareAndSet(false, true)) return
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                startedActivities++
                main.removeCallbacks(detachRunnable)
                if (startedActivities == 1) onForeground()
            }

            override fun onActivityStopped(activity: Activity) {
                startedActivities = (startedActivities - 1).coerceAtLeast(0)
                if (startedActivities == 0) {
                    main.removeCallbacks(detachRunnable)
                    main.postDelayed(detachRunnable, BACKGROUND_DETACH_MS)
                }
            }

            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
        registerNetworkCallback()
    }

    private fun registerNetworkCallback() {
        if (Build.FINGERPRINT == "robolectric") return
        if (!networkRegistered.compareAndSet(false, true)) return
        runCatching {
            val cm = app.getSystemService(ConnectivityManager::class.java) ?: return
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (!isSignedIn) return
                    if (syncState == SyncState.OFFLINE) {
                        updateState(SyncState.SYNCING)
                    }
                    if (startedActivities > 0) {
                        main.post {
                            startRealtimeSync()
                            syncNow()
                        }
                    }
                }

                override fun onLost(network: Network) {
                    if (!isSignedIn) return
                    if (!isOnline()) updateState(SyncState.OFFLINE)
                }
            })
        }.onFailure { Log.w(TAG, "Network callback registration failed", it) }
    }

    fun onForeground() {
        val account = currentAccount
        if (account == null) {
            updateState(SyncState.SIGNED_OUT)
            return
        }
        if (!isOnline()) {
            updateState(SyncState.OFFLINE)
        }
        startRealtimeSync()
        if (!initialSyncComplete) {
            syncNow()
        } else {
            onLocalWrite()
        }
    }

    // ------------------------------------------------------------------ Google Sign-In & Sign-Out

    fun signInWithGoogle(activity: Activity, onComplete: (ok: Boolean, errorMessage: String?) -> Unit) {
        val auth = firebaseAuthOrNull()
        if (auth == null) {
            main.post { onComplete(false, activity.getString(R.string.cloud_sync_unavailable)) }
            return
        }
        val webClientIdRes = activity.resources.getIdentifier("default_web_client_id", "string", activity.packageName)
        val webClientId = if (webClientIdRes != 0) activity.getString(webClientIdRes) else ""
        if (webClientId.isBlank()) {
            main.post { onComplete(false, activity.getString(R.string.cloud_sync_unavailable)) }
            return
        }

        val credentialManager = CredentialManager.create(activity)
        val signInOption = GetSignInWithGoogleOption.Builder(webClientId).build()
        val primaryRequest = GetCredentialRequest.Builder()
            .addCredentialOption(signInOption)
            .build()

        requestCredential(activity, credentialManager, primaryRequest, allowFallback = true, webClientId = webClientId) { idToken, error ->
            if (idToken == null) {
                main.post { onComplete(false, error) }
                return@requestCredential
            }
            val firebaseCredential = GoogleAuthProvider.getCredential(idToken, null)
            auth.signInWithCredential(firebaseCredential)
                .addOnSuccessListener {
                    (app as? Application)?.let { ensureLifecycleRegistered(it) }
                    resetSyncTracking()
                    updateState(if (isOnline()) SyncState.SYNCING else SyncState.OFFLINE)
                    startRealtimeSync()
                    syncNow { _, _ -> }
                    main.post { onComplete(true, null) }
                }
                .addOnFailureListener { ex ->
                    Log.w(TAG, "Firebase auth signInWithCredential failed", ex)
                    main.post { onComplete(false, ex.localizedMessage ?: activity.getString(R.string.cloud_sync_auth_failed)) }
                }
        }
    }

    private fun requestCredential(
        activity: Activity,
        credentialManager: CredentialManager,
        request: GetCredentialRequest,
        allowFallback: Boolean,
        webClientId: String,
        callback: (idToken: String?, errorMessage: String?) -> Unit,
    ) {
        credentialManager.getCredentialAsync(
            activity,
            request,
            null,
            credentialExecutor,
            object : CredentialManagerCallback<GetCredentialResponse, GetCredentialException> {
                override fun onResult(result: GetCredentialResponse) {
                    val credential = result.credential
                    if (credential is CustomCredential &&
                        credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
                    ) {
                        val token = runCatching { GoogleIdTokenCredential.createFrom(credential.data).idToken }.getOrNull()
                        if (!token.isNullOrBlank()) {
                            callback(token, null)
                            return
                        }
                    }
                    callback(null, activity.getString(R.string.cloud_sync_auth_failed))
                }

                override fun onError(e: GetCredentialException) {
                    if (e is GetCredentialCancellationException) {
                        callback(null, null)
                        return
                    }
                    if (allowFallback && e is NoCredentialException) {
                        val fallbackOption = GetGoogleIdOption.Builder()
                            .setFilterByAuthorizedAccounts(false)
                            .setServerClientId(webClientId)
                            .setAutoSelectEnabled(false)
                            .build()
                        val fallbackRequest = GetCredentialRequest.Builder()
                            .addCredentialOption(fallbackOption)
                            .build()
                        requestCredential(activity, credentialManager, fallbackRequest, false, webClientId, callback)
                        return
                    }
                    Log.w(TAG, "Credential Manager sign-in failed", e)
                    callback(null, e.localizedMessage ?: activity.getString(R.string.cloud_sync_auth_failed))
                }
            },
        )
    }

    fun signOut(onDone: () -> Unit = {}) {
        main.removeCallbacks(pushRunnable)
        main.removeCallbacks(detachRunnable)
        stopRealtimeSync()
        resetSyncTracking()
        runCatching { firebaseAuthOrNull()?.signOut() }
        runCatching {
            CredentialManager.create(app).clearCredentialStateAsync(
                ClearCredentialStateRequest(),
                null,
                credentialExecutor,
                object : CredentialManagerCallback<Void?, ClearCredentialException> {
                    override fun onResult(result: Void?) {}
                    override fun onError(e: ClearCredentialException) {
                        Log.d(TAG, "Clear credential state ignored: ${e.message}")
                    }
                },
            )
        }
        prefs.edit().remove(KEY_LAST_SYNC_AT).apply()
        updateState(SyncState.SIGNED_OUT, null)
        main.post { onDone() }
    }

    private fun resetSyncTracking() {
        pushedTasks.clear()
        pushedHabits.clear()
        pushedLogs.clear()
        initialSyncComplete = false
        localWriteWatermark = 0L
    }

    // ------------------------------------------------------------------ real-time listeners

    fun startRealtimeSync() {
        val account = currentAccount ?: return
        val fs = firestoreOrNull() ?: return
        if (listenersAttached.get() && attachedUid == account.uid) return
        stopRealtimeSync()
        attachedUid = account.uid
        listenersAttached.set(true)

        val userDoc = fs.collection(CloudSyncEngine.COLLECTION_USERS).document(account.uid)
        tasksReg = userDoc.collection(CloudSyncEngine.COLLECTION_TASKS)
            .addSnapshotListener { snap, err -> handleCollectionSnapshot(CloudSyncEngine.COLLECTION_TASKS, snap, err) }
        habitsReg = userDoc.collection(CloudSyncEngine.COLLECTION_HABITS)
            .addSnapshotListener { snap, err -> handleCollectionSnapshot(CloudSyncEngine.COLLECTION_HABITS, snap, err) }
        habitLogsReg = userDoc.collection(CloudSyncEngine.COLLECTION_HABIT_LOGS)
            .addSnapshotListener { snap, err -> handleCollectionSnapshot(CloudSyncEngine.COLLECTION_HABIT_LOGS, snap, err) }
    }

    fun stopRealtimeSync() {
        tasksReg?.remove(); tasksReg = null
        habitsReg?.remove(); habitsReg = null
        habitLogsReg?.remove(); habitLogsReg = null
        attachedUid = null
        listenersAttached.set(false)
    }

    private fun handleCollectionSnapshot(collection: String, snapshot: QuerySnapshot?, error: FirebaseFirestoreException?) {
        if (!isSignedIn) return
        if (error != null) {
            Log.w(TAG, "Snapshot listener error ($collection)", error)
            if (error.code == FirebaseFirestoreException.Code.UNAVAILABLE || !isOnline()) {
                updateState(SyncState.OFFLINE)
            } else {
                updateState(SyncState.ERROR, error.localizedMessage)
            }
            return
        }
        if (snapshot == null) return

        val fromCache = snapshot.metadata.isFromCache
        val changes = snapshot.documentChanges
        if (changes.isEmpty()) {
            if (!fromCache) markSynced() else if (!isOnline()) updateState(SyncState.OFFLINE)
            return
        }

        val remoteTasks = mutableListOf<CloudSyncEngine.RemoteTask>()
        val remoteHabits = mutableListOf<CloudSyncEngine.RemoteHabit>()
        val remoteLogs = mutableListOf<CloudSyncEngine.RemoteHabitLog>()
        val now = System.currentTimeMillis()

        for (change in changes) {
            val doc = change.document
            val docId = doc.id
            if (change.type == DocumentChange.Type.REMOVED) {
                if (fromCache) continue
                when (collection) {
                    CloudSyncEngine.COLLECTION_TASKS -> remoteTasks.add(
                        CloudSyncEngine.RemoteTask(id = docId, title = "", updatedAt = now, deleted = true)
                    )
                    CloudSyncEngine.COLLECTION_HABITS -> remoteHabits.add(
                        CloudSyncEngine.RemoteHabit(id = docId, name = "", updatedAt = now, deleted = true)
                    )
                    CloudSyncEngine.COLLECTION_HABIT_LOGS -> CloudSyncEngine.parseHabitLogDocId(docId)?.let { (hId, day) ->
                        remoteLogs.add(
                            CloudSyncEngine.RemoteHabitLog(docId = docId, habitId = hId, epochDay = day, completed = false, updatedAt = now, deleted = true)
                        )
                    }
                }
                continue
            }
            val normalized = normalizeFirestoreMap(doc.data)
            when (collection) {
                CloudSyncEngine.COLLECTION_TASKS -> CloudSyncEngine.parseRemoteTask(docId, normalized)?.let { remoteTasks.add(it) }
                CloudSyncEngine.COLLECTION_HABITS -> CloudSyncEngine.parseRemoteHabit(docId, normalized)?.let { remoteHabits.add(it) }
                CloudSyncEngine.COLLECTION_HABIT_LOGS -> CloudSyncEngine.parseRemoteHabitLog(docId, normalized)?.let { remoteLogs.add(it) }
            }
        }

        if (remoteTasks.isEmpty() && remoteHabits.isEmpty() && remoteLogs.isEmpty()) {
            if (!fromCache) markSynced() else if (!isOnline()) updateState(SyncState.OFFLINE)
            return
        }

        val repo = TaskRepo.get(app)
        repo.io({ db ->
            val plan = CloudSyncEngine.merge(
                localLists = db.lists(includeDeleted = true),
                localTasks = db.tasks(includeDeleted = true),
                localHabits = db.habits(includeDeleted = true),
                localHabitLogs = db.habitLogs(includeDeleted = true),
                remoteTasks = remoteTasks,
                remoteHabits = remoteHabits,
                remoteHabitLogs = remoteLogs,
                pushAllLocal = false,
            )
            if (plan.hasLocalChanges) {
                db.applyAll(
                    plan.listsToSaveLocally,
                    plan.tasksToSaveLocally,
                    emptyList(),
                    plan.habitsToSaveLocally,
                    plan.habitLogsToSaveLocally,
                )
                repo.refreshSurfaces(db)
            }
            val listNames = db.lists(includeDeleted = false).associate { it.id to it.name }
            remoteTasks.forEach { t ->
                val local = db.task(t.id, includeDeleted = true)
                if (local != null) {
                    val cat = local.listId?.let { listNames[it] }.orEmpty()
                    pushedTasks[local.id] = SyncedStamp(CloudSyncEngine.effectiveUpdatedAt(local.updatedAt, local.createdAt, local.deletedAt), local.deletedAt > 0L, cat)
                }
            }
            remoteHabits.forEach { h ->
                val local = db.habits(includeDeleted = true).firstOrNull { it.id == h.id }
                if (local != null) {
                    pushedHabits[local.id] = SyncedStamp(CloudSyncEngine.effectiveUpdatedAt(local.updatedAt, local.createdAt, local.deletedAt), local.deletedAt > 0L)
                }
            }
            remoteLogs.forEach { l ->
                val local = db.habitLogs(l.habitId, l.epochDay, l.epochDay, includeDeleted = true).firstOrNull()
                if (local != null) {
                    pushedLogs[l.docId] = SyncedStamp(CloudSyncEngine.effectiveUpdatedAt(local.updatedAt, 0L, local.deletedAt), local.deletedAt > 0L)
                }
            }
            plan.hasLocalChanges
        }, { changed ->
            if (!fromCache) markSynced() else if (!isOnline()) updateState(SyncState.OFFLINE)
            if (changed) notifyDataChanged()
        })
    }

    // ------------------------------------------------------------------ full sync & push

    fun syncNow(onDone: (changed: Boolean, ok: Boolean) -> Unit = { _, _ -> }) {
        val account = currentAccount
        val fs = firestoreOrNull()
        if (account == null || fs == null) {
            updateState(SyncState.SIGNED_OUT)
            main.post { onDone(false, false) }
            return
        }
        if (!isOnline()) {
            updateState(SyncState.OFFLINE)
            onLocalWrite()
            main.post { onDone(false, false) }
            return
        }
        if (!fullSyncInFlight.compareAndSet(false, true)) {
            main.post { onDone(false, true) }
            return
        }
        updateState(SyncState.SYNCING)
        val userDoc = fs.collection(CloudSyncEngine.COLLECTION_USERS).document(account.uid)
        val tasksFuture = userDoc.collection(CloudSyncEngine.COLLECTION_TASKS).get()
        val habitsFuture = userDoc.collection(CloudSyncEngine.COLLECTION_HABITS).get()
        val logsFuture = userDoc.collection(CloudSyncEngine.COLLECTION_HABIT_LOGS).get()

        Tasks.whenAllComplete(tasksFuture, habitsFuture, logsFuture)
            .addOnCompleteListener {
                if (!isSignedIn || currentAccount?.uid != account.uid) {
                    fullSyncInFlight.set(false)
                    main.post { onDone(false, false) }
                    return@addOnCompleteListener
                }
                if (!tasksFuture.isSuccessful || !habitsFuture.isSuccessful || !logsFuture.isSuccessful) {
                    fullSyncInFlight.set(false)
                    val err = tasksFuture.exception ?: habitsFuture.exception ?: logsFuture.exception
                    Log.w(TAG, "Full sync read failed", err)
                    if (!isOnline() || (err as? FirebaseFirestoreException)?.code == FirebaseFirestoreException.Code.UNAVAILABLE) {
                        updateState(SyncState.OFFLINE)
                    } else {
                        updateState(SyncState.ERROR, err?.localizedMessage)
                    }
                    main.post { onDone(false, false) }
                    return@addOnCompleteListener
                }

                val tasksSnap = tasksFuture.result
                val habitsSnap = habitsFuture.result
                val logsSnap = logsFuture.result
                val allFromCache = tasksSnap.metadata.isFromCache && habitsSnap.metadata.isFromCache && logsSnap.metadata.isFromCache

                val remoteTasks = tasksSnap.documents.mapNotNull { doc ->
                    CloudSyncEngine.parseRemoteTask(doc.id, normalizeFirestoreMap(doc.data.orEmpty()))
                }
                val remoteHabits = habitsSnap.documents.mapNotNull { doc ->
                    CloudSyncEngine.parseRemoteHabit(doc.id, normalizeFirestoreMap(doc.data.orEmpty()))
                }
                val remoteLogs = logsSnap.documents.mapNotNull { doc ->
                    CloudSyncEngine.parseRemoteHabitLog(doc.id, normalizeFirestoreMap(doc.data.orEmpty()))
                }

                val repo = TaskRepo.get(app)
                repo.io({ db ->
                    val plan = CloudSyncEngine.merge(
                        localLists = db.lists(includeDeleted = true),
                        localTasks = db.tasks(includeDeleted = true),
                        localHabits = db.habits(includeDeleted = true),
                        localHabitLogs = db.habitLogs(includeDeleted = true),
                        remoteTasks = remoteTasks,
                        remoteHabits = remoteHabits,
                        remoteHabitLogs = remoteLogs,
                        pushAllLocal = true,
                    )
                    if (plan.hasLocalChanges) {
                        db.applyAll(
                            plan.listsToSaveLocally,
                            plan.tasksToSaveLocally,
                            emptyList(),
                            plan.habitsToSaveLocally,
                            plan.habitLogsToSaveLocally,
                        )
                        repo.refreshSurfaces(db)
                    }
                    recordAllCurrentStamps(db)
                    plan
                }, { plan ->
                    initialSyncComplete = true
                    if (plan.hasLocalChanges) notifyDataChanged()
                    if (!plan.hasRemotePushes) {
                        fullSyncInFlight.set(false)
                        if (allFromCache && !isOnline()) updateState(SyncState.OFFLINE) else markSynced()
                        onDone(plan.hasLocalChanges, true)
                    } else {
                        commitPushes(fs, account.uid, plan.tasksToPush, plan.habitsToPush, plan.habitLogsToPush) { pushOk, errMsg ->
                            fullSyncInFlight.set(false)
                            if (pushOk) {
                                if (allFromCache && !isOnline()) updateState(SyncState.OFFLINE) else markSynced()
                            } else if (!isOnline()) {
                                updateState(SyncState.OFFLINE)
                            } else {
                                updateState(SyncState.ERROR, errMsg)
                            }
                            onDone(plan.hasLocalChanges, pushOk)
                        }
                    }
                }, { err ->
                    fullSyncInFlight.set(false)
                    Log.w(TAG, "Local DB merge failed", err)
                    updateState(SyncState.ERROR, err.localizedMessage)
                    onDone(false, false)
                })
            }
    }

    /** Called by [TaskRepo] after any local CRUD mutation. Pushes changed documents immediately. */
    fun onLocalWrite() {
        if (!isSignedIn) return
        localWriteWatermark = System.currentTimeMillis()
        main.removeCallbacks(pushRunnable)
        main.postDelayed(pushRunnable, PUSH_DEBOUNCE_MS)
    }

    private fun pushLocalChangesNow() {
        val account = currentAccount ?: return
        val fs = firestoreOrNull() ?: return
        if (!initialSyncComplete) {
            if (isOnline()) syncNow()
            return
        }
        val repo = TaskRepo.get(app)
        repo.io({ db ->
            val lists = db.lists(includeDeleted = false)
            val listNameById = lists.associate { it.id to it.name }
            val habits = db.habits(includeDeleted = true)
            val habitById = habits.associateBy { it.id }

            val tasksToPush = mutableListOf<Pair<String, Map<String, Any?>>>()
            for (t in db.tasks(includeDeleted = true)) {
                val cat = t.listId?.let { listNameById[it] }.orEmpty()
                val stamp = SyncedStamp(CloudSyncEngine.effectiveUpdatedAt(t.updatedAt, t.createdAt, t.deletedAt), t.deletedAt > 0L, cat)
                val prev = pushedTasks[t.id]
                if (prev == null) {
                    if (t.deletedAt == 0L) {
                        tasksToPush.add(t.id to CloudSyncEngine.taskToFirestoreMap(t, listNameById))
                        pushedTasks[t.id] = stamp
                    }
                } else if (prev != stamp) {
                    tasksToPush.add(t.id to CloudSyncEngine.taskToFirestoreMap(t, listNameById))
                    pushedTasks[t.id] = stamp
                }
            }

            val habitsToPush = mutableListOf<Pair<String, Map<String, Any?>>>()
            for (h in habits) {
                val stamp = SyncedStamp(CloudSyncEngine.effectiveUpdatedAt(h.updatedAt, h.createdAt, h.deletedAt), h.deletedAt > 0L)
                val prev = pushedHabits[h.id]
                if (prev == null) {
                    if (h.deletedAt == 0L) {
                        habitsToPush.add(h.id to CloudSyncEngine.habitToFirestoreMap(h))
                        pushedHabits[h.id] = stamp
                    }
                } else if (prev != stamp) {
                    habitsToPush.add(h.id to CloudSyncEngine.habitToFirestoreMap(h))
                    pushedHabits[h.id] = stamp
                }
            }

            val logsToPush = mutableListOf<Pair<String, Map<String, Any?>>>()
            for (l in db.habitLogs(includeDeleted = true)) {
                val docId = CloudSyncEngine.habitLogDocId(l.habitId, l.epochDay)
                val stamp = SyncedStamp(CloudSyncEngine.effectiveUpdatedAt(l.updatedAt, 0L, l.deletedAt), l.deletedAt > 0L)
                val prev = pushedLogs[docId]
                if (prev == null) {
                    if (l.deletedAt == 0L) {
                        logsToPush.add(docId to CloudSyncEngine.habitLogToFirestoreMap(l, habitById[l.habitId]))
                        pushedLogs[docId] = stamp
                    }
                } else if (prev != stamp) {
                    logsToPush.add(docId to CloudSyncEngine.habitLogToFirestoreMap(l, habitById[l.habitId]))
                    pushedLogs[docId] = stamp
                }
            }
            Triple(tasksToPush, habitsToPush, logsToPush)
        }, { (tasksToPush, habitsToPush, logsToPush) ->
            if (tasksToPush.isEmpty() && habitsToPush.isEmpty() && logsToPush.isEmpty()) return@io
            if (isOnline()) updateState(SyncState.SYNCING) else updateState(SyncState.OFFLINE)
            commitPushes(fs, account.uid, tasksToPush, habitsToPush, logsToPush) { ok, err ->
                if (ok) {
                    if (isOnline()) markSynced() else updateState(SyncState.OFFLINE)
                } else if (!isOnline()) {
                    updateState(SyncState.OFFLINE)
                } else {
                    updateState(SyncState.ERROR, err)
                }
            }
        })
    }

    private fun recordAllCurrentStamps(db: TaskDb) {
        val listNames = db.lists(includeDeleted = false).associate { it.id to it.name }
        for (t in db.tasks(includeDeleted = true)) {
            val cat = t.listId?.let { listNames[it] }.orEmpty()
            pushedTasks[t.id] = SyncedStamp(CloudSyncEngine.effectiveUpdatedAt(t.updatedAt, t.createdAt, t.deletedAt), t.deletedAt > 0L, cat)
        }
        for (h in db.habits(includeDeleted = true)) {
            pushedHabits[h.id] = SyncedStamp(CloudSyncEngine.effectiveUpdatedAt(h.updatedAt, h.createdAt, h.deletedAt), h.deletedAt > 0L)
        }
        for (l in db.habitLogs(includeDeleted = true)) {
            val docId = CloudSyncEngine.habitLogDocId(l.habitId, l.epochDay)
            pushedLogs[docId] = SyncedStamp(CloudSyncEngine.effectiveUpdatedAt(l.updatedAt, 0L, l.deletedAt), l.deletedAt > 0L)
        }
    }

    private fun commitPushes(
        fs: FirebaseFirestore,
        uid: String,
        tasks: List<Pair<String, Map<String, Any?>>>,
        habits: List<Pair<String, Map<String, Any?>>>,
        logs: List<Pair<String, Map<String, Any?>>>,
        done: (ok: Boolean, errorMessage: String?) -> Unit,
    ) {
        val userDoc = fs.collection(CloudSyncEngine.COLLECTION_USERS).document(uid)
        val ops = buildList {
            tasks.forEach { (id, map) -> add(userDoc.collection(CloudSyncEngine.COLLECTION_TASKS).document(id) to map) }
            habits.forEach { (id, map) -> add(userDoc.collection(CloudSyncEngine.COLLECTION_HABITS).document(id) to map) }
            logs.forEach { (id, map) -> add(userDoc.collection(CloudSyncEngine.COLLECTION_HABIT_LOGS).document(id) to map) }
        }
        if (ops.isEmpty()) {
            done(true, null)
            return
        }
        val chunks = ops.chunked(MAX_BATCH_OPS)
        val futures = chunks.map { chunk ->
            val batch = fs.batch()
            for ((ref, data) in chunk) {
                batch.set(ref, data, SetOptions.merge())
            }
            batch.commit()
        }
        Tasks.whenAllComplete(futures).addOnCompleteListener {
            val firstError = futures.firstOrNull { !it.isSuccessful }?.exception
            if (firstError == null) {
                done(true, null)
            } else {
                Log.w(TAG, "Batch push failed", firstError)
                done(false, firstError.localizedMessage)
            }
        }
    }

    private fun markSynced() {
        prefs.edit().putLong(KEY_LAST_SYNC_AT, System.currentTimeMillis()).apply()
        updateState(SyncState.SYNCED, null)
    }

    private fun normalizeFirestoreMap(raw: Map<String, Any?>): Map<String, Any?> {
        if (raw.isEmpty()) return raw
        val out = HashMap<String, Any?>(raw.size)
        for ((k, v) in raw) {
            out[k] = when (v) {
                is Timestamp -> v.toDate().time
                else -> v
            }
        }
        return out
    }
}
