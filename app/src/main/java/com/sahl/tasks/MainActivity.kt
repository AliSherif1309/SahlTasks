package com.sahl.tasks

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.view.inputmethod.InputMethodManager
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DecimalStyle
import java.time.format.FormatStyle
import java.util.Locale

/**
 * Main task list screen: slide-in navigation drawer (smart views + custom lists), live search,
 * sort sheet, fast bottom quick-add bar with list/due/priority chips, 1-tap complete with undo
 * banner, Trash restore/empty, and automatic onResume folder sync.
 */
class MainActivity : SahlActivity() {
    companion object {
        const val ACTION_OPEN_TODAY = "com.sahl.tasks.OPEN_TODAY"
        const val EXTRA_QUICK_ADD = "com.sahl.tasks.extra.QUICK_ADD"
        private const val K_QUICK_TIME = "quick_time"
        private const val K_QUICK_REMINDER = "quick_reminder"
        private const val K_QUICK_REPEAT = "quick_repeat"
        private const val K_QUICK_PRAYER = "quick_prayer"
        private const val K_VIEW = "view"
        private const val K_LIST = "list_id"
        private const val K_SORT = "sort"
        private const val K_SEARCH_OPEN = "search_open"
        private const val K_SEARCH_QUERY = "search_query"
        private const val K_DRAWER = "drawer_open"
        private const val K_QUICK_TEXT = "quick_text"
        private const val K_QUICK_DUE = "quick_due"
        private const val K_QUICK_PRIO = "quick_prio"
        private const val K_QUICK_LIST = "quick_list"
    }

    private lateinit var habitsView: HabitsView
    private var habitsActive = false
    private lateinit var switchTab: (Boolean) -> Unit
    private lateinit var repo: TaskRepo
    private lateinit var sync: FolderSyncManager
    private lateinit var back: SahlBack

    // View state (persisted across rotation)
    private var currentView = SmartView.INBOX
    private var currentListId: String? = null
    private var sortMode = SortMode.DUE
    private var searchOpen = false
    private var searchQuery = ""
    private var drawerOpen = false
    private var quickDueDay: Long? = null
    private var quickPriority = 0
    private var quickTime: Int? = null
    private var quickReminder = -1
    private var quickRepeat = ""
    private var quickPrayer = ""
    private var quickListId: String? = null

    // Loaded data
    private var allLists: List<TaskList> = emptyList()
    private var allTasks: List<Task> = emptyList()
    private var visibleTasks: List<Task> = emptyList()
    private var progressMap: Map<String, Pair<Int, Int>> = emptyMap()

    // UI references
    private lateinit var titleView: TextView
    private lateinit var countBadge: TextView
    private lateinit var syncBtn: ImageView
    private lateinit var emptyTrashBtn: ImageView
    private lateinit var searchBar: LinearLayout
    private lateinit var searchInput: EditText
    private lateinit var listView: ListView
    private lateinit var emptyBox: LinearLayout
    private lateinit var emptySub: TextView
    private lateinit var quickBar: LinearLayout
    private lateinit var quickInput: EditText
    private lateinit var quickChipsRow: LinearLayout
    private lateinit var bannerBox: LinearLayout
    private lateinit var bannerMsg: TextView
    private lateinit var bannerAction: TextView
    private lateinit var banner: SahlUi.Banner
    private lateinit var drawerScrim: View
    private lateinit var drawerPanel: LinearLayout
    private lateinit var drawerContent: LinearLayout

    private lateinit var updates: AppUpdates
    private lateinit var adapter: TaskAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Updater.clean(this)
        updates = AppUpdates(this)
        repo = TaskRepo.get(this)
        sync = FolderSyncManager.get(this)

        if (savedInstanceState != null) {
            currentView = runCatching { SmartView.valueOf(savedInstanceState.getString(K_VIEW, SmartView.INBOX.name)) }.getOrDefault(SmartView.INBOX)
            currentListId = savedInstanceState.getString(K_LIST)
            sortMode = runCatching { SortMode.valueOf(savedInstanceState.getString(K_SORT, SortMode.DUE.name)) }.getOrDefault(SortMode.DUE)
            searchOpen = savedInstanceState.getBoolean(K_SEARCH_OPEN, false)
            searchQuery = savedInstanceState.getString(K_SEARCH_QUERY, "")
            drawerOpen = savedInstanceState.getBoolean(K_DRAWER, false)
            quickDueDay = if (savedInstanceState.containsKey(K_QUICK_DUE)) savedInstanceState.getLong(K_QUICK_DUE) else null
            quickPriority = savedInstanceState.getInt(K_QUICK_PRIO, 0)
            quickListId = savedInstanceState.getString(K_QUICK_LIST)
            quickTime = savedInstanceState.getInt(K_QUICK_TIME, -1).takeIf { it >= 0 }
            quickReminder = savedInstanceState.getInt(K_QUICK_REMINDER, -1)
            quickRepeat = savedInstanceState.getString(K_QUICK_REPEAT, "")
            quickPrayer = savedInstanceState.getString(K_QUICK_PRAYER, "")
        }

