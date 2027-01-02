package com.sahl.tasks

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.view.inputmethod.InputMethodManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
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
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DecimalStyle
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.abs

/**
 * Main task list screen: slide-in navigation drawer (smart views + custom lists), live search,
 * sort sheet, fast bottom quick-add bar with list/due/priority chips, 1-tap complete with undo
 * banner, Trash restore/empty, and automatic onResume folder sync.
 */
class MainActivity : SahlActivity() {
    companion object {
        const val ACTION_OPEN_TODAY = "com.sahl.tasks.OPEN_TODAY"
        const val ACTION_OPEN_HABITS = "com.sahl.tasks.OPEN_HABITS"
        const val ACTION_OPEN_FOCUS = "com.sahl.tasks.OPEN_FOCUS"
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
        private const val K_QUICK_IMAGES = "quick_images"
        private const val K_PENDING_QUICK_CAMERA = "pending_quick_camera"
        private const val REQ_QUICK_PICK_IMAGE = 801
        private const val REQ_QUICK_TAKE_PHOTO = 802
    }

    private lateinit var habitsView: HabitsView
    private var habitsActive = false
    private lateinit var switchTab: (Boolean) -> Unit
    private lateinit var repo: TaskRepo
    private lateinit var sync: FolderSyncManager
    private lateinit var cloudSync: CloudSyncManager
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
    private val quickImagePaths = mutableListOf<String>()
    private var pendingQuickCameraPath: String? = null
    private var parseQuickTitle = true
    private var matrixOpen = false
    private var calendarOpen = false
    private val selectedTaskIds = linkedSetOf<String>()

    // Loaded data
    private var allLists: List<TaskList> = emptyList()
    private var allTasks: List<Task> = emptyList()
    private var visibleTasks: List<Task> = emptyList()
    private var progressMap: Map<String, Pair<Int, Int>> = emptyMap()
    private var prayerState: SahlPrayerStateClient.PrayerState = SahlPrayerStateClient.fallbackState()
    private var prayerEntries: List<AdhanUnionBridge.Prayer> = emptyList()
    private var todayFocusMinutes = 0
    private var todayHabitsDone = 0
    private var todayHabitsScheduled = 0
    private val expandedChecklistTaskIds = linkedSetOf<String>()
    private val checklistCache = mutableMapOf<String, List<ChecklistItem>>()

    // UI references
    private lateinit var titleView: TextView
    private lateinit var countBadge: TextView
    private lateinit var syncBtn: ImageView
    private lateinit var emptyTrashBtn: ImageView
    private lateinit var quickViewsScroll: HorizontalScrollView
    private lateinit var quickViewsRow: LinearLayout
    private lateinit var todayHeroCard: LinearLayout
    private lateinit var overdueTriageBar: LinearLayout
    private lateinit var searchBar: LinearLayout
    private lateinit var searchInput: EditText
    private lateinit var listView: ListView
    private lateinit var emptyBox: LinearLayout
    private lateinit var emptySub: TextView
    private lateinit var emptyWhisper: TextView
    private lateinit var matrixView: TaskMatrixView
    private lateinit var calendarView: TaskCalendarView
    private lateinit var batchBar: LinearLayout
    private lateinit var quickDateChip: LinearLayout
    private lateinit var quickConflictRow: LinearLayout
    private lateinit var quickImagesRow: LinearLayout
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
        cloudSync = CloudSyncManager.get(this)
        SahlSound.preload(this)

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
            quickImagePaths.addAll(savedInstanceState.getStringArrayList(K_QUICK_IMAGES).orEmpty())
            pendingQuickCameraPath = savedInstanceState.getString(K_PENDING_QUICK_CAMERA)
            parseQuickTitle = savedInstanceState.getBoolean("parse_quick_title", true)
            matrixOpen = savedInstanceState.getBoolean("matrix_open")
            calendarOpen = savedInstanceState.getBoolean("calendar_open")
            selectedTaskIds.addAll(savedInstanceState.getStringArrayList("selected_tasks").orEmpty())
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