        val root = FrameLayout(this).apply { setBackgroundColor(p.bg) }
        val mainCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // ---- Top bar ----
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(6))
        }
        topBar.addView(SahlUi.iconButton(this, R.drawable.ic_menu, getString(R.string.menu), p) { setDrawer(true) })
        titleView = SahlUi.label(this, "", p, 20f, bold = true).apply {
            isSingleLine = true; ellipsize = TextUtils.TruncateAt.END
        }
        topBar.addView(titleView, SahlUi.lp(0, WRAP_CONTENT, 1f, start = dp(6), end = dp(6)))
        countBadge = SahlUi.label(this, "", p, 12.5f, bold = true, color = p.green).apply {
            setPadding(dp(10), dp(3), dp(10), dp(3))
            background = SahlUi.shape(p.greenSoft, dp(12))
            visibility = View.GONE
        }
        topBar.addView(countBadge, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(4)))
        emptyTrashBtn = SahlUi.iconButton(this, R.drawable.ic_delete, getString(R.string.empty_trash), p, p.red) { confirmEmptyTrash() }
            .apply { visibility = View.GONE }
        topBar.addView(emptyTrashBtn)
        syncBtn = SahlUi.iconButton(this, R.drawable.ic_sync, getString(R.string.sync_now), p, p.green) { triggerSync(manual = true) }
            .apply { visibility = View.GONE }
        topBar.addView(syncBtn)
        topBar.addView(SahlUi.iconButton(this, R.drawable.ic_search, getString(R.string.search), p) { toggleSearch(!searchOpen) })
        topBar.addView(SahlUi.iconButton(this, R.drawable.ic_sort, getString(R.string.sort), p) { showSortSheet() })
        topBar.addView(SahlUi.iconButton(this, R.drawable.ic_settings, getString(R.string.settings), p) {
            startActivity(Intent(this, SettingsActivity::class.java))
        })
        mainCol.addView(topBar, SahlUi.lp())

        // ---- Live search bar ----
        searchBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(2), dp(14), dp(8))
            visibility = if (searchOpen) View.VISIBLE else View.GONE
        }
        searchInput = SahlUi.field(this, getString(R.string.search_hint), p).apply {
            setText(searchQuery)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { searchQuery = s?.toString() ?: ""; renderList() }
            })
        }
        searchBar.addView(searchInput, SahlUi.lp(0, WRAP_CONTENT, 1f))
        searchBar.addView(SahlUi.iconButton(this, R.drawable.ic_close, getString(R.string.close), p, p.muted) { toggleSearch(false) },
            SahlUi.lp(dp(44), dp(44), start = dp(4)))
        mainCol.addView(searchBar, SahlUi.lp())

        // ---- Task list + empty state ----
        val listWrap = FrameLayout(this)
        adapter = TaskAdapter()
        listView = ListView(this).apply {
            divider = null
            dividerHeight = 0
            clipToPadding = false
            setPadding(dp(14), dp(4), dp(14), dp(12))
            selector = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            adapter = this@MainActivity.adapter
        }
        listWrap.addView(listView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        emptyBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(32), dp(32), dp(32), dp(32))
            visibility = View.GONE
        }
        emptyBox.addView(SahlUi.icon(this, R.drawable.ic_done_all, p.green, 44))
        emptyBox.addView(SahlUi.label(this, getString(R.string.empty_view_title), p, 18f, bold = true).apply {
            gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
        }, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, top = dp(12)))
        emptySub = SahlUi.label(this, getString(R.string.empty_view_sub), p, 14f, color = p.muted).apply {
            gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
        }
        emptyBox.addView(emptySub, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, top = dp(4)))
        listWrap.addView(emptyBox, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        // ---- Undo / status banner ----
        bannerBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(12), dp(12))
            background = SahlUi.shape(if (p.dark) 0xFF22302B.toInt() else SahlUi.EMERALD_DEEP, dp(16))
            elevation = dp(4).toFloat()
            visibility = View.GONE
        }
        bannerMsg = SahlUi.label(this, "", p, 14f, color = Color.WHITE)
        bannerBox.addView(bannerMsg, SahlUi.lp(0, WRAP_CONTENT, 1f))
        bannerAction = SahlUi.label(this, "", p, 14f, bold = true, color = SahlUi.GOLD).apply {
            setPadding(dp(12), dp(6), dp(8), dp(6))
            isClickable = true; isFocusable = true
        }
        bannerBox.addView(bannerAction, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT))
        banner = SahlUi.Banner(bannerBox)
        listWrap.addView(bannerBox, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(dp(14), 0, dp(14), dp(10))
        })
        mainCol.addView(listWrap, SahlUi.lp(MATCH_PARENT, 0, 1f))

        // ---- Quick-add bottom bar ----
        quickBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = SahlUi.shape(p.surface, dp(22), dp(1), p.ring)
        }
        val chipsScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        quickChipsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        chipsScroll.addView(quickChipsRow)
        quickBar.addView(chipsScroll, SahlUi.lp(bottom = dp(8)))

        val inputRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        quickInput = SahlUi.field(this, getString(R.string.quick_add_hint), p).apply {
            imeOptions = EditorInfo.IME_ACTION_DONE
            if (savedInstanceState != null) setText(savedInstanceState.getString(K_QUICK_TEXT, ""))
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE) { submitQuickAdd(); true } else false
            }
        }
        inputRow.addView(quickInput, SahlUi.lp(0, WRAP_CONTENT, 1f, end = dp(8)))
        val addBtn = FrameLayout(this).apply {
            background = SahlUi.ripple(SahlUi.oval(p.primaryFill), Color.WHITE, dp(23))
            isClickable = true; isFocusable = true
            contentDescription = getString(R.string.add_task)
            setOnClickListener { submitQuickAdd() }
            addView(SahlUi.icon(this@MainActivity, R.drawable.ic_add, Color.WHITE, 24),
                FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
        }
        inputRow.addView(addBtn, SahlUi.lp(dp(46), dp(46)))
        quickBar.addView(inputRow, SahlUi.lp())
        mainCol.addView(quickBar, SahlUi.lp(start = dp(10), end = dp(10), bottom = dp(8)))

        habitsActive = savedInstanceState?.getBoolean("habits_active") ?: false
        habitsView = HabitsView(this, repo.db) { sync.scheduleExport() }
        habitsView.selectedEpochDay = savedInstanceState?.getLong("habit_day", Fmt.today()) ?: Fmt.today()
        habitsView.showArchived = savedInstanceState?.getBoolean("habit_archived") ?: false
        val screens = FrameLayout(this)
        screens.addView(mainCol, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        screens.addView(habitsView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        val shell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val tabs = LinearLayout(this).apply {
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = SahlUi.shape(p.surfaceAlt, dp(26), dp(1), p.ring)
        }
        val habitFab = SahlUi.iconButton(this, R.drawable.ic_add, getString(R.string.habit_create), p, Color.WHITE) {
            habitsView.createHabit()
        }.apply {
            background = SahlUi.ripple(SahlUi.oval(SahlUi.EMERALD), Color.WHITE, dp(28))
            elevation = dp(6).toFloat()
        }
        screens.addView(habitFab, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.BOTTOM or Gravity.END).apply {
            marginEnd = dp(20); bottomMargin = dp(20)
        })
        fun selectTab(habits: Boolean) {
            habitsActive = habits
            mainCol.visibility = if (habits) View.GONE else View.VISIBLE
            habitsView.visibility = if (habits) View.VISIBLE else View.GONE
            tabs.removeAllViews()
            habitFab.visibility = if (habits) View.VISIBLE else View.GONE
            listOf(false to R.string.habit_tasks, true to R.string.habit_tab).forEach { (value, title) ->
                tabs.addView(SahlUi.label(this, getString(title), p, 15f, true,
                    if (habits == value) Color.WHITE else p.muted).apply {
                    gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
                    minimumHeight = dp(44)
                    background = SahlUi.ripple(SahlUi.shape(if (habits == value) SahlUi.EMERALD else Color.TRANSPARENT, dp(22)), p.green, dp(22))
                    isSelected = habits == value; isClickable = true; isFocusable = true
                    setOnClickListener { selectTab(value) }
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            }
            SahlUi.applyFont(tabs)
            if (habits) habitsView.reload()
        }
        shell.addView(tabs, SahlUi.lp(start = dp(16), end = dp(16), top = dp(12), bottom = dp(8)))
        shell.addView(screens, SahlUi.lp(MATCH_PARENT, 0, 1f))
        root.addView(shell, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        switchTab = ::selectTab
        selectTab(habitsActive)

        // ---- Slide-in navigation drawer overlay ----
        drawerScrim = View(this).apply {
            setBackgroundColor(0x88000000.toInt())
            visibility = View.GONE
            setOnClickListener { setDrawer(false) }
        }
        root.addView(drawerScrim, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        val drawerWidth = minOf((resources.displayMetrics.widthPixels * 0.82f).toInt(), dp(310))
        drawerPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.surface)
            elevation = dp(12).toFloat()
            visibility = View.GONE
            isClickable = true
        }
        val drawerHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(18), dp(12), dp(14))
            setBackgroundColor(if (p.dark) SahlUi.EMERALD_DEEP else SahlUi.EMERALD)
        }
        val headerText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        headerText.addView(SahlUi.label(this, getString(R.string.app_name), p, 20f, bold = true, color = Color.WHITE))
        drawerHeader.addView(headerText, SahlUi.lp(0, WRAP_CONTENT, 1f))
        drawerHeader.addView(SahlUi.iconButton(this, R.drawable.ic_close, getString(R.string.close), p, Color.WHITE) { setDrawer(false) })
        drawerPanel.addView(drawerHeader, SahlUi.lp())

        drawerContent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(10), dp(10), dp(24)) }
        drawerPanel.addView(ScrollView(this).apply { addView(drawerContent) }, SahlUi.lp(MATCH_PARENT, 0, 1f))
        root.addView(drawerPanel, FrameLayout.LayoutParams(drawerWidth, MATCH_PARENT, Gravity.START))

        // Predictive back handles closing drawer or search first
        back = SahlBack(this) { handleBack() }
        setRoot(root)
        if (drawerOpen) setDrawer(true)
        renderQuickChips()
        updateBackState()
        handleLaunchIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent)
    }

    private fun handleLaunchIntent(intent: Intent?) {
        if (intent?.action == ACTION_OPEN_TODAY) {
            intent.action = null
            if (habitsActive) switchTab(false)
            setDrawer(false)
            toggleSearch(false)
            selectView(SmartView.TODAY, null)
            return
        }
        if (intent?.getBooleanExtra(EXTRA_QUICK_ADD, false) != true) return
        intent.removeExtra(EXTRA_QUICK_ADD)
        setDrawer(false)
        toggleSearch(false)
        selectView(SmartView.TODAY, null)
        quickInput.requestFocus()
        quickInput.post { getSystemService(InputMethodManager::class.java).showSoftInput(quickInput, InputMethodManager.SHOW_IMPLICIT) }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == NotificationHelper.PERMISSION_REQUEST) TaskScheduler.requestRefresh(this)
    }

    override fun onPause() {
        updates.onPause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        updates.onResume()
        if (habitsActive) habitsView.reload()
        updates.check(false)
        syncBtn.visibility = if (sync.isConnected) View.VISIBLE else View.GONE
        reload()
        TaskScheduler.requestRefresh(this)
        if (sync.isConnected) triggerSync(manual = false)
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putBoolean("habits_active", habitsActive)
        out.putBoolean("habit_archived", habitsView.showArchived)
        out.putLong("habit_day", habitsView.selectedEpochDay)
        out.putString(K_VIEW, currentView.name)
        currentListId?.let { out.putString(K_LIST, it) }
        out.putString(K_SORT, sortMode.name)
        out.putBoolean(K_SEARCH_OPEN, searchOpen)
        out.putString(K_SEARCH_QUERY, searchQuery)
        out.putBoolean(K_DRAWER, drawerOpen)
        out.putString(K_QUICK_TEXT, quickInput.text?.toString() ?: "")
        quickDueDay?.let { out.putLong(K_QUICK_DUE, it) }
        out.putInt(K_QUICK_PRIO, quickPriority)
        quickTime?.let { out.putInt(K_QUICK_TIME, it) }
        out.putInt(K_QUICK_REMINDER, quickReminder)
        out.putString(K_QUICK_REPEAT, quickRepeat)
        out.putString(K_QUICK_PRAYER, quickPrayer)
        quickListId?.let { out.putString(K_QUICK_LIST, it) }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!handleBack()) {
            @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    private fun handleBack(): Boolean {
        if (drawerOpen) { setDrawer(false); return true }
        if (searchOpen) { toggleSearch(false); return true }
        return false
    }

    private fun updateBackState() { back.setEnabled(drawerOpen || searchOpen) }

    // ------------------------------------------------------------------ data loading & sync

    private fun reload() {
        repo.io({ db -> Triple(db.lists(), db.tasks(), db.progress()) }, { (lists, tasks, prog) ->
            allLists = lists
            allTasks = tasks
            progressMap = prog
            if (currentView == SmartView.LIST && allLists.none { it.id == currentListId }) {
                currentView = SmartView.INBOX; currentListId = null
            }
            if (quickListId != null && allLists.none { it.id == quickListId }) quickListId = null
            renderHeader()
            renderList()
            renderQuickChips()
            if (drawerOpen) renderDrawer()
        })
    }

    private fun triggerSync(manual: Boolean) {
        sync.syncNow { changed, ok ->
            if (changed) reload()
            if (manual) {
                val msg = when {
                    !ok -> getString(R.string.sync_failed)
                    changed -> getString(R.string.sync_done_updated)
                    else -> getString(R.string.sync_done_ok)
                }
                showBanner(msg)
            }
        }
    }

    // ------------------------------------------------------------------ rendering

    private fun viewTitle(): String = when (currentView) {
        SmartView.INBOX -> getString(R.string.view_inbox)
        SmartView.TODAY -> getString(R.string.view_today)
        SmartView.NEXT7 -> getString(R.string.view_next7)
        SmartView.ALL -> getString(R.string.view_all)
        SmartView.COMPLETED -> getString(R.string.view_completed)
        SmartView.TRASH -> getString(R.string.view_trash)
        SmartView.LIST -> allLists.firstOrNull { it.id == currentListId }?.name ?: getString(R.string.view_inbox)
    }

    private fun renderHeader() {
        titleView.text = viewTitle()
        val inTrash = currentView == SmartView.TRASH
        val inCompleted = currentView == SmartView.COMPLETED
        emptyTrashBtn.visibility = if (inTrash && allTasks.any { it.trashedAt > 0 }) View.VISIBLE else View.GONE
        quickBar.visibility = if (inTrash || inCompleted) View.GONE else View.VISIBLE
    }

    private fun renderList() {
        val today = Fmt.today()
        val filtered = allTasks.filter { TaskRules.isVisibleIn(it, currentView, currentListId, today) && TaskRules.matches(it, searchQuery) }
        visibleTasks = TaskRules.sort(filtered, sortMode, currentView)
        adapter.notifyDataSetChanged()
        countBadge.text = visibleTasks.size.toString()
        countBadge.visibility = if (visibleTasks.isNotEmpty()) View.VISIBLE else View.GONE
        emptyBox.visibility = if (visibleTasks.isEmpty()) View.VISIBLE else View.GONE
        emptySub.text = when {
            searchQuery.isNotBlank() -> getString(R.string.empty_search_sub)
            currentView == SmartView.TRASH -> getString(R.string.empty_trash_sub)
            currentView == SmartView.COMPLETED -> getString(R.string.empty_completed_sub)
            else -> getString(R.string.empty_view_sub)
        }
        SahlUi.applyFont(titleView)
    }

    private fun setDrawer(open: Boolean) {
        drawerOpen = open
        drawerScrim.visibility = if (open) View.VISIBLE else View.GONE
        drawerPanel.visibility = if (open) View.VISIBLE else View.GONE
        if (open) renderDrawer()
        updateBackState()
    }

    private fun toggleSearch(open: Boolean) {
        searchOpen = open
        searchBar.visibility = if (open) View.VISIBLE else View.GONE
        if (!open) { searchQuery = ""; searchInput.setText(""); renderList() }
        else searchInput.requestFocus()
        updateBackState()
    }

    private fun renderDrawer() {
        drawerContent.removeAllViews()
        val today = Fmt.today()
        fun count(v: SmartView, lid: String? = null) = allTasks.count { TaskRules.isVisibleIn(it, v, lid, today) }
        fun addSmart(v: SmartView, labelRes: Int, iconRes: Int, tint: Int? = null) {
            val n = count(v)
            val sel = currentView == v
            drawerContent.addView(SahlUi.sheetRow(this, p, getString(labelRes), iconRes,
                trailing = if (n > 0) n.toString() else null, selected = sel, iconTint = tint) {
                selectView(v, null)
            })
        }
        addSmart(SmartView.INBOX, R.string.view_inbox, R.drawable.ic_inbox)
        addSmart(SmartView.TODAY, R.string.view_today, R.drawable.ic_today, p.gold)
        addSmart(SmartView.NEXT7, R.string.view_next7, R.drawable.ic_week)
        addSmart(SmartView.ALL, R.string.view_all, R.drawable.ic_list)
        addSmart(SmartView.COMPLETED, R.string.view_completed, R.drawable.ic_done_all)
        addSmart(SmartView.TRASH, R.string.view_trash, R.drawable.ic_delete)

        // Divider + Lists header
        drawerContent.addView(View(this).apply { setBackgroundColor(p.ring) }, SahlUi.lp(MATCH_PARENT, dp(1), top = dp(10), bottom = dp(10)))
        val listHeader = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), 0, dp(4), dp(4)) }
        listHeader.addView(SahlUi.label(this, getString(R.string.section_lists), p, 13f, bold = true, color = p.muted), SahlUi.lp(0, WRAP_CONTENT, 1f))
        listHeader.addView(SahlUi.iconButton(this, R.drawable.ic_add, getString(R.string.new_list), p, p.green) { showListEditor(null) })
        drawerContent.addView(listHeader, SahlUi.lp())

        for (l in allLists) {
            val sel = currentView == SmartView.LIST && currentListId == l.id
            val n = count(SmartView.LIST, l.id)
            val color = SahlUi.parseColor(l.colorHex, p.green)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(48)
                setPadding(dp(10), dp(4), dp(4), dp(4))
                background = SahlUi.ripple(if (sel) SahlUi.shape(p.greenSoft, dp(14)) else null, p.green, dp(14))
                isClickable = true; isFocusable = true
                setOnClickListener { selectView(SmartView.LIST, l.id) }
            }
            row.addView(View(this).apply { background = SahlUi.oval(color) }, SahlUi.lp(dp(12), dp(12), start = dp(4), end = dp(14)))
            row.addView(SahlUi.label(this, l.name, p, 15f, bold = sel), SahlUi.lp(0, WRAP_CONTENT, 1f))
            if (n > 0) row.addView(SahlUi.label(this, n.toString(), p, 13f, color = p.muted), SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(2)))
            row.addView(SahlUi.iconButton(this, R.drawable.ic_more, getString(R.string.more), p, p.muted) { showListActions(l) })
            drawerContent.addView(row, SahlUi.lp())
        }
        SahlUi.applyFont(drawerContent)
    }

    private fun selectView(v: SmartView, listId: String?) {
        currentView = v
        currentListId = listId
        // Pre-populate quick add defaults to match the active view
        quickListId = if (v == SmartView.LIST) listId else null
        quickDueDay = if (v == SmartView.TODAY) Fmt.today() else null
        setDrawer(false)
        renderHeader()
        renderList()
        renderQuickChips()
    }

    // ------------------------------------------------------------------ quick add

    private fun renderQuickChips() {
        quickChipsRow.removeAllViews()
        val listName = allLists.firstOrNull { it.id == quickListId }?.name ?: getString(R.string.view_inbox)
        val listTint = allLists.firstOrNull { it.id == quickListId }?.let { SahlUi.parseColor(it.colorHex, p.green) }
        quickChipsRow.addView(SahlUi.chip(this, listName, R.drawable.ic_inbox, p, quickListId != null, listTint) { pickQuickList() },
            SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(8)))

        val dueLabel = quickDueDay?.let { Fmt.date(this, it) } ?: getString(R.string.choose_date)
        quickChipsRow.addView(SahlUi.chip(this, dueLabel, R.drawable.ic_calendar, p, quickDueDay != null) { pickQuickDue() },
            SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(8)))

        val prioLabel = priorityLabel(quickPriority)
        val prioTint = if (quickPriority > 0) p.priorityColor(quickPriority) else null
        quickChipsRow.addView(SahlUi.chip(this, if (quickPriority > 0) prioLabel else getString(R.string.choose_priority),
            R.drawable.ic_flag, p, quickPriority > 0, prioTint) { pickQuickPriority() })
        val timeLabel = quickTime?.let { Fmt.time(this, it) } ?: getString(R.string.no_time)
        quickChipsRow.addView(SahlUi.chip(this, timeLabel, R.drawable.ic_time, p, quickTime != null) {
            val time = quickTime ?: 9 * 60
            TimePickerDialog(this, { _, hour, minute ->
                quickTime = hour * 60 + minute
                quickDueDay = quickDueDay ?: Fmt.today()
                renderQuickChips()
            }, time / 60, time % 60, android.text.format.DateFormat.is24HourFormat(this)).show()
        }, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(8)))
        TaskSchedulePicker.addChips(this, quickChipsRow,
            Task("", title = "", dueDateEpochDay = quickDueDay, dueTimeMin = quickTime,
                reminderOffsetMin = quickReminder, recurrenceRule = quickRepeat, prayerAnchor = quickPrayer)
        ) {
            quickDueDay = it.dueDateEpochDay
            quickTime = it.dueTimeMin
            quickReminder = it.reminderOffsetMin
            quickRepeat = it.recurrenceRule
            quickPrayer = it.prayerAnchor
            renderQuickChips()
        }
        SahlUi.applyFont(quickChipsRow)
    }

    private fun submitQuickAdd() {
        val text = quickInput.text?.toString()?.trim() ?: ""
        if (text.isEmpty()) return
        val now = repo.stamp()
        val listId = quickListId ?: if (currentView == SmartView.LIST) currentListId else null
        val due = quickDueDay ?: if (currentView == SmartView.TODAY) Fmt.today() else null
        val order = (allTasks.maxOfOrNull { it.sortOrder } ?: 0L) + 1L
        val task = Task(
            id = Ids.uuid(), listId = listId, title = text, dueDateEpochDay = due,
            priority = quickPriority, sortOrder = order, createdAt = now, updatedAt = now,
            dueTimeMin = quickTime.takeIf { due != null }, reminderOffsetMin = quickReminder,
            recurrenceRule = quickRepeat, prayerAnchor = quickPrayer,
        )
        quickInput.setText("")
        quickTime = null
        quickReminder = -1
        quickRepeat = ""
        quickPrayer = ""
        renderQuickChips()
        repo.saveTask(task) { reload() }
    }

    private fun pickQuickList() {
        val opts = buildList {
            add(SahlUi.Option(getString(R.string.view_inbox), R.drawable.ic_inbox, quickListId == null) { quickListId = null; renderQuickChips() })
            allLists.forEach { l ->
                add(SahlUi.Option(l.name, R.drawable.ic_list, quickListId == l.id, SahlUi.parseColor(l.colorHex, p.green)) {
                    quickListId = l.id; renderQuickChips()
                })
            }
        }
        SahlUi.optionsSheet(this, getString(R.string.choose_list), opts)
    }

    private fun pickQuickDue() {
        val today = Fmt.today()
        SahlUi.optionsSheet(this, getString(R.string.choose_date), listOf(
            SahlUi.Option(getString(R.string.today), R.drawable.ic_today, quickDueDay == today, p.gold) { quickDueDay = today; renderQuickChips() },
            SahlUi.Option(getString(R.string.tomorrow), R.drawable.ic_calendar, quickDueDay == today + 1) { quickDueDay = today + 1; renderQuickChips() },
            SahlUi.Option(getString(R.string.next_week), R.drawable.ic_week, quickDueDay == today + 7) { quickDueDay = today + 7; renderQuickChips() },
            SahlUi.Option(getString(R.string.pick_date), R.drawable.ic_calendar, false) {
                val base = LocalDate.ofEpochDay(quickDueDay ?: today)
                DatePickerDialog(this, { _, y, m, d ->
                    quickDueDay = LocalDate.of(y, m + 1, d).toEpochDay(); renderQuickChips()
                }, base.year, base.monthValue - 1, base.dayOfMonth).show()
            },
            SahlUi.Option(getString(R.string.no_date), R.drawable.ic_close, quickDueDay == null) { quickDueDay = null; renderQuickChips() },
        ))
    }

    private fun pickQuickPriority() {
        SahlUi.optionsSheet(this, getString(R.string.choose_priority), (3 downTo 0).map { pr ->
            SahlUi.Option(priorityLabel(pr), R.drawable.ic_flag, quickPriority == pr, p.priorityColor(pr)) {
                quickPriority = pr; renderQuickChips()
            }
        })
    }

    private fun priorityLabel(pr: Int) = when (pr) {
        3 -> getString(R.string.priority_high)
        2 -> getString(R.string.priority_medium)
        1 -> getString(R.string.priority_low)
        else -> getString(R.string.priority_none)
    }

    // ------------------------------------------------------------------ sort, lists & task actions

    private fun showSortSheet() {
        SahlUi.optionsSheet(this, getString(R.string.sort), listOf(
            SahlUi.Option(getString(R.string.sort_due), R.drawable.ic_calendar, sortMode == SortMode.DUE) { sortMode = SortMode.DUE; renderList() },
            SahlUi.Option(getString(R.string.sort_priority), R.drawable.ic_flag, sortMode == SortMode.PRIORITY) { sortMode = SortMode.PRIORITY; renderList() },
            SahlUi.Option(getString(R.string.sort_manual), R.drawable.ic_sort, sortMode == SortMode.MANUAL) { sortMode = SortMode.MANUAL; renderList() },
        ))
    }

    private fun showListActions(l: TaskList) {
        SahlUi.optionsSheet(this, l.name, listOf(
            SahlUi.Option(getString(R.string.edit_list), R.drawable.ic_edit) { showListEditor(l) },
            SahlUi.Option(getString(R.string.delete_list), R.drawable.ic_delete, tint = p.red) {
                SahlUi.confirm(this, getString(R.string.delete_list), getString(R.string.delete_list_msg, l.name),
                    getString(R.string.delete), danger = true) {
                    repo.deleteList(l.id) { reload() }
                }
            },
        ))
    }

    private fun showListEditor(existing: TaskList?) {
        var chosenColor = existing?.colorHex ?: DEFAULT_LIST_COLOR
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val nameField = SahlUi.field(this, getString(R.string.list_name_hint), p).apply { setText(existing?.name ?: "") }
        box.addView(nameField, SahlUi.lp(bottom = dp(14)))
        box.addView(SahlUi.label(this, getString(R.string.list_color), p, 13f, bold = true, color = p.muted), SahlUi.lp(bottom = dp(8)))
        val swatchRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val swatches = ArrayList<Pair<String, FrameLayout>>()
        fun refreshSwatches() {
            swatches.forEach { (hex, view) ->
                val sel = hex.equals(chosenColor, true)
                view.background = SahlUi.oval(SahlUi.parseColor(hex), if (sel) dp(3) else 0, if (sel) p.ink else Color.TRANSPARENT)
                view.removeAllViews()
                if (sel) view.addView(SahlUi.icon(this, R.drawable.ic_check, Color.WHITE, 18), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
            }
        }
        LIST_COLORS.forEach { hex ->
            val dot = FrameLayout(this).apply {
                isClickable = true; isFocusable = true
                setOnClickListener { chosenColor = hex; refreshSwatches() }
            }
            swatches += hex to dot
            swatchRow.addView(dot, SahlUi.lp(dp(32), dp(32), end = dp(8)))
        }
        refreshSwatches()
        box.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(swatchRow) }, SahlUi.lp())

        SahlUi.dialog(this, getString(if (existing == null) R.string.new_list else R.string.edit_list), content = box, actions = listOf(
            SahlUi.Action(getString(R.string.cancel)),
            SahlUi.Action(getString(R.string.save), primary = true) {
                val n = nameField.text?.toString()?.trim() ?: ""
                if (n.isEmpty()) return@Action
                val list = existing?.copy(name = n, colorHex = chosenColor) ?: TaskList(
                    id = Ids.uuid(), name = n, colorHex = chosenColor,
                    sortOrder = (allLists.maxOfOrNull { it.sortOrder } ?: 0L) + 1L,
                )
                repo.saveList(list) { reload() }
            },
        ))
    }

    private fun confirmEmptyTrash() {
        SahlUi.confirm(this, getString(R.string.empty_trash), getString(R.string.empty_trash_msg),
            getString(R.string.empty_trash), danger = true) {
            repo.emptyTrash { reload() }
        }
    }

    private fun toggleComplete(t: Task) {
        val next = !t.isCompleted
        if (next && t.recurrenceRule.isNotEmpty()) {
            repo.completeRecurring(t) { successor, stamp ->
                reload()
                val day = successor?.dueDateEpochDay
                if (day != null) {
                    val locale = resources.configuration.locales[0] ?: Locale.getDefault()
                    val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
                        .withDecimalStyle(DecimalStyle.of(locale))
                        .format(LocalDate.ofEpochDay(day))
                    showBanner(getString(R.string.next_occurrence, date), getString(R.string.undo)) {
                        repo.undoRecurring(t.id, stamp) { undone ->
                            reload()
                            if (!undone) showBanner(getString(R.string.undo_unavailable))
                        }
                    }
                } else showBanner(getString(R.string.task_completed_msg))
            }
            return
        }
        repo.setCompleted(t, next) {
            reload()
            val message = getString(if (next) R.string.task_completed_msg else R.string.task_reopened_msg)
            if (t.recurrenceRule.isNotEmpty()) showBanner(message)
            else showBanner(message, getString(R.string.undo)) { repo.setCompleted(t, !next) { reload() } }
        }
    }

    private fun showTaskMenu(t: Task) {
        if (t.trashedAt > 0) {
            SahlUi.optionsSheet(this, t.title, listOf(
                SahlUi.Option(getString(R.string.restore), R.drawable.ic_restore, tint = p.green) {
                    repo.restoreTask(t.id) { reload(); showBanner(getString(R.string.task_restored_msg)) }
                },
                SahlUi.Option(getString(R.string.delete_forever), R.drawable.ic_delete, tint = p.red) {
                    SahlUi.confirm(this, getString(R.string.delete_forever), getString(R.string.delete_forever_msg),
                        getString(R.string.delete), danger = true) { repo.deleteForever(t.id) { reload() } }
                },
            ))
            return
        }
        SahlUi.optionsSheet(this, t.title, listOfNotNull(
            SahlUi.Option(getString(if (t.isCompleted) R.string.mark_active else R.string.mark_complete), R.drawable.ic_check, tint = p.green) {
                toggleComplete(t)
            },
            if (t.isCompleted) null else SahlUi.Option(
                getString(if (t.isPinnedNotification) R.string.notification_unpin else R.string.pin_to_status_bar),
                R.drawable.ic_pin,
            ) {
                repo.setTaskPinned(t.id, !t.isPinnedNotification) { reload() }
                if (!t.isPinnedNotification) NotificationHelper.requestPermission(this, NotificationHelper.PERMISSION_REQUEST)
            },
            SahlUi.Option(getString(R.string.move_to_trash), R.drawable.ic_delete, tint = p.red) {
                repo.trashTask(t.id) {
                    reload()
                    showBanner(getString(R.string.task_trashed_msg), getString(R.string.undo)) {
                        repo.restoreTask(t.id) { reload() }
                    }
                }
            },
        ))
    }

    private fun showBanner(msg: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
        bannerMsg.text = msg
        if (actionLabel != null && onAction != null) {
            bannerAction.text = actionLabel
            bannerAction.visibility = View.VISIBLE
            bannerAction.setOnClickListener { banner.dismiss(); onAction() }
        } else {
            bannerAction.visibility = View.GONE
        }
        banner.show()
        SahlUi.applyFont(bannerBox)
    }

    // ------------------------------------------------------------------ adapter

    private inner class TaskAdapter : BaseAdapter() {
        override fun getCount() = visibleTasks.size
        override fun getItem(pos: Int) = visibleTasks[pos]
        override fun getItemId(pos: Int) = pos.toLong()

        override fun getView(pos: Int, convertView: View?, parent: ViewGroup): View {
            val t = visibleTasks[pos]
            val today = Fmt.today()
            val wrap = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(4), 0, dp(4))
            }
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = SahlUi.ripple(SahlUi.shape(p.surface, dp(16), dp(1), p.ring), p.green, dp(16))
                isClickable = true; isFocusable = true
                setOnClickListener {
                    if (t.trashedAt > 0) showTaskMenu(t)
                    else startActivity(Intent(this@MainActivity, TaskDetailActivity::class.java).putExtra(TaskDetailActivity.EXTRA_TASK_ID, t.id))
                }
                setOnLongClickListener { showTaskMenu(t); true }
            }

            if (t.trashedAt == 0L) {
                val ringColor = if (t.isCompleted) p.green else p.priorityColor(t.priority)
                val checkHit = FrameLayout(this@MainActivity).apply {
                    isClickable = true; isFocusable = true
                    contentDescription = getString(if (t.isCompleted) R.string.mark_active else R.string.mark_complete)
                    setOnClickListener { toggleComplete(t) }
                }
                val circle = FrameLayout(this@MainActivity).apply {
                    background = if (t.isCompleted) SahlUi.oval(p.green) else SahlUi.oval(Color.TRANSPARENT, dp(2), ringColor)
                }
                if (t.isCompleted) {
                    circle.addView(SahlUi.icon(this@MainActivity, R.drawable.ic_check, Color.WHITE, 16),
                        FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
                }
                checkHit.addView(circle, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
                row.addView(checkHit, SahlUi.lp(dp(40), dp(40), end = dp(8)))
            }

            val col = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            val titleTv = SahlUi.label(this@MainActivity, t.title, p, 15.5f, bold = !t.isCompleted, color = if (t.isCompleted) p.muted else p.ink).apply {
                if (t.isCompleted) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            }
            col.addView(titleTv, SahlUi.lp())

            if (t.notes.isNotBlank()) {
                col.addView(SahlUi.label(this@MainActivity, t.notes.lineSequence().first(), p, 13f, color = p.muted).apply {
                    isSingleLine = true; ellipsize = TextUtils.TruncateAt.END
                }, SahlUi.lp(top = dp(2)))
            }

            // Metadata line: due date, list name, checklist progress, tags
            val meta = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            var hasMeta = false
            t.dueDateEpochDay?.let { day ->
                val overdue = !t.isCompleted && day < today
                val dateTxt = Fmt.date(this@MainActivity, day, today) + (t.dueTimeMin?.let { " " + Fmt.time(this@MainActivity, it) } ?: "")
                val color = if (overdue) p.red else if (day == today) p.gold else p.muted
                meta.addView(SahlUi.icon(this@MainActivity, R.drawable.ic_calendar, color, 14), SahlUi.lp(dp(14), dp(14), end = dp(4)))
                meta.addView(SahlUi.label(this@MainActivity, dateTxt, p, 12.5f, bold = overdue || day == today, color = color),
                    SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(10)))
                hasMeta = true
            }
            if (t.recurrenceRule.isNotBlank() && !t.recurrenceRule.equals("None", true)) {
                meta.addView(SahlUi.icon(this@MainActivity, R.drawable.ic_repeat, p.muted, 16).apply {
                    contentDescription = getString(R.string.recurrence)
                    tag = "task_repeat:${t.id}"
                }, SahlUi.lp(dp(16), dp(16), end = dp(10)))
                hasMeta = true
            }
            progressMap[t.id]?.let { (done, total) ->
                if (total > 0) {
                    val fg = if (done == total) p.green else p.muted
                    meta.addView(SahlUi.icon(this@MainActivity, R.drawable.ic_done_all, fg, 14), SahlUi.lp(dp(14), dp(14), end = dp(3)))
                    meta.addView(SahlUi.label(this@MainActivity, getString(R.string.checklist_progress_fmt, done, total), p, 12.5f, bold = done == total, color = fg),
                        SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(10)))
                    hasMeta = true
                }
            }
            if (currentView != SmartView.LIST && t.listId != null) {
                allLists.firstOrNull { it.id == t.listId }?.let { l ->
                    val lc = SahlUi.parseColor(l.colorHex, p.green)
                    meta.addView(View(this@MainActivity).apply { background = SahlUi.oval(lc) }, SahlUi.lp(dp(8), dp(8), end = dp(4)))
                    meta.addView(SahlUi.label(this@MainActivity, l.name, p, 12.5f, color = p.muted).apply { isSingleLine = true },
                        SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(8)))
                    hasMeta = true
                }
            }
            val firstTag = t.tags.firstOrNull()
            if (firstTag != null) {
                meta.addView(SahlUi.label(this@MainActivity, "#$firstTag", p, 12f, color = p.green).apply { isSingleLine = true },
                    SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT))
                hasMeta = true
            }
            if (hasMeta) col.addView(meta, SahlUi.lp(top = dp(5)))
            row.addView(col, SahlUi.lp(0, WRAP_CONTENT, 1f))

            if (t.trashedAt > 0) {
                row.addView(SahlUi.iconButton(this@MainActivity, R.drawable.ic_restore, getString(R.string.restore), p, p.green) {
                    repo.restoreTask(t.id) { reload(); showBanner(getString(R.string.task_restored_msg)) }
                })
                row.addView(SahlUi.iconButton(this@MainActivity, R.drawable.ic_delete, getString(R.string.delete_forever), p, p.red) {
                    SahlUi.confirm(this@MainActivity, getString(R.string.delete_forever), getString(R.string.delete_forever_msg),
                        getString(R.string.delete), danger = true) { repo.deleteForever(t.id) { reload() } }
                })
            }

            wrap.addView(row, SahlUi.lp())
            SahlUi.applyFont(wrap)
            return wrap
        }
    }
}