        // ---- 1-tap quick views strip ----
        quickViewsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(2), dp(14), dp(6))
        }
        quickViewsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            addView(quickViewsRow)
        }
        mainCol.addView(quickViewsScroll, SahlUi.lp())

        // ---- Today momentum hero card (shown in Today view) ----
        todayHeroCard = SahlUi.card(this, p, padDp = 12).apply {
            visibility = View.GONE
            tag = "today_momentum_hero"
        }
        mainCol.addView(todayHeroCard, SahlUi.lp(start = dp(14), end = dp(14), bottom = dp(6)))

        // ---- Smart Overdue Triage bar ----
        overdueTriageBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(10), dp(8))
            background = SahlUi.shape(p.redSoft, dp(14), dp(1), p.red)
            visibility = View.GONE
            tag = "overdue_triage_bar"
        }
        mainCol.addView(overdueTriageBar, SahlUi.lp(start = dp(14), end = dp(14), bottom = dp(6)))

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
        matrixView = TaskMatrixView(this, p, ::showMatrixQuickAdd, ::openTask, ::toggleComplete)
        listWrap.addView(matrixView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        calendarView = TaskCalendarView(this, p, ::showCalendarQuickAdd, ::openTask, ::toggleComplete).apply {
            if (savedInstanceState != null) {
                selectedEpochDay = savedInstanceState.getLong("calendar_day", Fmt.today())
            }
        }
        listWrap.addView(calendarView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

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
        emptyWhisper = SahlUi.label(
            this,
            "",
            p,
            13.5f,
            color = if (p.dark) 0xFFE5BC54.toInt() else SahlUi.EMERALD
        ).apply {
            tag = "empty_daily_whisper"
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            alpha = 0.88f
            visibility = View.GONE
        }
        emptyBox.addView(emptyWhisper, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, top = dp(18)))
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

        batchBar = SahlUi.card(this, p, padDp = 8)
        mainCol.addView(batchBar, SahlUi.lp(start = dp(10), end = dp(10), bottom = dp(8)))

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
        quickDateChip = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        quickBar.addView(quickDateChip, SahlUi.lp())
        quickConflictRow = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        quickBar.addView(quickConflictRow, SahlUi.lp())
        quickImagesRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        quickBar.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(quickImagesRow)
        }, SahlUi.lp())

        val inputRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
        quickInput = SahlUi.wrappingField(this, getString(R.string.quick_add_hint), p, maxLines = 4).apply {
            imeOptions = EditorInfo.IME_ACTION_DONE
            if (savedInstanceState != null) setText(savedInstanceState.getString(K_QUICK_TEXT, ""))
            setOnEditorActionListener { _, actionId, event ->
                val isDone = actionId == EditorInfo.IME_ACTION_DONE ||
                    (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
                if (isDone) { submitQuickAdd(); true } else false
            }
        }
        watchQuickTitle(quickInput) { text ->
            if (text.isEmpty()) parseQuickTitle = true
            renderQuickDateChip()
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
                    setOnClickListener {
                        if (value && selectedTaskIds.isNotEmpty()) clearSelection()
                        selectTab(value)
                    }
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
        renderHeader()
        matrixView.visibility = if (matrixOpen) View.VISIBLE else View.GONE
        calendarView.visibility = if (calendarOpen) View.VISIBLE else View.GONE
        listView.visibility = if (matrixOpen || calendarOpen) View.GONE else View.VISIBLE
        batchBar.visibility = View.GONE
        updateBackState()
        handleLaunchIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent)
    }

    private fun handleLaunchIntent(intent: Intent?) {
        val action = intent?.action
        if (action == ACTION_OPEN_TODAY) {
            intent.action = null
            if (habitsActive) switchTab(false)
            setDrawer(false)
            toggleSearch(false)
            selectView(SmartView.TODAY, null)
            return
        }
        if (action == ACTION_OPEN_HABITS) {
            intent.action = null
            setDrawer(false)
            toggleSearch(false)
            if (!habitsActive) switchTab(true)
            return
        }
        if (action == ACTION_OPEN_FOCUS) {
            intent.action = null
            startActivity(Intent(this, FocusActivity::class.java))
            return
        }
        if (action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
            val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            intent.action = null
            if (habitsActive) switchTab(false)
            setDrawer(false)
            toggleSearch(false)
            val (parsedTitle, parsedNotes) = TaskPowerFeatures.parseSharedText(subject, sharedText)
            if (parsedTitle.isNotBlank() || parsedNotes.isNotBlank()) {
                window.decorView.post { showSharedTaskSheet(parsedTitle, parsedNotes) }
            }
            return
        }
        if (intent?.getBooleanExtra(EXTRA_QUICK_ADD, false) != true) return
        intent.removeExtra(EXTRA_QUICK_ADD)
        if (habitsActive) switchTab(false)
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

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == SahlUi.PREF_OVERDUE_SORT_ORDER || key == SahlPrayerStateClient.PREF_GENTLE_REMEMBRANCE) renderList()
    }

    private val cloudDataListener: () -> Unit = {
        if (!isFinishing && !isDestroyed) {
            reload()
            habitsView.reload()
        }
    }

    private val cloudStateListener: () -> Unit = {
        if (!isFinishing && !isDestroyed) {
            syncBtn.visibility = if (sync.isConnected || cloudSync.isSignedIn) View.VISIBLE else View.GONE
        }
    }

    override fun onStart() {
        super.onStart()
        SahlUi.prefs(this).registerOnSharedPreferenceChangeListener(prefsListener)
        cloudSync.addDataListener(cloudDataListener)
        cloudSync.addStateListener(cloudStateListener)
    }

    override fun onStop() {
        cloudSync.removeDataListener(cloudDataListener)
        cloudSync.removeStateListener(cloudStateListener)
        SahlUi.prefs(this).unregisterOnSharedPreferenceChangeListener(prefsListener)
        super.onStop()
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
        syncBtn.visibility = if (sync.isConnected || cloudSync.isSignedIn) View.VISIBLE else View.GONE
        reload()
        refreshPrayerState()
        TaskScheduler.requestRefresh(this)
        if (sync.isConnected) triggerSync(manual = false)
    }

    private fun refreshPrayerState() {
        repo.io({
            SahlPrayerStateClient.query(applicationContext) to AdhanUnionBridge.query(applicationContext)
        }, { (state, entries) ->
            if (isFinishing || isDestroyed) return@io
            prayerState = state
            prayerEntries = entries
            renderList()
        })
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putBoolean("habits_active", habitsActive)
        out.putBoolean("habit_archived", habitsView.showArchived)
        out.putLong("habit_day", habitsView.selectedEpochDay)
        out.putBoolean("matrix_open", matrixOpen)
        out.putBoolean("calendar_open", calendarOpen)
        out.putLong("calendar_day", calendarView.selectedEpochDay)
        out.putBoolean("parse_quick_title", parseQuickTitle)
        out.putStringArrayList("selected_tasks", ArrayList(selectedTaskIds))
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
        if (quickImagePaths.isNotEmpty()) out.putStringArrayList(K_QUICK_IMAGES, ArrayList(quickImagePaths))
        pendingQuickCameraPath?.let { out.putString(K_PENDING_QUICK_CAMERA, it) }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!handleBack()) {
            @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    private fun handleBack(): Boolean {
        if (drawerOpen) { setDrawer(false); return true }
        if (selectedTaskIds.isNotEmpty()) { clearSelection(); return true }
        if (searchOpen) { toggleSearch(false); return true }
        if (matrixOpen || calendarOpen) {
            matrixOpen = false
            calendarOpen = false
            renderHeader()
            renderList()
            return true
        }
        return false
    }

    private fun updateBackState() { back.setEnabled(drawerOpen || searchOpen || matrixOpen || calendarOpen || selectedTaskIds.isNotEmpty()) }

    // ------------------------------------------------------------------ data loading & sync

    private data class LoadedSnapshot(
        val lists: List<TaskList>,
        val tasks: List<Task>,
        val progress: Map<String, Pair<Int, Int>>,
        val focusMin: Int,
        val habitsDone: Int,
        val habitsScheduled: Int,
        val expandedChecklists: Map<String, List<ChecklistItem>>,
    )

    private fun reload() {
        val expandedIds = expandedChecklistTaskIds.toSet()
        repo.io({ db ->
            val today = LocalDate.now()
            val todayEpoch = today.toEpochDay()
            val habits = db.habits().filter { !it.isArchived && it.deletedAt == 0L }
            val logs = db.habitLogs().filter { it.deletedAt == 0L }
            val summary = HabitEngine.globalDaySummary(habits, logs, today, today)
            val expanded = expandedIds.associateWith { id -> db.checklist(id) }
            LoadedSnapshot(
                lists = db.lists(),
                tasks = db.tasks(),
                progress = db.progress(),
                focusMin = db.focusMinutes(todayEpoch),
                habitsDone = summary.completedCount,
                habitsScheduled = summary.scheduledCount,
                expandedChecklists = expanded,
            )
        }, { snap ->
            allLists = snap.lists
            allTasks = snap.tasks
            progressMap = snap.progress
            todayFocusMinutes = snap.focusMin
            todayHabitsDone = snap.habitsDone
            todayHabitsScheduled = snap.habitsScheduled
            checklistCache.clear()
            checklistCache.putAll(snap.expandedChecklists)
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
        if (sync.isConnected) {
            sync.syncNow { changed, ok ->
                if (changed) {
                    reload()
                    habitsView.reload()
                }
                if (manual && !cloudSync.isSignedIn) {
                    val msg = when {
                        !ok -> getString(R.string.sync_failed)
                        changed -> getString(R.string.sync_done_updated)
                        else -> getString(R.string.sync_done_ok)
                    }
                    showBanner(msg)
                }
            }
        }
        if (cloudSync.isSignedIn) {
            cloudSync.syncNow { changed, ok ->
                if (changed) {
                    reload()
                    habitsView.reload()
                }
                if (manual) {
                    val msg = when {
                        !ok && !cloudSync.isOnline() -> getString(R.string.cloud_sync_status_offline)
                        !ok -> getString(R.string.sync_failed)
                        changed -> getString(R.string.sync_done_updated)
                        else -> getString(R.string.sync_done_ok)
                    }
                    showBanner(msg)
                }
            }
        }
    }

    // ------------------------------------------------------------------ rendering

    private fun viewTitle(): String = when (currentView) {
        SmartView.INBOX -> getString(R.string.view_inbox)
        SmartView.TODAY -> getString(R.string.view_today)
        SmartView.NEXT7 -> getString(R.string.view_next7)
        SmartView.ALL -> getString(R.string.view_all)
        SmartView.OVERDUE -> getString(R.string.view_overdue)
        SmartView.HIGH_PRIORITY -> getString(R.string.view_high_priority)
        SmartView.COMPLETED -> getString(R.string.view_completed)
        SmartView.TRASH -> getString(R.string.view_trash)
        SmartView.LIST -> allLists.firstOrNull { it.id == currentListId }?.name ?: getString(R.string.view_inbox)
        SmartView.TAG -> currentListId?.let { "#$it" } ?: getString(R.string.section_tags)
    }

    private fun renderHeader() {
        titleView.text = when {
            matrixOpen -> getString(R.string.matrix_title)
            calendarOpen -> getString(R.string.cal_title)
            else -> viewTitle()
        }
        val inTrash = !matrixOpen && !calendarOpen && currentView == SmartView.TRASH
        val inCompleted = !matrixOpen && !calendarOpen && currentView == SmartView.COMPLETED
        emptyTrashBtn.visibility = if (inTrash && allTasks.any { it.trashedAt > 0 }) View.VISIBLE else View.GONE
        quickBar.visibility = if (inTrash || inCompleted || matrixOpen || calendarOpen || selectedTaskIds.isNotEmpty()) View.GONE else View.VISIBLE
    }

    private fun renderList() {
        val today = Fmt.today()
        val view = if (matrixOpen || calendarOpen) SmartView.ALL else currentView
        val filtered = allTasks.filter { TaskRules.isVisibleIn(it, view, currentListId, today) && TaskRules.matches(it, searchQuery) }
        visibleTasks = TaskRules.sort(filtered, sortMode, view, today, SahlUi.overdueSortOrderPref(this))
        val lostSelection = selectedTaskIds.retainAll(visibleTasks.mapTo(hashSetOf()) { it.id })
        if (lostSelection) renderHeader()
        renderQuickViewsBar(today)
        renderTodayHero(today)
        renderOverdueTriage(today)
        renderBatchBar()
        matrixView.visibility = if (matrixOpen) View.VISIBLE else View.GONE
        calendarView.visibility = if (calendarOpen) View.VISIBLE else View.GONE
        listView.visibility = if (matrixOpen || calendarOpen) View.GONE else View.VISIBLE
        if (matrixOpen) matrixView.render(visibleTasks, today)
        if (calendarOpen) calendarView.render(visibleTasks, today)
        adapter.notifyDataSetChanged()
        countBadge.text = visibleTasks.size.toString()
        countBadge.visibility = if (!calendarOpen && visibleTasks.isNotEmpty()) View.VISIBLE else View.GONE
        emptyBox.visibility = if (!matrixOpen && !calendarOpen && visibleTasks.isEmpty()) View.VISIBLE else View.GONE
        emptySub.text = when {
            searchQuery.isNotBlank() -> getString(R.string.empty_search_sub)
            currentView == SmartView.TRASH -> getString(R.string.empty_trash_sub)
            currentView == SmartView.COMPLETED -> getString(R.string.empty_completed_sub)
            else -> getString(R.string.empty_view_sub)
        }
        val showWhisper = !matrixOpen && !calendarOpen && visibleTasks.isEmpty() &&
            searchQuery.isBlank() &&
            (currentView == SmartView.TODAY || currentView == SmartView.INBOX) &&
            SahlPrayerStateClient.isGentleRemembranceActive(this, prayerState)
        if (showWhisper) {
            emptyWhisper.text = getString(SahlPrayerStateClient.whisperRes(SahlPrayerStateClient.selectWhisper(prayerState)))
            emptyWhisper.visibility = View.VISIBLE
            SahlUi.applyFont(emptyWhisper)
        } else {
            emptyWhisper.visibility = View.GONE
        }
        SahlUi.applyFont(titleView)
        updateBackState()
    }

    private fun renderQuickViewsBar(today: Long) {
        val hide = searchOpen || selectedTaskIds.isNotEmpty()
        quickViewsScroll.visibility = if (hide) View.GONE else View.VISIBLE
        if (hide) return
        quickViewsRow.removeAllViews()
        fun count(v: SmartView) = allTasks.count { TaskRules.isVisibleIn(it, v, null, today) }
        fun addPill(label: String, iconRes: Int, selected: Boolean, tint: Int? = null, onClick: () -> Unit) {
            quickViewsRow.addView(
                SahlUi.chip(this, label, iconRes, p, selected = selected, tint = tint, onClick = onClick),
                SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(6)),
            )
        }
        val todayCount = count(SmartView.TODAY)
        val inboxCount = count(SmartView.INBOX)
        val overdueCount = count(SmartView.OVERDUE)
        val next7Count = count(SmartView.NEXT7)
        fun withCount(res: Int, n: Int): String =
            if (n > 0) "${getString(res)} · ${Fmt.number(this, n)}" else getString(res)

        addPill(withCount(R.string.view_today, todayCount), R.drawable.ic_today,
            !matrixOpen && !calendarOpen && currentView == SmartView.TODAY,
            if (!matrixOpen && !calendarOpen && currentView == SmartView.TODAY) p.green else p.gold) {
            selectView(SmartView.TODAY, null)
        }
        addPill(withCount(R.string.view_inbox, inboxCount), R.drawable.ic_inbox,
            !matrixOpen && !calendarOpen && currentView == SmartView.INBOX) {
            selectView(SmartView.INBOX, null)
        }
        if (overdueCount > 0 || currentView == SmartView.OVERDUE) {
            addPill(withCount(R.string.view_overdue, overdueCount), R.drawable.ic_warning,
                !matrixOpen && !calendarOpen && currentView == SmartView.OVERDUE, p.red) {
                selectView(SmartView.OVERDUE, null)
            }
        }
        addPill(withCount(R.string.view_next7, next7Count), R.drawable.ic_week,
            !matrixOpen && !calendarOpen && currentView == SmartView.NEXT7) {
            selectView(SmartView.NEXT7, null)
        }
        addPill(getString(R.string.cal_title), R.drawable.ic_calendar, calendarOpen) {
            selectedTaskIds.clear(); matrixOpen = false; calendarOpen = true; renderHeader(); renderList()
        }
        addPill(getString(R.string.matrix_title), R.drawable.ic_matrix, matrixOpen) {
            selectedTaskIds.clear(); calendarOpen = false; matrixOpen = true; renderHeader(); renderList()
        }
        addPill(getString(R.string.focus_title), R.drawable.ic_focus_timer, false) {
            startActivity(Intent(this, FocusActivity::class.java))
        }
        addPill(getString(R.string.stats_title), R.drawable.ic_star, false, p.gold) {
            startActivity(Intent(this, StatsActivity::class.java))
        }
        SahlUi.applyFont(quickViewsRow)
    }

    private fun renderTodayHero(today: Long) {
        val show = !matrixOpen && !calendarOpen && !searchOpen && selectedTaskIds.isEmpty() && currentView == SmartView.TODAY
        todayHeroCard.visibility = if (show) View.VISIBLE else View.GONE
        if (!show) return
        todayHeroCard.removeAllViews()

        val zone = ZoneId.systemDefault()
        val doneToday = allTasks.count { t ->
            t.deletedAt == 0L && t.trashedAt == 0L && t.isCompleted && t.completedAt > 0L &&
                Instant.ofEpochMilli(t.completedAt).atZone(zone).toLocalDate().toEpochDay() == today
        }
        val activeDueToday = allTasks.count { TaskRules.isVisibleIn(it, SmartView.TODAY, null, today) }
        val total = doneToday + activeDueToday

        val headerRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val subtitle = if (total == 0) getString(R.string.today_all_clear)
            else getString(R.string.today_momentum_fmt, Fmt.number(this, doneToday), Fmt.number(this, total))
        headerRow.addView(SahlUi.label(this, getString(R.string.today_momentum_title), p, 14f, bold = true),
            SahlUi.lp(0, WRAP_CONTENT, 1f))
        headerRow.addView(SahlUi.label(this, subtitle, p, 13f, bold = true, color = if (activeDueToday == 0 && total > 0) p.gold else p.green))
        todayHeroCard.addView(headerRow, SahlUi.lp(bottom = dp(6)))

        if (total > 0) {
            val bar = SahlUi.ProgressBarView(this, p).apply { fraction = doneToday.toFloat() / total.toFloat() }
            todayHeroCard.addView(bar, SahlUi.lp(MATCH_PARENT, dp(6), bottom = dp(8)))
        }

        val pills = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        if (todayHabitsScheduled > 0) {
            val allHabitsDone = todayHabitsDone >= todayHabitsScheduled
            pills.addView(SahlUi.chip(
                this,
                getString(R.string.today_habits_pill, Fmt.number(this, todayHabitsDone), Fmt.number(this, todayHabitsScheduled)),
                R.drawable.ic_habit_streak,
                p,
                selected = allHabitsDone,
                tint = if (allHabitsDone) p.gold else p.green,
            ) { switchTab(true) }, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(6)))
        }
        pills.addView(SahlUi.chip(
            this,
            getString(R.string.today_focus_pill, Fmt.number(this, todayFocusMinutes)),
            R.drawable.ic_focus_timer,
            p,
            selected = todayFocusMinutes > 0,
        ) { startActivity(Intent(this, FocusActivity::class.java)) }, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(6)))

        nextPrayerLabel()?.let { prayerTxt ->
            pills.addView(SahlUi.chip(this, prayerTxt, R.drawable.ic_moon, p, selected = false, tint = p.gold) {
                SahlPrayerStateClient.launchCompanionApp(this, SahlPrayerStateClient.PKG_SAHL_ADHAN)
            }, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT))
        }
        todayHeroCard.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(pills)
        }, SahlUi.lp())
        SahlUi.applyFont(todayHeroCard)
    }

    private fun nextPrayerLabel(): String? {
        val key = prayerState.nextPrayerName.uppercase(Locale.ROOT)
        val nameRes = when (key) {
            "FAJR" -> R.string.prayer_fajr
            "DHUHR" -> R.string.prayer_dhuhr
            "ASR" -> R.string.prayer_asr
            "MAGHRIB" -> R.string.prayer_maghrib
            "ISHA" -> R.string.prayer_isha
            else -> return null
        }
        val minOfDay = if (prayerState.nextPrayerEpochMs > 0L) {
            val z = Instant.ofEpochMilli(prayerState.nextPrayerEpochMs).atZone(ZoneId.systemDefault())
            z.hour * 60 + z.minute
        } else {
            SahlPrayerStateClient.defaultPrayerMinutes[key] ?: return null
        }
        return getString(R.string.next_prayer_pill, getString(nameRes), Fmt.time(this, minOfDay))
    }

    private fun renderOverdueTriage(today: Long) {
        val overdue = allTasks.filter { TaskRules.isVisibleIn(it, SmartView.OVERDUE, null, today) }
        val show = !matrixOpen && !calendarOpen && !searchOpen && selectedTaskIds.isEmpty() &&
            overdue.isNotEmpty() && (currentView == SmartView.TODAY || currentView == SmartView.OVERDUE)
        overdueTriageBar.visibility = if (show) View.VISIBLE else View.GONE
        if (!show) return
        overdueTriageBar.removeAllViews()
        overdueTriageBar.addView(SahlUi.icon(this, R.drawable.ic_warning, p.red, 18),
            SahlUi.lp(dp(18), dp(18), end = dp(8)))
        overdueTriageBar.addView(
            SahlUi.label(this, getString(R.string.overdue_triage_count, Fmt.number(this, overdue.size)), p, 13.5f, bold = true, color = p.red),
            SahlUi.lp(0, WRAP_CONTENT, 1f),
        )
        overdueTriageBar.addView(SahlUi.chip(this, getString(R.string.overdue_move_all_today), R.drawable.ic_today, p, selected = true, tint = p.green) {
            val previousDates = overdue.associate { it.id to it.dueDateEpochDay }
            val count = previousDates.size
            SahlUi.haptic(overdueTriageBar, confirm = true)
            repo.editTasks(previousDates.keys, TaskRepo.BatchEdit.Reschedule(today)) {
                reload()
                showBanner(
                    getString(R.string.overdue_moved_today_msg, Fmt.number(this, count)),
                    getString(R.string.undo),
                ) { repo.restoreDueDates(previousDates) { reload() } }
            }
        })
        SahlUi.applyFont(overdueTriageBar)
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
            val sel = !matrixOpen && !calendarOpen && currentView == v
            drawerContent.addView(SahlUi.sheetRow(this, p, getString(labelRes), iconRes,
                trailing = if (n > 0) n.toString() else null, selected = sel, iconTint = tint) {
                selectView(v, null)
            })
        }
        addSmart(SmartView.INBOX, R.string.view_inbox, R.drawable.ic_inbox)
        addSmart(SmartView.TODAY, R.string.view_today, R.drawable.ic_today, p.gold)
        addSmart(SmartView.NEXT7, R.string.view_next7, R.drawable.ic_week)
        addSmart(SmartView.ALL, R.string.view_all, R.drawable.ic_list)
        if (count(SmartView.OVERDUE) > 0 || currentView == SmartView.OVERDUE) {
            addSmart(SmartView.OVERDUE, R.string.view_overdue, R.drawable.ic_warning, p.red)
        }
        addSmart(SmartView.HIGH_PRIORITY, R.string.view_high_priority, R.drawable.ic_flag, p.red)
        drawerContent.addView(SahlUi.sheetRow(this, p, getString(R.string.cal_title), R.drawable.ic_calendar,
            selected = calendarOpen, iconTint = p.green) {
            selectedTaskIds.clear()
            matrixOpen = false
            calendarOpen = true
            setDrawer(false)
            renderHeader()
            renderList()
        })
        drawerContent.addView(SahlUi.sheetRow(this, p, getString(R.string.matrix_title), R.drawable.ic_matrix,
            selected = matrixOpen) {
            selectedTaskIds.clear()
            calendarOpen = false
            matrixOpen = true
            setDrawer(false)
            renderHeader()
            renderList()
        })
        drawerContent.addView(SahlUi.sheetRow(this, p, getString(R.string.focus_title), R.drawable.ic_focus_timer) {
            setDrawer(false)
            startActivity(Intent(this, FocusActivity::class.java))
        })
        drawerContent.addView(SahlUi.sheetRow(this, p, getString(R.string.stats_title), R.drawable.ic_star, iconTint = p.gold) {
            setDrawer(false)
            startActivity(Intent(this, StatsActivity::class.java))
        })
        addSmart(SmartView.COMPLETED, R.string.view_completed, R.drawable.ic_done_all)
        addSmart(SmartView.TRASH, R.string.view_trash, R.drawable.ic_delete)

        // Divider + Lists header
        drawerContent.addView(View(this).apply { setBackgroundColor(p.ring) }, SahlUi.lp(MATCH_PARENT, dp(1), top = dp(10), bottom = dp(10)))
        val listHeader = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), 0, dp(4), dp(4)) }
        listHeader.addView(SahlUi.label(this, getString(R.string.section_lists), p, 13f, bold = true, color = p.muted), SahlUi.lp(0, WRAP_CONTENT, 1f))
        listHeader.addView(SahlUi.iconButton(this, R.drawable.ic_add, getString(R.string.new_list), p, p.green) { showListEditor(null) })
        drawerContent.addView(listHeader, SahlUi.lp())

        for (l in allLists) {
            val sel = !matrixOpen && !calendarOpen && currentView == SmartView.LIST && currentListId == l.id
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

        val tags = TaskRules.allTags(allTasks)
        if (tags.isNotEmpty()) {
            drawerContent.addView(View(this).apply { setBackgroundColor(p.ring) }, SahlUi.lp(MATCH_PARENT, dp(1), top = dp(10), bottom = dp(10)))
            drawerContent.addView(SahlUi.label(this, getString(R.string.section_tags), p, 13f, bold = true, color = p.muted).apply {
                setPadding(dp(10), 0, dp(10), dp(4))
            }, SahlUi.lp())
            for ((tag, tagCount) in tags) {
                val sel = !matrixOpen && !calendarOpen && currentView == SmartView.TAG && currentListId.equals(tag, ignoreCase = true)
                drawerContent.addView(SahlUi.sheetRow(this, p, "#$tag", R.drawable.ic_tag,
                    trailing = tagCount.toString(), selected = sel, iconTint = p.green) {
                    selectView(SmartView.TAG, tag)
                })
            }
        }
        SahlUi.applyFont(drawerContent)
    }

    private fun selectView(v: SmartView, listId: String?) {
        selectedTaskIds.clear()
        matrixOpen = false
        calendarOpen = false
        currentView = v
        currentListId = listId
        // Pre-populate quick add defaults to match the active view
        quickListId = if (v == SmartView.LIST) listId else null
        quickDueDay = if (v == SmartView.TODAY) Fmt.today() else null
        quickPriority = if (v == SmartView.HIGH_PRIORITY) 3 else 0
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
        quickChipsRow.addView(SahlUi.chip(this, getString(R.string.from_template), R.drawable.ic_template, p) { showTemplates() },
            SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(8)))
        quickChipsRow.addView(SahlUi.chip(this, listName, R.drawable.ic_inbox, p, quickListId != null, listTint) { pickQuickList() },
            SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(8)))

        val dueLabel = quickDueDay?.let { Fmt.date(this, it) } ?: getString(R.string.choose_date)
        quickChipsRow.addView(SahlUi.chip(this, dueLabel, R.drawable.ic_calendar, p, quickDueDay != null) { pickQuickDue() },
            SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(8)))

        val prioLabel = priorityLabel(quickPriority)
        val prioTint = if (quickPriority > 0) p.priorityColor(quickPriority) else null
        quickChipsRow.addView(SahlUi.chip(this, if (quickPriority > 0) prioLabel else getString(R.string.choose_priority),
            R.drawable.ic_flag, p, quickPriority > 0, prioTint) { pickQuickPriority() },
            SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(8)))
        val imgLabel = if (quickImagePaths.isEmpty()) getString(R.string.add_image)
            else getString(R.string.attachments_title) + " · " + Fmt.number(this, quickImagePaths.size)
        quickChipsRow.addView(SahlUi.chip(this, imgLabel, R.drawable.ic_image, p, quickImagePaths.isNotEmpty()) {
            showQuickAddImageChooser()
        }, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(8)))
        val timeLabel = quickTime?.let { Fmt.time(this, it) } ?: getString(R.string.no_time)
        quickChipsRow.addView(SahlUi.chip(this, timeLabel, R.drawable.ic_time, p, quickTime != null) {
            val time = quickTime ?: 9 * 60
            TimePickerDialog(this, { _, hour, minute ->
                quickTime = hour * 60 + minute
                quickDueDay = quickDueDay ?: Fmt.today()
                quickPrayer = ""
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
        TaskSchedulePicker.renderConflictGuard(
            this,
            quickConflictRow,
            Task("", title = "", dueDateEpochDay = quickDueDay, dueTimeMin = quickTime,
                reminderOffsetMin = quickReminder, recurrenceRule = quickRepeat, prayerAnchor = quickPrayer),
            prayerEntries,
        ) {
            quickDueDay = it.dueDateEpochDay
            quickTime = it.dueTimeMin
            quickReminder = it.reminderOffsetMin
            quickRepeat = it.recurrenceRule
            quickPrayer = it.prayerAnchor
            renderQuickChips()
        }
        renderQuickDateChip()
        renderQuickImagesRow()
    }

    private fun renderQuickImagesRow() {
        quickImagesRow.removeAllViews()
        if (quickImagePaths.isEmpty()) return
        val size = dp(56)
        val corner = dp(10)
        quickImagePaths.forEachIndexed { idx, fileName ->
            val frame = FrameLayout(this).apply {
                background = SahlUi.shape(p.surfaceAlt, corner, dp(1), p.ring)
                clipToOutline = true
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    startActivity(TaskImageViewerActivity.intent(this@MainActivity, quickImagePaths.toList(), idx, allowDelete = false))
                }
            }
            val iv = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                tag = fileName
                val cached = TaskImages.getCachedThumbnail(fileName, size * 2)
                if (cached != null) setImageBitmap(cached)
                else repo.io({ TaskImages.decodeThumbnail(applicationContext, fileName, size * 2) }, { bmp ->
                    if (!isDestroyed && tag == fileName && bmp != null) setImageBitmap(bmp)
                })
            }
            frame.addView(iv, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            val removeBtn = FrameLayout(this).apply {
                background = SahlUi.oval(0xAA000000.toInt())
                contentDescription = getString(R.string.remove_image)
                setOnClickListener {
                    quickImagePaths.remove(fileName)
                    repo.io({ db ->
                        val ref = db.tasks(includeDeleted = false).flatMapTo(HashSet()) { it.imagePaths }
                        TaskImages.deleteUnreferenced(applicationContext, listOf(fileName), ref)
                    })
                    renderQuickChips()
                }
                addView(SahlUi.icon(this@MainActivity, R.drawable.ic_close, Color.WHITE, 12),
                    FrameLayout.LayoutParams(dp(12), dp(12), Gravity.CENTER))
            }
            frame.addView(removeBtn, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.TOP or Gravity.END).apply {
                setMargins(dp(2), dp(2), dp(2), dp(2))
            })
            quickImagesRow.addView(frame, SahlUi.lp(size, size, end = dp(8), bottom = dp(8)))
        }
    }

    private fun showQuickAddImageChooser() {
        val remaining = ImageNames.MAX_IMAGES_PER_TASK - quickImagePaths.size
        if (remaining <= 0) {
            android.widget.Toast.makeText(this, getString(R.string.image_limit_reached, Fmt.number(this, ImageNames.MAX_IMAGES_PER_TASK)), android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        SahlUi.optionsSheet(this, getString(R.string.add_image), listOf(
            SahlUi.Option(getString(R.string.pick_from_gallery), R.drawable.ic_image, tint = p.green) {
                TaskImages.launchImagePicker(this, REQ_QUICK_PICK_IMAGE, remaining)
            },
            SahlUi.Option(getString(R.string.take_photo), R.drawable.ic_camera, tint = p.gold) {
                val target = TaskImages.launchCamera(this, REQ_QUICK_TAKE_PHOTO)
                if (target != null) {
                    pendingQuickCameraPath = target.absolutePath
                } else {
                    android.widget.Toast.makeText(this, R.string.camera_unavailable, android.widget.Toast.LENGTH_SHORT).show()
                }
            },
        ))
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) {
            if (requestCode == REQ_QUICK_TAKE_PHOTO) {
                pendingQuickCameraPath?.let { runCatching { java.io.File(it).delete() } }
                pendingQuickCameraPath = null
            }
            return
        }
        when (requestCode) {
            REQ_QUICK_PICK_IMAGE -> {
                val uris = TaskImages.extractPickerUris(data)
                if (uris.isEmpty()) return
                val limit = (ImageNames.MAX_IMAGES_PER_TASK - quickImagePaths.size).coerceAtLeast(0)
                if (limit == 0) return
                repo.io({
                    uris.take(limit).mapNotNull { uri -> TaskImages.importFromUri(applicationContext, uri) }
                }, { imported ->
                    if (!isDestroyed) {
                        if (imported.isNotEmpty()) {
                            quickImagePaths.addAll(imported)
                            renderQuickChips()
                        } else {
                            android.widget.Toast.makeText(this, R.string.image_import_failed, android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                })
            }
            REQ_QUICK_TAKE_PHOTO -> {
                val path = pendingQuickCameraPath
                pendingQuickCameraPath = null
                val file = path?.let { java.io.File(it) }
                val fallbackUri = data?.data
                @Suppress("DEPRECATION")
                val fallbackBitmap = data?.extras?.get("data") as? android.graphics.Bitmap
                repo.io({
                    when {
                        file != null && file.isFile && file.length() > 0L ->
                            TaskImages.importAndDeleteTemp(applicationContext, file)
                        else -> {
                            file?.let { runCatching { it.delete() } }
                            when {
                                fallbackUri != null -> TaskImages.importFromUri(applicationContext, fallbackUri)
                                fallbackBitmap != null -> TaskImages.importBitmap(applicationContext, fallbackBitmap)
                                else -> null
                            }
                        }
                    }
                }, { name ->
                    if (!isDestroyed) {
                        if (name != null) {
                            quickImagePaths.add(name)
                            renderQuickChips()
                        } else {
                            android.widget.Toast.makeText(this, R.string.image_import_failed, android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                })
            }
        }
    }

    private fun submitQuickAdd() {
        val text = quickInput.text?.toString()?.trim() ?: ""
        if (text.isEmpty()) return
        val now = repo.stamp()
        val parsed = parsedQuickTitle(text, parseQuickTitle)
        val matchedListId = parsed?.listName?.let { name ->
            allLists.firstOrNull { it.name.equals(name, ignoreCase = true) }?.id
        }
        val listId = quickListId ?: matchedListId ?: if (currentView == SmartView.LIST) currentListId else null
        val due = parsed?.dueDate?.toEpochDay() ?: quickDueDay ?: if (currentView == SmartView.TODAY) Fmt.today() else null
        val priority = if (quickPriority > 0) quickPriority else (parsed?.priority ?: 0)
        val viewTag = if (currentView == SmartView.TAG) currentListId else null
        val tagsCsv = Tags.join(listOfNotNull(viewTag) + parsed?.tags.orEmpty())
        val repeatRule = quickRepeat.ifEmpty { parsed?.recurrenceRule.orEmpty() }
        val prayerAnchor = quickPrayer.ifEmpty { parsed?.prayerAnchor.orEmpty() }
        val resolvedPrayerTime = if (prayerAnchor.isNotEmpty() && due != null) {
            SahlPrayerStateClient.resolveAnchorTimeMinutes(prayerAnchor, due, prayerEntries)
        } else null
        val dueTime = (parsed?.dueTime?.toSecondOfDay()?.div(60) ?: quickTime ?: resolvedPrayerTime).takeIf { due != null }
        val reminder = if (quickReminder >= 0) quickReminder else if (prayerAnchor.isNotEmpty()) 0 else -1
        val order = (allTasks.maxOfOrNull { it.sortOrder } ?: 0L) + 1L
        val task = Task(
            id = Ids.uuid(), listId = listId, title = parsed?.cleanTitle ?: text, dueDateEpochDay = due,
            priority = priority, sortOrder = order, tagsCsv = tagsCsv, createdAt = now, updatedAt = now,
            dueTimeMin = dueTime, reminderOffsetMin = reminder,
            recurrenceRule = repeatRule, prayerAnchor = prayerAnchor,
            imagePaths = quickImagePaths.toList(),
        )
        SahlUi.haptic(quickBar, confirm = true)
        quickInput.setText("")
        quickTime = null
        quickReminder = -1
        quickRepeat = ""
        quickPrayer = ""
        quickImagePaths.clear()
        renderQuickChips()
        repo.saveTask(task) { reload() }
    }

    private fun watchQuickTitle(field: EditText, changed: (String) -> Unit) {
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { changed(s?.toString().orEmpty()) }
        })
    }

    private fun parsedQuickTitle(text: String, enabled: Boolean): QuickAddParser.Result? {
        if (!enabled || text.isBlank()) return null
        return QuickAddParser.parse(text, LocalDateTime.now()).takeIf {
            it.hasTokens() && it.cleanTitle.isNotBlank()
        }
    }

    private fun renderQuickDateChip() {
        renderParsedDate(quickDateChip, parsedQuickTitle(quickInput.text.toString(), parseQuickTitle)) {
            parseQuickTitle = false
            renderQuickDateChip()
        }
    }

    private fun prayerAnchorLabel(anchor: String): String? {
        val key = anchor.substringBefore(':').uppercase(Locale.ROOT)
        val res = when (key) {
            "FAJR" -> R.string.prayer_after_fajr
            "DHUHR" -> R.string.prayer_after_dhuhr
            "ASR" -> R.string.prayer_after_asr
            "MAGHRIB" -> R.string.prayer_after_maghrib
            "ISHA" -> R.string.prayer_after_isha
            else -> return null
        }
        return getString(res)
    }

    private fun recurrenceShortLabel(rule: String): String? = when (rule.substringBefore(':')) {
        "DAILY" -> getString(R.string.repeat_daily)
        "WEEKLY" -> getString(R.string.repeat_weekly)
        "MONTHLY" -> getString(R.string.repeat_monthly)
        "YEARLY" -> getString(R.string.repeat_yearly)
        "HIJRI_MONTHLY" -> getString(R.string.repeat_hijri_monthly)
        "HIJRI_YEARLY" -> getString(R.string.repeat_hijri_yearly)
        "AFTER_COMPLETE" -> getString(R.string.repeat_after_complete)
        else -> null
    }

    private fun renderParsedDate(target: LinearLayout, parsed: QuickAddParser.Result?, dismiss: () -> Unit) {
        target.removeAllViews()
        if (parsed == null || !parsed.hasTokens()) return
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fun pill(text: String, iconRes: Int, bg: Int = p.greenSoft, fg: Int = p.green) {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(4), dp(10), dp(4))
                background = SahlUi.shape(bg, dp(16))
            }
            if (iconRes != 0) box.addView(SahlUi.icon(this, iconRes, fg, 15), SahlUi.lp(dp(15), dp(15), end = dp(5)))
            box.addView(SahlUi.label(this, text, p, 12.5f, bold = true, color = fg).apply { isSingleLine = true })
            row.addView(box, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(6)))
        }
        parsed.dueDate?.let { date ->
            val dateLabel = Fmt.date(this, date.toEpochDay())
            val time = parsed.dueTime?.toSecondOfDay()?.div(60)
            pill(if (time == null) dateLabel else "$dateLabel ${Fmt.time(this, time)}", R.drawable.ic_calendar)
        }
        recurrenceShortLabel(parsed.recurrenceRule)?.let { pill(it, R.drawable.ic_repeat) }
        prayerAnchorLabel(parsed.prayerAnchor)?.let { pill(it, R.drawable.ic_moon, p.goldSoft, p.gold) }
        parsed.priority?.let { pr -> pill(priorityLabel(pr), R.drawable.ic_flag, p.surfaceAlt, p.priorityColor(pr)) }
        parsed.listName?.let { name ->
            val matched = allLists.firstOrNull { it.name.equals(name, ignoreCase = true) }
            val color = matched?.let { SahlUi.parseColor(it.colorHex, p.green) } ?: p.green
            pill("@${matched?.name ?: name}", R.drawable.ic_list, p.surfaceAlt, color)
        }
        parsed.tags.forEach { tag -> pill("#$tag", R.drawable.ic_tag) }
        row.addView(SahlUi.iconButton(this, R.drawable.ic_close, getString(R.string.keep_raw_title), p, p.muted, dismiss)
            .apply { layoutParams = SahlUi.lp(dp(34), dp(34)) })
        target.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }, SahlUi.lp(bottom = dp(6)))
        SahlUi.applyFont(target)
    }

    private fun showSharedTaskSheet(initialTitle: String, initialNotes: String) {
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val titleField = SahlUi.wrappingField(this, getString(R.string.task_title_hint), p, maxLines = 4).apply {
            setText(initialTitle)
        }
        val notesField = SahlUi.field(this, getString(R.string.task_notes_hint), p, multiline = true).apply {
            minLines = 2
            maxLines = 5
            setText(initialNotes)
        }
        var shareDueDay: Long? = Fmt.today()
        var sharePriority = 0
        var shareListId: String? = null
        val chipsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fun refreshShareChips() {
            chipsRow.removeAllViews()
            val listObj = allLists.firstOrNull { it.id == shareListId }
            chipsRow.addView(SahlUi.chip(
                this, listObj?.name ?: getString(R.string.view_inbox), R.drawable.ic_inbox, p, listObj != null,
                listObj?.let { SahlUi.parseColor(it.colorHex, p.green) },
            ) {
                val opts = listOf(SahlUi.Option(getString(R.string.view_inbox), R.drawable.ic_inbox, shareListId == null) {
                    shareListId = null; refreshShareChips()
                }) + allLists.map { l ->
                    SahlUi.Option(l.name, R.drawable.ic_list, shareListId == l.id, SahlUi.parseColor(l.colorHex, p.green)) {
                        shareListId = l.id; refreshShareChips()
                    }
                }
                SahlUi.optionsSheet(this, getString(R.string.choose_list), opts)
            }, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(8)))
            val dueLbl = shareDueDay?.let { Fmt.date(this, it) } ?: getString(R.string.no_date)
            chipsRow.addView(SahlUi.chip(this, dueLbl, R.drawable.ic_calendar, p, shareDueDay != null) {
                val today = Fmt.today()
                SahlUi.optionsSheet(this, getString(R.string.choose_date), listOf(
                    SahlUi.Option(getString(R.string.today), R.drawable.ic_today, shareDueDay == today, p.gold) { shareDueDay = today; refreshShareChips() },
                    SahlUi.Option(getString(R.string.tomorrow), R.drawable.ic_calendar, shareDueDay == today + 1) { shareDueDay = today + 1; refreshShareChips() },
                    SahlUi.Option(getString(R.string.no_date), R.drawable.ic_close, shareDueDay == null) { shareDueDay = null; refreshShareChips() },
                ))
            }, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(8)))
            chipsRow.addView(SahlUi.chip(
                this, if (sharePriority > 0) priorityLabel(sharePriority) else getString(R.string.choose_priority),
                R.drawable.ic_flag, p, sharePriority > 0, if (sharePriority > 0) p.priorityColor(sharePriority) else null,
            ) {
                SahlUi.optionsSheet(this, getString(R.string.choose_priority), (3 downTo 0).map { pr ->
                    SahlUi.Option(priorityLabel(pr), R.drawable.ic_flag, sharePriority == pr, p.priorityColor(pr)) {
                        sharePriority = pr; refreshShareChips()
                    }
                })
            })
            SahlUi.applyFont(chipsRow)
        }
        refreshShareChips()
        content.addView(titleField, SahlUi.lp(bottom = dp(8)))
        content.addView(notesField, SahlUi.lp(bottom = dp(10)))
        content.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipsRow)
        }, SahlUi.lp(bottom = dp(6)))
        SahlUi.bottomSheet(this, getString(R.string.share_capture_title), content, listOf(
            SahlUi.Action(getString(R.string.cancel)),
            SahlUi.Action(getString(R.string.add_task), primary = true) {
                val cleanTitle = titleField.text?.toString()?.trim().orEmpty()
                if (cleanTitle.isEmpty()) return@Action
                val now = repo.stamp()
                val order = (allTasks.maxOfOrNull { it.sortOrder } ?: 0L) + 1L
                repo.saveTask(Task(
                    id = Ids.uuid(),
                    listId = shareListId,
                    title = cleanTitle,
                    notes = notesField.text?.toString()?.trim().orEmpty(),
                    dueDateEpochDay = shareDueDay,
                    priority = sharePriority,
                    sortOrder = order,
                    createdAt = now,
                    updatedAt = now,
                )) {
                    reload()
                    showBanner(getString(R.string.add_task))
                }
            },
        ))
    }

    private fun showCalendarQuickAdd(epochDay: Long) {
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val field = SahlUi.wrappingField(this, getString(R.string.quick_add_hint), p, maxLines = 4).apply {
            imeOptions = EditorInfo.IME_ACTION_DONE
        }
        content.addView(field, SahlUi.lp(bottom = dp(8)))
        var submitted = false
        fun submit(): Boolean {
            val raw = field.text.toString().trim()
            if (raw.isEmpty() || submitted) return false
            val parsed = parsedQuickTitle(raw, true)
            val now = repo.stamp()
            submitted = true
            repo.saveTask(Task(
                id = Ids.uuid(),
                title = parsed?.cleanTitle ?: raw,
                dueDateEpochDay = parsed?.dueDate?.toEpochDay() ?: epochDay,
                dueTimeMin = parsed?.dueTime?.toSecondOfDay()?.div(60),
                priority = parsed?.priority ?: 0,
                tagsCsv = Tags.join(parsed?.tags.orEmpty()),
                sortOrder = (allTasks.maxOfOrNull { it.sortOrder } ?: 0L) + 1,
                createdAt = now,
                updatedAt = now,
            )) { reload() }
            return true
        }
        val sheet = SahlUi.bottomSheet(this, getString(R.string.cal_add_for_day, Fmt.date(this, epochDay)), content)
        content.addView(SahlUi.pillButton(this, getString(R.string.add_task), true, p) {
            if (submit()) sheet.dismiss() else field.requestFocus()
        }, SahlUi.lp(top = dp(4)))
        SahlUi.applyFont(content)
        field.setOnEditorActionListener { _, action, event ->
            val isDone = action == EditorInfo.IME_ACTION_DONE ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            if (isDone) {
                if (submit()) sheet.dismiss()
                true
            } else false
        }
    }

    private fun showMatrixQuickAdd(quadrant: MatrixQuadrant) {
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val parsedDate = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val field = SahlUi.wrappingField(this, getString(R.string.quick_add_hint), p, maxLines = 4).apply {
            imeOptions = EditorInfo.IME_ACTION_DONE
        }
        content.addView(field, SahlUi.lp(bottom = dp(8)))
        content.addView(parsedDate, SahlUi.lp())
        var parseTitle = true
        var submitted = false
        fun submit(): Boolean {
            val raw = field.text.toString().trim()
            if (raw.isEmpty() || submitted) return false
            val parsed = parsedQuickTitle(raw, parseTitle)
            val today = Fmt.today()
            val dueDay = parsed?.dueDate?.toEpochDay() ?: today.takeIf { quadrant.dueToday }
            val now = repo.stamp()
            submitted = true
            repo.saveTask(Task(Ids.uuid(), title = parsed?.cleanTitle ?: raw,
                dueDateEpochDay = dueDay, dueTimeMin = parsed?.dueTime?.toSecondOfDay()?.div(60),
                priority = quadrant.priority, sortOrder = (allTasks.maxOfOrNull { it.sortOrder } ?: 0L) + 1,
                createdAt = now, updatedAt = now)) { reload() }
            return true
        }
        fun showDate() {
            val parsed = parsedQuickTitle(field.text.toString(), parseTitle)
            renderParsedDate(parsedDate, parsed) {
                parseTitle = false
                showDate()
            }
        }
        watchQuickTitle(field) { text ->
            if (text.isEmpty()) parseTitle = true
            showDate()
        }
        val sheet = SahlUi.bottomSheet(this, getString(R.string.matrix_add_to, getString(quadrant.title)), content)
        content.addView(SahlUi.pillButton(this, getString(R.string.add_task), true, p) {
            if (submit()) sheet.dismiss() else field.requestFocus()
        }, SahlUi.lp(top = dp(4)))
        SahlUi.applyFont(content)
        field.setOnEditorActionListener { _, action, event ->
            val isDone = action == EditorInfo.IME_ACTION_DONE ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            if (isDone) {
                if (submit()) sheet.dismiss()
                true
            } else false
        }
    }

    private fun showTemplates() {
        repo.io({ it.templates() }, { templates ->
            if (!isFinishing && !isDestroyed) showTemplatePicker(templates)
        })
    }

    private fun showTemplatePicker(templates: List<TaskTemplate>) {
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        lateinit var sheet: android.app.Dialog
        if (templates.isEmpty()) content.addView(SahlUi.label(this, getString(R.string.no_templates), p, color = p.muted),
            SahlUi.lp(top = dp(8), bottom = dp(12)))
        templates.forEach { template ->
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            row.addView(SahlUi.sheetRow(this, p, template.name, R.drawable.ic_template) {
                sheet.dismiss()
                repo.instantiateTemplate(template.id, { task ->
                    if (task != null && !isFinishing && !isDestroyed) openTask(task)
                    else if (task == null) showBanner(getString(R.string.template_unavailable))
                }, { showBanner(getString(R.string.template_unavailable)) })
            }, SahlUi.lp(0, WRAP_CONTENT, 1f))
            row.addView(SahlUi.iconButton(this, R.drawable.ic_delete, getString(R.string.delete_template, template.name), p, p.red) {
                sheet.dismiss()
                SahlUi.bottomSheet(this, getString(R.string.delete_template, template.name),
                    SahlUi.label(this, getString(R.string.delete_template_msg), p),
                    actions = listOf(
                        SahlUi.Action(getString(R.string.cancel), onClick = { showTemplates() }),
                        SahlUi.Action(getString(R.string.delete), primary = true, danger = true) {
                            repo.io({ it.deleteTemplate(template.id) }, { showTemplates() })
                        },
                    ))
            })
            content.addView(row)
        }
        sheet = SahlUi.bottomSheet(this, getString(R.string.from_template), content)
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
        if (next) SahlSound.playComplete(this)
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

    private fun openTask(task: Task) {
        startActivity(Intent(this, TaskDetailActivity::class.java).putExtra(TaskDetailActivity.EXTRA_TASK_ID, task.id))
    }

    private fun toggleSelection(task: Task) {
        if (!selectedTaskIds.add(task.id)) selectedTaskIds.remove(task.id)
        renderHeader()
        renderBatchBar()
        adapter.notifyDataSetChanged()
        updateBackState()
    }

    private fun clearSelection() {
        selectedTaskIds.clear()
        renderHeader()
        renderBatchBar()
        adapter.notifyDataSetChanged()
        updateBackState()
    }

    private fun renderBatchBar() {
        batchBar.removeAllViews()
        batchBar.visibility = if (selectedTaskIds.isEmpty()) View.GONE else View.VISIBLE
        if (selectedTaskIds.isEmpty()) return
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(SahlUi.label(this, getString(R.string.batch_selected,
            Fmt.number(this, selectedTaskIds.size)), p, 16f, bold = true), SahlUi.lp(0, WRAP_CONTENT, 1f, start = dp(8)))
        header.addView(SahlUi.iconButton(this, R.drawable.ic_close, getString(R.string.close), p) { clearSelection() })
        batchBar.addView(header)

        val actions = LinearLayout(this)
        fun action(label: Int, icon: Int, run: () -> Unit) {
            actions.addView(SahlUi.chip(this, getString(label), icon, p, onClick = run),
                SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(6)))
        }
        action(R.string.batch_select_all, R.drawable.ic_done_all) {
            selectedTaskIds.addAll(visibleTasks.map { it.id })
            renderBatchBar()
            adapter.notifyDataSetChanged()
        }
        if (currentView != SmartView.TRASH) {
            if (currentView != SmartView.COMPLETED) {
                action(R.string.mark_complete, R.drawable.ic_check) { applyBatch(TaskRepo.BatchEdit.Complete) }
            }
            action(R.string.batch_reschedule, R.drawable.ic_calendar) { showBatchReschedule() }
            action(R.string.batch_move, R.drawable.ic_list) { showBatchMove() }
        }
        action(R.string.delete, R.drawable.ic_delete) { confirmBatchDelete() }
        batchBar.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(actions)
        })
        SahlUi.applyFont(batchBar)
    }

    private fun applyBatch(edit: TaskRepo.BatchEdit) {
        val ids = selectedTaskIds.toSet()
        if (edit is TaskRepo.BatchEdit.Complete && ids.isNotEmpty()) SahlSound.playComplete(this)
        clearSelection()
        repo.editTasks(ids, edit) { reload() }
    }

    private fun showBatchReschedule() {
        val today = Fmt.today()
        fun dateOption(label: Int, icon: Int, day: Long) =
            SahlUi.Option(getString(label), icon) { applyBatch(TaskRepo.BatchEdit.Reschedule(day)) }
        SahlUi.optionsSheet(this, getString(R.string.batch_reschedule), listOf(
            dateOption(R.string.today, R.drawable.ic_today, today),
            dateOption(R.string.tomorrow, R.drawable.ic_calendar, today + 1),
            dateOption(R.string.next_week, R.drawable.ic_week, today + 7),
            SahlUi.Option(getString(R.string.pick_date), R.drawable.ic_calendar) {
                val date = LocalDate.ofEpochDay(today)
                DatePickerDialog(this, { _, year, month, day ->
                    applyBatch(TaskRepo.BatchEdit.Reschedule(LocalDate.of(year, month + 1, day).toEpochDay()))
                }, date.year, date.monthValue - 1, date.dayOfMonth).show()
            },
        ))
    }

    private fun showBatchMove() {
        val lists = listOf(null to getString(R.string.view_inbox)) + allLists.map { it.id to it.name }
        SahlUi.optionsSheet(this, getString(R.string.batch_move), lists.map { (id, name) ->
            SahlUi.Option(name, if (id == null) R.drawable.ic_inbox else R.drawable.ic_list) {
                applyBatch(TaskRepo.BatchEdit.Move(id))
            }
        })
    }

    private fun confirmBatchDelete() {
        val permanently = currentView == SmartView.TRASH
        val title = getString(if (permanently) R.string.delete_forever else R.string.move_to_trash)
        val message = getString(if (permanently) R.string.batch_delete_forever_msg else R.string.batch_trash_msg)
        SahlUi.bottomSheet(this, title, SahlUi.label(this, message, p), listOf(
            SahlUi.Action(getString(R.string.cancel)),
            SahlUi.Action(title, primary = true, danger = true) { applyBatch(TaskRepo.BatchEdit.Delete(permanently)) },
        ))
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
            if (t.isCompleted) null else SahlUi.Option(getString(R.string.start_focus), R.drawable.ic_focus_timer, tint = p.green) {
                startActivity(Intent(this, FocusActivity::class.java).putExtra(FocusActivity.EXTRA_TASK_ID, t.id))
            },
            if (t.isCompleted) null else SahlUi.Option(getString(R.string.quick_reschedule), R.drawable.ic_calendar, tint = p.gold) {
                showQuickRescheduleSheet(t)
            },
            if (t.isCompleted) null else SahlUi.Option(
                getString(if (t.isPinnedToTop) R.string.unpin_from_top else R.string.pin_to_top),
                R.drawable.ic_pin, tint = p.gold,
            ) { repo.setPinnedToTop(t.id, !t.isPinnedToTop) { reload() } },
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

    private fun showQuickRescheduleSheet(t: Task) {
        val today = Fmt.today()
        fun applyDay(day: Long?) {
            val prev = t.dueDateEpochDay
            repo.saveTask(t.copy(dueDateEpochDay = day, dueTimeMin = if (day == null) null else t.dueTimeMin)) {
                reload()
                val lbl = day?.let { Fmt.date(this, it) } ?: getString(R.string.no_date)
                showBanner(getString(R.string.task_rescheduled_msg, lbl), getString(R.string.undo)) {
                    repo.saveTask(t.copy(dueDateEpochDay = prev, dueTimeMin = t.dueTimeMin)) { reload() }
                }
            }
        }
        SahlUi.optionsSheet(this, t.title, listOf(
            SahlUi.Option(getString(R.string.today), R.drawable.ic_today, t.dueDateEpochDay == today, p.gold) { applyDay(today) },
            SahlUi.Option(getString(R.string.tomorrow), R.drawable.ic_calendar, t.dueDateEpochDay == today + 1) { applyDay(today + 1) },
            SahlUi.Option(getString(R.string.next_week), R.drawable.ic_week, t.dueDateEpochDay == today + 7) { applyDay(today + 7) },
            SahlUi.Option(getString(R.string.pick_date), R.drawable.ic_calendar) {
                val base = LocalDate.ofEpochDay(t.dueDateEpochDay ?: today)
                DatePickerDialog(this, { _, y, m, d ->
                    applyDay(LocalDate.of(y, m + 1, d).toEpochDay())
                }, base.year, base.monthValue - 1, base.dayOfMonth).show()
            },
            SahlUi.Option(getString(R.string.no_date), R.drawable.ic_close, t.dueDateEpochDay == null) { applyDay(null) },
            SahlUi.Option(getString(R.string.start_focus), R.drawable.ic_focus_timer, tint = p.green) {
                startActivity(Intent(this, FocusActivity::class.java).putExtra(FocusActivity.EXTRA_TASK_ID, t.id))
            },
        ))
    }

    private fun toggleInlineChecklist(taskId: String) {
        if (!expandedChecklistTaskIds.add(taskId)) {
            expandedChecklistTaskIds.remove(taskId)
            adapter.notifyDataSetChanged()
            return
        }
        repo.io({ it.checklist(taskId) }, { items ->
            if (!isDestroyed) {
                checklistCache[taskId] = items
                adapter.notifyDataSetChanged()
            }
        })
    }

    private fun sectionTitleAndColor(section: TaskPowerFeatures.Section): Pair<String, Int> = when (section) {
        TaskPowerFeatures.Section.PINNED -> getString(R.string.section_pinned) to p.gold
        TaskPowerFeatures.Section.OVERDUE -> getString(R.string.section_overdue) to p.red
        TaskPowerFeatures.Section.TODAY -> getString(R.string.section_today) to p.gold
        TaskPowerFeatures.Section.TOMORROW -> getString(R.string.section_tomorrow) to p.green
        TaskPowerFeatures.Section.THIS_WEEK -> getString(R.string.section_this_week) to p.green
        TaskPowerFeatures.Section.LATER -> getString(R.string.section_later) to p.muted
        TaskPowerFeatures.Section.NO_DATE -> getString(R.string.section_no_date) to p.muted
        TaskPowerFeatures.Section.PRIORITY_HIGH -> getString(R.string.priority_high) to p.red
        TaskPowerFeatures.Section.PRIORITY_MEDIUM -> getString(R.string.priority_medium) to p.orange
        TaskPowerFeatures.Section.PRIORITY_LOW -> getString(R.string.priority_low) to p.blue
        TaskPowerFeatures.Section.PRIORITY_NONE -> getString(R.string.priority_none) to p.muted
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

        @android.annotation.SuppressLint("ClickableViewAccessibility")
        override fun getView(pos: Int, convertView: View?, parent: ViewGroup): View {
            val t = visibleTasks[pos]
            val today = Fmt.today()
            val selected = t.id in selectedTaskIds
            val wrap = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(3), 0, dp(3))
            }

            // Grouped section header above the first task of each section
            val section = TaskPowerFeatures.sectionFor(t, currentView, sortMode, today)
            val prevSection = if (pos > 0) TaskPowerFeatures.sectionFor(visibleTasks[pos - 1], currentView, sortMode, today) else null
            if (section != null && section != prevSection && visibleTasks.size > 1) {
                val countInSection = visibleTasks.count { TaskPowerFeatures.sectionFor(it, currentView, sortMode, today) == section }
                val (secLabel, secColor) = sectionTitleAndColor(section)
                val secHeader = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(4), if (pos == 0) dp(2) else dp(10), dp(4), dp(4))
                }
                secHeader.addView(View(this@MainActivity).apply { background = SahlUi.oval(secColor) },
                    SahlUi.lp(dp(7), dp(7), end = dp(7)))
                secHeader.addView(SahlUi.label(this@MainActivity, secLabel, p, 12.5f, bold = true, color = secColor),
                    SahlUi.lp(0, WRAP_CONTENT, 1f))
                secHeader.addView(SahlUi.label(this@MainActivity, Fmt.number(this@MainActivity, countInSection), p, 11.5f, bold = true, color = p.muted))
                wrap.addView(secHeader, SahlUi.lp())
            }

            val cardContainer = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                background = SahlUi.shape(if (selected) p.greenSoft else p.surface,
                    dp(16), dp(1), if (selected) p.green else p.ring)
            }

            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(11), dp(10), dp(11))
                background = SahlUi.ripple(null, p.green, dp(16))
                isActivated = selected
                isClickable = true; isFocusable = true
                setOnClickListener {
                    if (selectedTaskIds.isNotEmpty()) toggleSelection(t)
                    else if (t.trashedAt > 0) showTaskMenu(t)
                    else openTask(t)
                }
                setOnLongClickListener { toggleSelection(t); true }
            }

            // Subtle start-edge priority accent strip
            if (t.priority > 0 && !t.isCompleted && t.trashedAt == 0L) {
                row.addView(View(this@MainActivity).apply {
                    background = SahlUi.shape(p.priorityColor(t.priority), dp(3))
                }, SahlUi.lp(dp(4), dp(34), end = dp(6)))
            }

            if (t.trashedAt == 0L) {
                val ringColor = if (t.isCompleted) p.green else p.priorityColor(t.priority)
                val checkHit = FrameLayout(this@MainActivity).apply {
                    isClickable = true; isFocusable = true
                    contentDescription = getString(when {
                        selected -> R.string.batch_deselect_task
                        selectedTaskIds.isNotEmpty() -> R.string.batch_select_task
                        t.isCompleted -> R.string.mark_active
                        else -> R.string.mark_complete
                    })
                    setOnClickListener {
                        SahlUi.haptic(it, confirm = !t.isCompleted)
                        if (selectedTaskIds.isNotEmpty()) toggleSelection(t) else toggleComplete(t)
                    }
                    setOnLongClickListener { toggleSelection(t); true }
                }
                val circle = FrameLayout(this@MainActivity).apply {
                    val checked = selected || (selectedTaskIds.isEmpty() && t.isCompleted)
                    background = if (checked) SahlUi.oval(p.green) else SahlUi.oval(Color.TRANSPARENT, dp(2), ringColor)
                }
                if (selected || (selectedTaskIds.isEmpty() && t.isCompleted)) {
                    circle.addView(SahlUi.icon(this@MainActivity, R.drawable.ic_check, Color.WHITE, 16),
                        FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
                }
                checkHit.addView(circle, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
                row.addView(checkHit, SahlUi.lp(dp(38), dp(38), end = dp(6)))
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

            // Metadata line: due date, prayer anchor, repeat, interactive checklist pill, list, tag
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
            prayerAnchorLabel(t.prayerAnchor)?.let { pLbl ->
                meta.addView(SahlUi.icon(this@MainActivity, R.drawable.ic_moon, p.gold, 13), SahlUi.lp(dp(13), dp(13), end = dp(3)))
                meta.addView(SahlUi.label(this@MainActivity, pLbl, p, 12f, color = p.gold).apply { isSingleLine = true },
                    SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(8)))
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
                    val isExpanded = t.id in expandedChecklistTaskIds
                    val checkPill = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(6), dp(2), dp(6), dp(2))
                        background = SahlUi.ripple(
                            SahlUi.shape(if (isExpanded) p.greenSoft else p.surfaceAlt, dp(10), dp(1), if (isExpanded) p.green else p.ring),
                            p.green, dp(10),
                        )
                        isClickable = true; isFocusable = true
                        contentDescription = getString(R.string.checklist_expand_desc)
                        tag = "checklist_toggle:${t.id}"
                        setOnClickListener { toggleInlineChecklist(t.id) }
                    }
                    checkPill.addView(SahlUi.icon(this@MainActivity, R.drawable.ic_done_all, fg, 13), SahlUi.lp(dp(13), dp(13), end = dp(3)))
                    checkPill.addView(SahlUi.label(this@MainActivity, getString(R.string.checklist_progress_fmt, done, total), p, 12f, bold = done == total || isExpanded, color = fg))
                    checkPill.addView(SahlUi.icon(this@MainActivity, if (isExpanded) R.drawable.ic_up else R.drawable.ic_down, fg, 14),
                        SahlUi.lp(dp(14), dp(14), start = dp(2)))
                    meta.addView(checkPill, SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(8)))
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
            if (t.imagePaths.isNotEmpty()) {
                meta.addView(SahlUi.icon(this@MainActivity, R.drawable.ic_image, p.muted, 14).apply {
                    contentDescription = getString(R.string.task_attachments_count_desc, Fmt.number(this@MainActivity, t.imagePaths.size))
                }, SahlUi.lp(dp(14), dp(14), end = dp(3)))
                meta.addView(SahlUi.label(this@MainActivity, Fmt.number(this@MainActivity, t.imagePaths.size), p, 12f, color = p.muted),
                    SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(8)))
                hasMeta = true
            }
            if (hasMeta) col.addView(meta, SahlUi.lp(top = dp(5)))
            row.addView(col, SahlUi.lp(0, WRAP_CONTENT, 1f))

            if (t.imagePaths.isNotEmpty() && selectedTaskIds.isEmpty() && t.trashedAt == 0L) {
                val previewName = t.imagePaths.first()
                val thumbSize = dp(40)
                val thumb = ImageView(this@MainActivity).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = SahlUi.shape(p.surfaceAlt, dp(8), dp(1), p.ring)
                    clipToOutline = true
                    tag = previewName
                    contentDescription = getString(R.string.attachments_title)
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        startActivity(TaskImageViewerActivity.intent(this@MainActivity, t.imagePaths, 0, allowDelete = false))
                    }
                    val cached = TaskImages.getCachedThumbnail(previewName, thumbSize * 2)
                    if (cached != null) setImageBitmap(cached)
                    else repo.io({ TaskImages.decodeThumbnail(applicationContext, previewName, thumbSize * 2) }, { bmp ->
                        if (!isDestroyed && tag == previewName && bmp != null) setImageBitmap(bmp)
                    })
                }
                row.addView(thumb, SahlUi.lp(thumbSize, thumbSize, start = dp(8)))
            }

            if (t.isPinnedToTop && !t.isCompleted && t.trashedAt == 0L) {
                row.addView(SahlUi.icon(this@MainActivity, R.drawable.ic_pin, p.gold, 16).apply {
                    contentDescription = getString(R.string.pinned_to_top)
                }, SahlUi.lp(dp(16), dp(16), start = dp(6)))
            }
            if (selectedTaskIds.isEmpty() && t.trashedAt == 0L) {
                row.addView(SahlUi.iconButton(this@MainActivity, R.drawable.ic_more, getString(R.string.more), p, p.muted) {
                    showTaskMenu(t)
                })
            }
            if (selectedTaskIds.isEmpty() && t.trashedAt > 0) {
                row.addView(SahlUi.iconButton(this@MainActivity, R.drawable.ic_restore, getString(R.string.restore), p, p.green) {
                    repo.restoreTask(t.id) { reload(); showBanner(getString(R.string.task_restored_msg)) }
                })
                row.addView(SahlUi.iconButton(this@MainActivity, R.drawable.ic_delete, getString(R.string.delete_forever), p, p.red) {
                    SahlUi.confirm(this@MainActivity, getString(R.string.delete_forever), getString(R.string.delete_forever_msg),
                        getString(R.string.delete), danger = true) { repo.deleteForever(t.id) { reload() } }
                })
            }

            cardContainer.addView(row, SahlUi.lp())

            // Inline expandable checklist directly inside the task card
            if (t.id in expandedChecklistTaskIds && t.trashedAt == 0L) {
                val subItems = checklistCache[t.id].orEmpty()
                if (subItems.isNotEmpty()) {
                    cardContainer.addView(View(this@MainActivity).apply { setBackgroundColor(p.ring) },
                        SahlUi.lp(MATCH_PARENT, dp(1), start = dp(12), end = dp(12)))
                    val subCol = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(14), dp(6), dp(14), dp(10))
                        tag = "inline_checklist:${t.id}"
                    }
                    subItems.forEach { item ->
                        val subRow = LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(dp(4), dp(5), dp(4), dp(5))
                            background = SahlUi.ripple(null, p.green, dp(10))
                            isClickable = true; isFocusable = true
                            setOnClickListener {
                                SahlUi.haptic(it, confirm = !item.isDone)
                                val updated = item.copy(isDone = !item.isDone, updatedAt = repo.stamp())
                                checklistCache[t.id] = subItems.map { old -> if (old.id == item.id) updated else old }
                                repo.saveItem(updated) { reload() }
                                adapter.notifyDataSetChanged()
                            }
                        }
                        val subCircle = FrameLayout(this@MainActivity).apply {
                            background = if (item.isDone) SahlUi.oval(p.green) else SahlUi.oval(Color.TRANSPARENT, dp(2), p.muted)
                            if (item.isDone) addView(
                                SahlUi.icon(this@MainActivity, R.drawable.ic_check, Color.WHITE, 12),
                                FrameLayout.LayoutParams(dp(12), dp(12), Gravity.CENTER),
                            )
                        }
                        subRow.addView(subCircle, SahlUi.lp(dp(18), dp(18), end = dp(10)))
                        subRow.addView(SahlUi.label(this@MainActivity, item.text, p, 13.5f, color = if (item.isDone) p.muted else p.ink).apply {
                            if (item.isDone) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                            maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                        }, SahlUi.lp(0, WRAP_CONTENT, 1f))
                        subCol.addView(subRow, SahlUi.lp())
                    }
                    cardContainer.addView(subCol, SahlUi.lp())
                }
            }

            // Swipe-to-complete (toward END) & swipe-to-reschedule (toward START)
            if (selectedTaskIds.isEmpty() && t.trashedAt == 0L) {
                val swipeFrame = FrameLayout(this@MainActivity)
                val bgComplete = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL or Gravity.START
                    setPadding(dp(18), 0, dp(18), 0)
                    background = SahlUi.shape(p.green, dp(16))
                    visibility = View.INVISIBLE
                    addView(SahlUi.icon(this@MainActivity, R.drawable.ic_check, Color.WHITE, 22), SahlUi.lp(dp(22), dp(22), end = dp(8)))
                    addView(SahlUi.label(this@MainActivity, getString(R.string.swipe_complete_hint), p, 14f, bold = true, color = Color.WHITE))
                }
                val bgReschedule = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL or Gravity.END
                    setPadding(dp(18), 0, dp(18), 0)
                    background = SahlUi.shape(p.gold, dp(16))
                    visibility = View.INVISIBLE
                    addView(SahlUi.label(this@MainActivity, getString(R.string.swipe_reschedule_hint), p, 14f, bold = true, color = Color.WHITE),
                        SahlUi.lp(WRAP_CONTENT, WRAP_CONTENT, end = dp(8)))
                    addView(SahlUi.icon(this@MainActivity, R.drawable.ic_calendar, Color.WHITE, 22), SahlUi.lp(dp(22), dp(22)))
                }
                swipeFrame.addView(bgComplete, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                swipeFrame.addView(bgReschedule, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                swipeFrame.addView(cardContainer, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

                val touchSlop = ViewConfiguration.get(this@MainActivity).scaledTouchSlop
                val threshold = dp(76).toFloat()
                val maxSlide = dp(120).toFloat()
                val rtl = SahlUi.isArabic(this@MainActivity)
                var downX = 0f
                var downY = 0f
                var swiping = false
                var ticked = false

                row.setOnTouchListener { v, ev ->
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            downX = ev.rawX; downY = ev.rawY; swiping = false; ticked = false
                            false
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dx = ev.rawX - downX
                            val dy = ev.rawY - downY
                            if (!swiping && abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.4f) {
                                swiping = true
                                v.parent?.requestDisallowInterceptTouchEvent(true)
                                listView.requestDisallowInterceptTouchEvent(true)
                            }
                            if (swiping) {
                                val clamped = dx.coerceIn(-maxSlide, maxSlide)
                                cardContainer.translationX = clamped
                                val towardEnd = if (rtl) clamped < 0f else clamped > 0f
                                bgComplete.visibility = if (towardEnd) View.VISIBLE else View.INVISIBLE
                                bgReschedule.visibility = if (!towardEnd) View.VISIBLE else View.INVISIBLE
                                val crossed = abs(clamped) >= threshold
                                if (crossed && !ticked) {
                                    ticked = true
                                    SahlUi.haptic(cardContainer)
                                } else if (!crossed) {
                                    ticked = false
                                }
                                true
                            } else false
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            if (swiping) {
                                val tx = cardContainer.translationX
                                val triggered = ev.actionMasked == MotionEvent.ACTION_UP && abs(tx) >= threshold
                                val towardEnd = if (rtl) tx < 0f else tx > 0f
                                cardContainer.animate().translationX(0f).setDuration(180L).withEndAction {
                                    bgComplete.visibility = View.INVISIBLE
                                    bgReschedule.visibility = View.INVISIBLE
                                }.start()
                                swiping = false
                                listView.requestDisallowInterceptTouchEvent(false)
                                if (triggered) {
                                    SahlUi.haptic(cardContainer, confirm = true)
                                    if (towardEnd) toggleComplete(t) else showQuickRescheduleSheet(t)
                                }
                                true
                            } else false
                        }
                        else -> false
                    }
                }
                wrap.addView(swipeFrame, SahlUi.lp())
            } else {
                wrap.addView(cardContainer, SahlUi.lp())
            }

            SahlUi.applyFont(wrap)
            return wrap
        }
    }
}
