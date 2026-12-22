import {
  COLLECTIONS,
  signInWithGoogle,
  consumeRedirectResult,
  signOutUser,
  subscribeAuth,
  subscribeUserCollection,
  upsertUserDoc,
} from './firebase.js';
import {
  t,
  getStoredLang,
  applyLangToDocument,
  getDayLabels,
  formatTimeDisplay,
  formatShortDate,
  formatFullDate,
  formatRecurrenceLabel,
} from './i18n.js';
import {
  HABIT_COLORS,
  todayIso,
  addDaysIso,
  daysBetweenIso,
  generateUuid,
  normalizeTask,
  normalizeHabit,
  normalizeHabitLog,
  habitLogDocId,
  isActiveTask,
  isInboxTask,
  matchesSearch,
  sortDueTasks,
  partitionTodayAndOverdue,
  groupUpcomingTasks,
  sortCompletedTasks,
  extractCategories,
  computeNextDueDate,
  habitTargetCount,
  isHabitScheduled,
  isHabitLogCompleted,
  getSevenDayWindow,
  computeHabitStats,
} from './engine.js';

// ------------------------------------------------------------------ App State

const state = {
  user: null,
  lang: getStoredLang(),
  theme: localStorage.getItem('sahl_theme') === 'light' ? 'light' : 'dark',
  view: initialViewFromHash(),
  selectedCategory: null, // lowercase category key when view === 'category'
  overdueOrder: localStorage.getItem('sahl_overdue_order') === 'oldest' ? 'oldest' : 'closest',
  searchQuery: '',

  tasks: [],
  habits: [],
  habitLogs: [],

  selectedTaskId: null,
  editingHabitId: null, // null = closed, 'NEW' = creating habit, else habit.id
  inspectorMode: null, // 'task' | 'habit' | null

  // Habits view state
  habitSelectedDate: todayIso(),
  habitWindowEnd: todayIso(),
  openNoteHabitId: null,
  showArchivedHabits: false,

  // Sync status
  online: navigator.onLine,
  syncMeta: {
    tasks: { loaded: false, fromCache: true, hasPendingWrites: false, error: false },
    habits: { loaded: false, fromCache: true, hasPendingWrites: false, error: false },
    habitLogs: { loaded: false, fromCache: true, hasPendingWrites: false, error: false },
  },

  // Notifications
  notificationsEnabled: localStorage.getItem('sahl_notifications_enabled') === '1',
  notifTimerId: null,

  // Focus Timer (Pomodoro)
  focus: {
    presetMin: 25,
    remainingSec: 25 * 60,
    running: false,
    endTimeMs: 0,
    intervalId: null,
    popoverOpen: false,
    linkedTaskId: null,
  },

  // Quick Add category combobox
  qaCatOpen: false,
  qaCatActiveIdx: -1,

  unsubs: [],
  deferredInstallPrompt: null,
};

function initialViewFromHash() {
  const h = (location.hash || '').replace('#', '').toLowerCase();
  if (['inbox', 'today', 'upcoming', 'all', 'completed', 'habits'].includes(h)) return h;
  return 'today';
}

// ------------------------------------------------------------------ DOM Refs

const dom = {
  bootScreen: document.getElementById('bootScreen'),
  authScreen: document.getElementById('authScreen'),
  appShell: document.getElementById('appShell'),
  googleSignInBtn: document.getElementById('googleSignInBtn'),
  googleSignInLabel: document.getElementById('googleSignInLabel'),
  authError: document.getElementById('authError'),
  authLangBtn: document.getElementById('authLangBtn'),
  authThemeBtn: document.getElementById('authThemeBtn'),

  sidebar: document.getElementById('sidebar'),
  sidebarBackdrop: document.getElementById('sidebarBackdrop'),
  openSidebarBtn: document.getElementById('openSidebarBtn'),
  closeSidebarBtn: document.getElementById('closeSidebarBtn'),
  syncPill: document.getElementById('syncPill'),
  syncPillText: document.getElementById('syncPillText'),
  categoriesSection: document.getElementById('categoriesSection'),
  categoriesList: document.getElementById('categoriesList'),
  installPwaBtn: document.getElementById('installPwaBtn'),
  themeToggleBtn: document.getElementById('themeToggleBtn'),
  themeToggleLabel: document.getElementById('themeToggleLabel'),
  langToggleBtn: document.getElementById('langToggleBtn'),
  userAvatar: document.getElementById('userAvatar'),
  userName: document.getElementById('userName'),
  userEmail: document.getElementById('userEmail'),
  signOutBtn: document.getElementById('signOutBtn'),

  countInbox: document.getElementById('countInbox'),
  countToday: document.getElementById('countToday'),
  countUpcoming: document.getElementById('countUpcoming'),
  countAll: document.getElementById('countAll'),
  countCompleted: document.getElementById('countCompleted'),
  countHabits: document.getElementById('countHabits'),

  viewTitle: document.getElementById('viewTitle'),
  viewSubtitle: document.getElementById('viewSubtitle'),
  searchInput: document.getElementById('searchInput'),
  clearSearchBtn: document.getElementById('clearSearchBtn'),
  focusTimerWrap: document.getElementById('focusTimerWrap'),
  focusTimerPill: document.getElementById('focusTimerPill'),
  focusTimerDisplay: document.getElementById('focusTimerDisplay'),
  focusPopover: document.getElementById('focusPopover'),
  focusPopoverClock: document.getElementById('focusPopoverClock'),
  focusLinkedTask: document.getElementById('focusLinkedTask'),
  focusLinkedTaskTitle: document.getElementById('focusLinkedTaskTitle'),
  focusClearTaskBtn: document.getElementById('focusClearTaskBtn'),
  focusPlayPauseBtn: document.getElementById('focusPlayPauseBtn'),
  focusPlayIcon: document.getElementById('focusPlayIcon'),
  focusPlayLabel: document.getElementById('focusPlayLabel'),
  focusResetBtn: document.getElementById('focusResetBtn'),
  notifToggleBtn: document.getElementById('notifToggleBtn'),
  notifIconSlot: document.getElementById('notifIconSlot'),
  notifLabel: document.getElementById('notifLabel'),
  overdueSortBtn: document.getElementById('overdueSortBtn'),
  overdueSortLabel: document.getElementById('overdueSortLabel'),
  newHabitHeaderBtn: document.getElementById('newHabitHeaderBtn'),

  quickAddSection: document.getElementById('quickAddSection'),
  quickAddForm: document.getElementById('quickAddForm'),
  qaTitle: document.getElementById('qaTitle'),
  qaDate: document.getElementById('qaDate'),
  qaTime: document.getElementById('qaTime'),
  qaPriority: document.getElementById('qaPriority'),
  qaRecurrence: document.getElementById('qaRecurrence'),
  qaCategoryWrap: document.getElementById('qaCategoryWrap'),
  qaCategory: document.getElementById('qaCategory'),
  qaCategoryToggleBtn: document.getElementById('qaCategoryToggleBtn'),
  qaCategoryMenu: document.getElementById('qaCategoryMenu'),
  categoryDatalist: document.getElementById('categoryDatalist'),
  qaNotesToggleBtn: document.getElementById('qaNotesToggleBtn'),
  qaNotesWrap: document.getElementById('qaNotesWrap'),
  qaNotes: document.getElementById('qaNotes'),

  tasksContainer: document.getElementById('tasksContainer'),
  habitsContainer: document.getElementById('habitsContainer'),

  inspector: document.getElementById('inspector'),
  inspectorBackdrop: document.getElementById('inspectorBackdrop'),
  inspectorTitle: document.getElementById('inspectorTitle'),
  inspectorBody: document.getElementById('inspectorBody'),
  closeInspectorBtn: document.getElementById('closeInspectorBtn'),

  toastHost: document.getElementById('toastHost'),
  metaThemeColor: document.getElementById('metaThemeColor'),
};

// ------------------------------------------------------------------ Helpers

function esc(str) {
  return String(str ?? '')
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;')
    .replaceAll("'", '&#39;');
}

function showToast(message, opts = null) {
  const hasUndo = opts && typeof opts.onUndo === 'function';
  const durationMs = opts?.durationMs || (hasUndo ? 5000 : 2400);

  const el = document.createElement('div');
  el.className = hasUndo ? 'toast has-undo' : 'toast';

  const textSpan = document.createElement('span');
  textSpan.textContent = message;
  el.appendChild(textSpan);

  let dismissed = false;
  let timerId = null;
  const dismiss = () => {
    if (dismissed) return;
    dismissed = true;
    clearTimeout(timerId);
    el.style.opacity = '0';
    el.style.transition = 'opacity 0.2s';
    setTimeout(() => el.remove(), 220);
  };

  if (hasUndo) {
    const btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'toast-undo-btn';
    btn.textContent = opts.undoLabel || tr('undoAction');
    btn.addEventListener('click', async () => {
      btn.disabled = true;
      dismiss();
      try {
        await opts.onUndo();
        showToast(tr('toastUndone'));
      } catch (err) {
        console.warn('[SahlTasks] Undo failed:', err);
      }
    });
    el.appendChild(btn);

    const progress = document.createElement('div');
    progress.className = 'toast-progress';
    progress.style.animationDuration = `${durationMs}ms`;
    el.appendChild(progress);
  }

  dom.toastHost.appendChild(el);
  timerId = setTimeout(dismiss, durationMs);
}

function playChime(kind = 'reminder') {
  try {
    const AudioCtx = window.AudioContext || window.webkitAudioContext;
    if (!AudioCtx) return;
    const ctx = new AudioCtx();
    const now = ctx.currentTime;
    const notes = kind === 'focus' ? [523.25, 659.25, 783.99] : [587.33, 880];
    notes.forEach((freq, i) => {
      const osc = ctx.createOscillator();
      const gain = ctx.createGain();
      osc.type = 'sine';
      osc.frequency.setValueAtTime(freq, now + i * 0.16);
      gain.gain.setValueAtTime(0.0001, now + i * 0.16);
      gain.gain.exponentialRampToValueAtTime(0.11, now + i * 0.16 + 0.03);
      gain.gain.exponentialRampToValueAtTime(0.0001, now + i * 0.16 + 0.55);
      osc.connect(gain);
      gain.connect(ctx.destination);
      osc.start(now + i * 0.16);
      osc.stop(now + i * 0.16 + 0.6);
    });
    setTimeout(() => ctx.close().catch(() => {}), 1400);
  } catch {
    // Audio playback blocked or unavailable
  }
}

function bellSvg(enabled) {
  if (enabled) {
    return `<svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M18 8A6 6 0 0 0 6 8c0 7-3 9-3 9h18s-3-2-3-9"/><path d="M13.73 21a2 2 0 0 1-3.46 0"/></svg>`;
  }
  return `<svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M13.73 21a2 2 0 0 1-3.46 0"/><path d="M18.63 13A17.89 17.89 0 0 1 18 8"/><path d="M6.26 6.26A5.86 5.86 0 0 0 6 8c0 7-3 9-3 9h14"/><path d="M18 8a6 6 0 0 0-9.33-5"/><line x1="1" y1="1" x2="23" y2="23"/></svg>`;
}

function playSvg() {
  return `<svg viewBox="0 0 24 24" width="14" height="14" fill="currentColor"><polygon points="6 4 20 12 6 20 6 4"/></svg>`;
}

function pauseSvg() {
  return `<svg viewBox="0 0 24 24" width="14" height="14" fill="currentColor"><rect x="6" y="4" width="4" height="16" rx="1"/><rect x="14" y="4" width="4" height="16" rx="1"/></svg>`;
}

function repeatSvg() {
  return `<svg class="inline-meta-icon" viewBox="0 0 24 24" width="11" height="11" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><polyline points="17 1 21 5 17 9"/><path d="M3 11V9a4 4 0 0 1 4-4h14"/><polyline points="7 23 3 19 7 15"/><path d="M21 13v2a4 4 0 0 1-4 4H3"/></svg>`;
}

function flameSvg() {
  return `<svg class="inline-meta-icon" viewBox="0 0 24 24" width="12" height="12" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><path d="M12 2c.5 4-2 6-2 10a4 4 0 0 0 8 0c0-2.5-1.5-4.5-2-6-1 1.5-2 2-2 2s1-3-2-6z"/><path d="M7.5 14.5A4.5 4.5 0 0 0 12 20a4.5 4.5 0 0 0 4.5-4.5"/></svg>`;
}

function clockSvg() {
  return `<svg class="inline-meta-icon" viewBox="0 0 24 24" width="12" height="12" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="9"/><polyline points="12 7 12 12 15.5 14"/></svg>`;
}

function tr(key, vars) {
  return t(state.lang, key, vars);
}

function sunSvg() {
  return `<svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><circle cx="12" cy="12" r="4"/><path d="M12 2v2M12 20v2M4.93 4.93l1.41 1.41M17.66 17.66l1.41 1.41M2 12h2M20 12h2M6.34 17.66l-1.41 1.41M19.07 4.93l-1.41 1.41"/></svg>`;
}

function moonSvg() {
  return `<svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z"/></svg>`;
}

function applyTheme() {
  document.documentElement.dataset.theme = state.theme;
  localStorage.setItem('sahl_theme', state.theme);
  dom.metaThemeColor.setAttribute('content', state.theme === 'dark' ? '#091E18' : '#F3F7F5');
  const icon = state.theme === 'dark' ? sunSvg() : moonSvg();
  document.querySelectorAll('.theme-icon-slot').forEach((slot) => {
    slot.innerHTML = icon;
  });
  dom.themeToggleLabel.textContent = state.theme === 'dark' ? tr('lightMode') : tr('darkMode');
}

function applyLanguage() {
  applyLangToDocument(state.lang);
  document.querySelectorAll('[data-i18n]').forEach((el) => {
    const key = el.getAttribute('data-i18n');
    el.textContent = tr(key);
  });
  dom.searchInput.placeholder = tr('searchPlaceholder');
  dom.qaTitle.placeholder = tr('quickAddPlaceholder');
  dom.qaNotes.placeholder = tr('quickAddNotesPlaceholder');
  dom.qaCategory.placeholder = tr('quickAddCategoryPlaceholder');
  dom.authLangBtn.textContent = tr('switchLang');
  dom.signOutBtn.title = tr('signOut');
  dom.signOutBtn.setAttribute('aria-label', tr('signOut'));
  dom.themeToggleLabel.textContent = state.theme === 'dark' ? tr('lightMode') : tr('darkMode');
  dom.qaCategoryToggleBtn.setAttribute('aria-label', tr('categoryDropdownAria'));
  dom.focusClearTaskBtn.setAttribute('aria-label', tr('focusTimerClearTask'));
  updateNotificationUi();
  renderFocusTimer();
  updateSyncPill();
}

function updateSyncPill() {
  const m = state.syncMeta;
  const anyError = m.tasks.error || m.habits.error || m.habitLogs.error;
  const allLoaded = m.tasks.loaded && m.habits.loaded && m.habitLogs.loaded;
  const anyPending = m.tasks.hasPendingWrites || m.habits.hasPendingWrites || m.habitLogs.hasPendingWrites;
  const allFromCache = m.tasks.fromCache && m.habits.fromCache && m.habitLogs.fromCache;

  let status = 'syncing';
  let labelKey = 'syncSyncing';
  if (!state.online) {
    status = 'offline';
    labelKey = 'syncOffline';
  } else if (anyError) {
    status = 'error';
    labelKey = 'syncError';
  } else if (!allLoaded || anyPending || allFromCache) {
    status = 'syncing';
    labelKey = 'syncSyncing';
  } else {
    status = 'synced';
    labelKey = 'syncSynced';
  }

  dom.syncPill.dataset.state = status;
  dom.syncPillText.textContent = tr(labelKey);
}

// ------------------------------------------------------------------ Firestore Subscriptions

function detachFirestoreListeners() {
  for (const unsub of state.unsubs) {
    try {
      unsub();
    } catch {
      // ignore
    }
  }
  state.unsubs = [];
}

function attachFirestoreListeners(uid) {
  detachFirestoreListeners();
  state.syncMeta = {
    tasks: { loaded: false, fromCache: true, hasPendingWrites: false, error: false },
    habits: { loaded: false, fromCache: true, hasPendingWrites: false, error: false },
    habitLogs: { loaded: false, fromCache: true, hasPendingWrites: false, error: false },
  };
  updateSyncPill();

  state.unsubs.push(
    subscribeUserCollection(
      uid,
      COLLECTIONS.TASKS,
      (docs, meta) => {
        state.tasks = docs
          .map(({ docId, data }) => normalizeTask(docId, data))
          .filter((task) => !task.deleted && task.title.trim().length > 0);
        state.syncMeta.tasks = { loaded: true, ...meta, error: false };
        updateSyncPill();
        renderAll();
      },
      (err) => {
        console.error('[SahlTasks] tasks snapshot error:', err);
        state.syncMeta.tasks.error = true;
        updateSyncPill();
      },
    ),
  );

  state.unsubs.push(
    subscribeUserCollection(
      uid,
      COLLECTIONS.HABITS,
      (docs, meta) => {
        state.habits = docs
          .map(({ docId, data }) => normalizeHabit(docId, data))
          .filter((habit) => !habit.deleted && habit.name.trim().length > 0)
          .sort((a, b) => a.sortOrder - b.sortOrder || a.createdAt - b.createdAt);
        state.syncMeta.habits = { loaded: true, ...meta, error: false };
        updateSyncPill();
        renderAll();
      },
      (err) => {
        console.error('[SahlTasks] habits snapshot error:', err);
        state.syncMeta.habits.error = true;
        updateSyncPill();
      },
    ),
  );

  state.unsubs.push(
    subscribeUserCollection(
      uid,
      COLLECTIONS.HABIT_LOGS,
      (docs, meta) => {
        state.habitLogs = docs
          .map(({ docId, data }) => normalizeHabitLog(docId, data))
          .filter((log) => log && !log.deleted);
        state.syncMeta.habitLogs = { loaded: true, ...meta, error: false };
        updateSyncPill();
        renderAll();
      },
      (err) => {
        console.error('[SahlTasks] habit_logs snapshot error:', err);
        state.syncMeta.habitLogs.error = true;
        updateSyncPill();
      },
    ),
  );
}

// ------------------------------------------------------------------ CRUD Actions

function resolveListIdForCategory(categoryName) {
  const clean = (categoryName || '').trim();
  if (!clean) return null;
  const match = extractCategories(state.tasks).find((c) => c.key === clean.toLowerCase());
  return match?.listId || null;
}

async function createTaskFromQuickAdd() {
  if (!state.user) return;
  const title = dom.qaTitle.value.trim();
  if (!title) return;

  const now = Date.now();
  const id = generateUuid();
  const category = dom.qaCategory.value.trim();
  const dueDate = dom.qaDate.value || null;
  const dueTime = dueDate && dom.qaTime.value ? dom.qaTime.value : null;
  const priority = Number(dom.qaPriority.value) || 0;
  const recurrence = dom.qaRecurrence.value || '';
  const notes = dom.qaNotes.value.trim();

  const payload = {
    id,
    title,
    notes,
    dueDate,
    dueTime,
    priority,
    completed: false,
    completedAt: null,
    recurrence,
    category,
    listId: resolveListIdForCategory(category),
    isPinnedToTop: false,
    sortOrder: 0,
    createdAt: now,
    updatedAt: now,
    trashedAt: 0,
    deleted: false,
  };

  // Clear inputs immediately for snappy TickTick feel
  dom.qaTitle.value = '';
  dom.qaNotes.value = '';
  dom.qaTime.value = '';
  dom.qaPriority.value = '0';
  dom.qaRecurrence.value = '';
  dom.qaNotesWrap.classList.add('hidden');
  dom.qaNotesToggleBtn.setAttribute('aria-expanded', 'false');
  dom.qaNotesToggleBtn.classList.remove('active');
  dom.qaTitle.focus();

  await upsertUserDoc(state.user.uid, COLLECTIONS.TASKS, id, payload);
  showToast(tr('toastTaskAdded'));
}

async function toggleTaskCompleted(task) {
  if (!state.user || !task) return;
  const uid = state.user.uid;
  const now = Date.now();
  const prevCompleted = task.completed;
  const prevCompletedAt = task.completedAt || null;
  const nextCompleted = !prevCompleted;

  await upsertUserDoc(uid, COLLECTIONS.TASKS, task.id, {
    id: task.id,
    completed: nextCompleted,
    completedAt: nextCompleted ? now : null,
    updatedAt: now,
    deleted: false,
  });

  let spawnedNextId = null;
  if (nextCompleted && task.recurrence) {
    const nextDate = computeNextDueDate(task.recurrence, task.dueDate, todayIso());
    if (nextDate) {
      spawnedNextId = generateUuid();
      await upsertUserDoc(uid, COLLECTIONS.TASKS, spawnedNextId, {
        id: spawnedNextId,
        title: task.title,
        notes: task.notes,
        dueDate: nextDate,
        dueTime: task.dueTime,
        priority: task.priority,
        completed: false,
        completedAt: null,
        recurrence: task.recurrence,
        category: task.category,
        listId: task.listId,
        isPinnedToTop: task.isPinnedToTop,
        sortOrder: task.sortOrder,
        createdAt: now,
        updatedAt: now,
        trashedAt: 0,
        deleted: false,
      });
    }
  }

  const msg = spawnedNextId
    ? tr('toastTaskNextCreated')
    : nextCompleted
      ? tr('toastTaskCompleted')
      : tr('toastTaskReopened');

  showToast(msg, {
    onUndo: async () => {
      const undoNow = Date.now();
      await upsertUserDoc(uid, COLLECTIONS.TASKS, task.id, {
        id: task.id,
        completed: prevCompleted,
        completedAt: prevCompleted ? prevCompletedAt : null,
        updatedAt: undoNow,
        deleted: false,
      });
      if (spawnedNextId) {
        await upsertUserDoc(uid, COLLECTIONS.TASKS, spawnedNextId, {
          id: spawnedNextId,
          deleted: true,
          updatedAt: undoNow,
        });
      }
    },
  });
}

async function rescheduleTask(task, targetDateIso) {
  if (!state.user || !task || !targetDateIso) return;
  await upsertUserDoc(state.user.uid, COLLECTIONS.TASKS, task.id, {
    id: task.id,
    dueDate: targetDateIso,
    updatedAt: Date.now(),
    deleted: false,
  });
  const label = formatShortDate(targetDateIso, todayIso(), state.lang);
  showToast(tr('toastRescheduled', { date: label }));
}

async function saveTaskEdits(task, updates) {
  if (!state.user || !task) return;
  const now = Date.now();
  const payload = {
    id: task.id,
    title: updates.title,
    notes: updates.notes,
    dueDate: updates.dueDate || null,
    dueTime: updates.dueDate && updates.dueTime ? updates.dueTime : null,
    priority: updates.priority,
    recurrence: updates.recurrence,
    category: updates.category,
    isPinnedToTop: updates.isPinnedToTop,
    updatedAt: now,
    deleted: false,
  };
  // Only overwrite Android listId if the user actually changed the category text
  if (updates.category.trim().toLowerCase() !== task.category.trim().toLowerCase()) {
    payload.listId = resolveListIdForCategory(updates.category);
  }
  await upsertUserDoc(state.user.uid, COLLECTIONS.TASKS, task.id, payload);
  showToast(tr('toastTaskUpdated'));
}

async function deleteTaskTombstone(task) {
  if (!state.user || !task) return;
  const uid = state.user.uid;
  const wasSelected = state.selectedTaskId === task.id;
  await upsertUserDoc(uid, COLLECTIONS.TASKS, task.id, {
    id: task.id,
    deleted: true,
    updatedAt: Date.now(),
  });
  if (wasSelected) closeInspector();
  showToast(tr('toastTaskDeleted'), {
    onUndo: async () => {
      await upsertUserDoc(uid, COLLECTIONS.TASKS, task.id, {
        id: task.id,
        deleted: false,
        updatedAt: Date.now(),
      });
    },
  });
}

// ---- Habits CRUD ----

function getLogFor(habitId, dateIso) {
  const id = habitLogDocId(habitId, dateIso);
  return state.habitLogs.find((l) => l.docId === id) || null;
}

async function writeHabitLog(habit, dateIso, { completed, value, note }) {
  if (!state.user) return;
  const docId = habitLogDocId(habit.id, dateIso);
  const existing = getLogFor(habit.id, dateIso);
  const target = habitTargetCount(habit);
  const resolvedValue =
    typeof value === 'number'
      ? Math.max(0, Math.trunc(value))
      : completed
        ? target
        : 0;
  const resolvedCompleted =
    typeof completed === 'boolean' ? completed : resolvedValue >= target;

  await upsertUserDoc(state.user.uid, COLLECTIONS.HABIT_LOGS, docId, {
    habitId: habit.id,
    date: dateIso,
    completed: resolvedCompleted,
    value: resolvedValue,
    note: typeof note === 'string' ? note : existing?.note || '',
    updatedAt: Date.now(),
    deleted: false,
  });
}

async function toggleHabitCheckIn(habit, dateIso) {
  const existing = getLogFor(habit.id, dateIso);
  const currentlyDone = isHabitLogCompleted(habit, existing);
  const target = habitTargetCount(habit);
  await writeHabitLog(habit, dateIso, {
    completed: !currentlyDone,
    value: !currentlyDone ? target : 0,
    note: existing?.note || '',
  });
}

async function stepHabitCount(habit, dateIso, delta) {
  const existing = getLogFor(habit.id, dateIso);
  const curVal = existing ? existing.value : 0;
  const nextVal = Math.max(0, curVal + delta);
  const target = habitTargetCount(habit);
  await writeHabitLog(habit, dateIso, {
    completed: nextVal >= target,
    value: nextVal,
    note: existing?.note || '',
  });
}

async function saveHabitDayNote(habit, dateIso, noteText) {
  const existing = getLogFor(habit.id, dateIso);
  const currentlyDone = isHabitLogCompleted(habit, existing);
  await writeHabitLog(habit, dateIso, {
    completed: currentlyDone,
    value: existing ? existing.value : 0,
    note: noteText.trim(),
  });
  showToast(tr('noteSaved'));
}

async function saveHabitEdits(existingHabit, formValues) {
  if (!state.user) return;
  const now = Date.now();
  const isNew = !existingHabit;
  const id = isNew ? generateUuid() : existingHabit.id;
  const frequency = formValues.frequency;
  const targetDays =
    frequency === 'daily'
      ? [1, 2, 3, 4, 5, 6, 7]
      : frequency === 'weekdays'
        ? formValues.targetDays.length
          ? formValues.targetDays
          : [1, 2, 3, 4, 5]
        : [];

  const payload = {
    id,
    name: formValues.name,
    notes: formValues.notes,
    frequency,
    targetDays,
    weeklyTarget: formValues.weeklyTarget,
    goalType: formValues.goalType,
    targetCount: formValues.goalType === 'COUNT' ? formValues.targetCount : 1,
    unitLabel: formValues.goalType === 'COUNT' ? formValues.unitLabel : '',
    reminderTime: formValues.reminderTime || null,
    color: formValues.color,
    archived: isNew ? false : existingHabit.archived,
    updatedAt: now,
    deleted: false,
  };
  if (isNew) {
    payload.createdAt = now;
    payload.sortOrder = state.habits.length;
  }

  await upsertUserDoc(state.user.uid, COLLECTIONS.HABITS, id, payload);
  closeInspector();
  showToast(tr('toastHabitSaved'));
}

async function toggleHabitArchived(habit) {
  if (!state.user || !habit) return;
  await upsertUserDoc(state.user.uid, COLLECTIONS.HABITS, habit.id, {
    id: habit.id,
    archived: !habit.archived,
    updatedAt: Date.now(),
    deleted: false,
  });
  closeInspector();
  showToast(tr('toastHabitSaved'));
}

async function deleteHabitTombstone(habit) {
  if (!state.user || !habit) return;
  if (!confirm(tr('confirmDeleteHabit'))) return;
  await upsertUserDoc(state.user.uid, COLLECTIONS.HABITS, habit.id, {
    id: habit.id,
    deleted: true,
    updatedAt: Date.now(),
  });
  closeInspector();
  showToast(tr('toastHabitDeleted'));
}

// ------------------------------------------------------------------ Navigation & Layout

function setView(view, categoryKey = null) {
  state.view = view;
  state.selectedCategory = view === 'category' ? categoryKey : null;
  if (view !== 'category') {
    history.replaceState(null, '', `#${view}`);
  }
  syncQuickAddDefaults();
  closeMobileSidebar();
  renderAll();
}

function syncQuickAddDefaults() {
  const today = todayIso();
  if (state.view === 'today') {
    dom.qaDate.value = today;
  } else if (state.view === 'upcoming') {
    dom.qaDate.value = addDaysIso(today, 1);
  } else {
    dom.qaDate.value = '';
  }

  if (state.view === 'category' && state.selectedCategory) {
    const cat = extractCategories(state.tasks).find((c) => c.key === state.selectedCategory);
    dom.qaCategory.value = cat ? cat.name : '';
  } else {
    dom.qaCategory.value = '';
  }
  updateQuickAddDateChips();
}

function updateQuickAddDateChips() {
  const today = todayIso();
  const tomorrow = addDaysIso(today, 1);
  const nextWeek = addDaysIso(today, 7);
  const val = dom.qaDate.value;
  document.querySelectorAll('[data-qa-date]').forEach((btn) => {
    const type = btn.getAttribute('data-qa-date');
    const isActive =
      (type === 'today' && val === today) ||
      (type === 'tomorrow' && val === tomorrow) ||
      (type === 'nextweek' && val === nextWeek);
    btn.classList.toggle('active', isActive);
  });
}

function openMobileSidebar() {
  dom.sidebar.classList.add('open');
  dom.sidebarBackdrop.classList.remove('hidden');
}

function closeMobileSidebar() {
  dom.sidebar.classList.remove('open');
  dom.sidebarBackdrop.classList.add('hidden');
}

function openTaskInspector(taskId) {
  state.selectedTaskId = taskId;
  state.editingHabitId = null;
  state.inspectorMode = 'task';
  if (!state.focus.running) {
    state.focus.linkedTaskId = taskId;
    renderFocusTimer();
  }
  dom.inspector.classList.remove('hidden');
  if (window.innerWidth <= 1100) dom.inspectorBackdrop.classList.remove('hidden');
  renderInspector();
  renderTasksView();
}

function openHabitInspector(habitIdOrNew) {
  state.selectedTaskId = null;
  state.editingHabitId = habitIdOrNew;
  state.inspectorMode = 'habit';
  dom.inspector.classList.remove('hidden');
  if (window.innerWidth <= 1100) dom.inspectorBackdrop.classList.remove('hidden');
  renderInspector();
}

function closeInspector() {
  state.selectedTaskId = null;
  state.editingHabitId = null;
  state.inspectorMode = null;
  dom.inspector.classList.add('hidden');
  dom.inspectorBackdrop.classList.add('hidden');
  renderTasksView();
}

// ------------------------------------------------------------------ Rendering

function renderAll() {
  if (!state.user) return;
  renderSidebarCountsAndCategories();
  renderHeader();

  const isHabits = state.view === 'habits';
  dom.quickAddSection.classList.toggle('hidden', isHabits || state.view === 'completed');
  dom.tasksContainer.classList.toggle('hidden', isHabits);
  dom.habitsContainer.classList.toggle('hidden', !isHabits);

  if (isHabits) {
    renderHabitsView();
  } else {
    renderTasksView();
  }

  if (state.inspectorMode) {
    renderInspector();
  }
}

function renderSidebarCountsAndCategories() {
  const today = todayIso();
  const inboxCount = state.tasks.filter(isInboxTask).length;
  const { dueToday, overdue } = partitionTodayAndOverdue(state.tasks, today, state.overdueOrder);
  const upcomingCount = state.tasks.filter((task) => isActiveTask(task) && task.dueDate && task.dueDate > today).length;
  const allActiveCount = state.tasks.filter(isActiveTask).length;
  const completedCount = sortCompletedTasks(state.tasks).length;
  const activeHabits = state.habits.filter((h) => !h.archived);

  dom.countInbox.textContent = inboxCount || '';
  dom.countToday.textContent = dueToday.length + overdue.length || '';
  dom.countUpcoming.textContent = upcomingCount || '';
  dom.countAll.textContent = allActiveCount || '';
  dom.countCompleted.textContent = completedCount || '';
  dom.countHabits.textContent = activeHabits.length || '';

  // Active nav highlighting
  document.querySelectorAll('.sidebar-nav > .nav-item[data-view]').forEach((btn) => {
    btn.classList.toggle('active', btn.getAttribute('data-view') === state.view);
  });

  // Dynamic categories
  const categories = extractCategories(state.tasks);
  dom.categoriesSection.classList.toggle('hidden', categories.length === 0);
  dom.categoriesList.innerHTML = categories
    .map(
      (c) => `
      <button type="button" class="nav-item ${state.view === 'category' && state.selectedCategory === c.key ? 'active' : ''}" data-category="${esc(c.key)}">
        <span class="cat-dot" aria-hidden="true"></span>
        <span class="nav-label" dir="auto">${esc(c.name)}</span>
        <span class="nav-count">${c.count}</span>
      </button>`,
    )
    .join('');

  dom.categoryDatalist.innerHTML = categories.map((c) => `<option value="${esc(c.name)}"></option>`).join('');
  if (state.qaCatOpen) renderCategoryMenu();
}

function renderHeader() {
  const today = todayIso();
  const isHabits = state.view === 'habits';
  const showOverdueToggle = state.view === 'today' || state.view === 'all';

  let title = tr('navToday');
  let subtitle = formatFullDate(today, state.lang);

  if (state.view === 'inbox') {
    title = tr('navInbox');
    subtitle = '';
  } else if (state.view === 'upcoming') {
    title = tr('navUpcoming');
    subtitle = '';
  } else if (state.view === 'all') {
    title = tr('navAll');
    subtitle = '';
  } else if (state.view === 'completed') {
    title = tr('navCompleted');
    subtitle = '';
  } else if (state.view === 'habits') {
    title = tr('habitsTitle');
    subtitle = formatFullDate(state.habitSelectedDate, state.lang);
  } else if (state.view === 'category') {
    const cat = extractCategories(state.tasks).find((c) => c.key === state.selectedCategory);
    title = cat ? cat.name : tr('navAll');
    subtitle = '';
  }

  dom.viewTitle.textContent = title;
  dom.viewTitle.setAttribute('dir', 'auto');
  dom.viewSubtitle.textContent = subtitle;
  dom.viewSubtitle.classList.toggle('hidden', !subtitle);

  dom.overdueSortBtn.classList.toggle('hidden', !showOverdueToggle);
  dom.overdueSortLabel.textContent = `${tr('overdueSortLabel')} ${
    state.overdueOrder === 'oldest' ? tr('overdueOldest') : tr('overdueClosest')
  }`;
  dom.newHabitHeaderBtn.classList.toggle('hidden', !isHabits);
}

function renderTaskRow(task, today) {
  const isOverdue = !task.completed && task.dueDate && task.dueDate < today;
  const isDueToday = !task.completed && task.dueDate === today;
  const selected = state.inspectorMode === 'task' && state.selectedTaskId === task.id;

  const pills = [];
  if (task.dueDate) {
    let dateText = formatShortDate(task.dueDate, today, state.lang);
    if (isOverdue) {
      const daysLate = daysBetweenIso(task.dueDate, today);
      if (daysLate > 1) dateText = `${dateText} · ${tr('overdueBy', { n: daysLate })}`;
    }
    if (task.dueTime) {
      dateText += ` · ${formatTimeDisplay(task.dueTime, state.lang)}`;
    }
    const cls = isOverdue ? 'is-overdue' : isDueToday ? 'is-today' : '';
    pills.push(`<span class="meta-pill ${cls}">${esc(dateText)}</span>`);
  }

  if (task.priority > 0) {
    const pKey = task.priority === 3 ? 'priorityHigh' : task.priority === 2 ? 'priorityMedium' : 'priorityLow';
    pills.push(`<span class="meta-pill is-priority-${task.priority}">${esc(tr(pKey))}</span>`);
  }

  if (task.recurrence) {
    pills.push(
      `<span class="meta-pill is-recurrence">${repeatSvg()} ${esc(formatRecurrenceLabel(task.recurrence, state.lang))}</span>`,
    );
  }

  if (task.category) {
    pills.push(`<span class="meta-pill" dir="auto">${esc(task.category)}</span>`);
  }

  for (const tag of task.tags.slice(0, 3)) {
    pills.push(`<span class="meta-pill is-tag" dir="auto">#${esc(tag)}</span>`);
  }

  const showReschedule = !task.completed && (isOverdue || isDueToday);
  const rescheduleHtml = showReschedule
    ? `
      <div class="reschedule-actions">
        ${isOverdue ? `<button type="button" class="resched-btn" data-action="resched-today" title="${esc(tr('quickRescheduleTitle'))}">${esc(tr('quickRescheduleToday'))}</button>` : ''}
        <button type="button" class="resched-btn" data-action="resched-tomorrow" title="${esc(tr('quickRescheduleTitle'))}">${esc(tr('quickRescheduleTomorrow'))}</button>
        <button type="button" class="resched-btn" data-action="resched-week" title="${esc(tr('quickRescheduleTitle'))}">${esc(tr('quickRescheduleNextWeek'))}</button>
      </div>`
    : '';

  return `
    <article class="task-row ${task.completed ? 'is-completed' : ''} ${selected ? 'selected' : ''}" data-task-id="${esc(task.id)}">
      <button
        type="button"
        class="task-check ${task.completed ? 'checked' : ''}"
        data-priority="${task.priority}"
        data-action="toggle-task"
        aria-label="${esc(task.completed ? tr('markIncomplete') : tr('markComplete'))}"
      >
        <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="3" stroke-linecap="round" stroke-linejoin="round">
          <polyline points="20 6 9 17 4 12"/>
        </svg>
      </button>

      <div class="task-content">
        <div class="task-title-line">
          ${
            task.isPinnedToTop
              ? `<span class="task-pin" title="${esc(tr('sectionPinned'))}"><svg viewBox="0 0 24 24" width="14" height="14" fill="currentColor"><path d="M16 3l5 5-4 4 1 6-6-1-4 4-2-2 4-4-6-6 4-4-1-2z"/></svg></span>`
              : ''
          }
          <span class="task-title" dir="auto">${esc(task.title)}</span>
        </div>
        ${task.notes ? `<div class="task-notes-preview" dir="auto">${esc(task.notes)}</div>` : ''}
        ${pills.length ? `<div class="task-meta-row">${pills.join('')}</div>` : ''}
      </div>

      <div class="task-row-actions">
        ${rescheduleHtml}
        <button type="button" class="icon-btn" data-action="delete-task" title="${esc(tr('deleteTask'))}" aria-label="${esc(tr('deleteTask'))}">
          <svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <polyline points="3 6 5 6 21 6"/>
            <path d="M19 6l-1 14a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2L5 6m3 0V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2"/>
          </svg>
        </button>
      </div>
    </article>`;
}

function renderTaskSection(title, tasks, today, variant = '') {
  if (!tasks.length) return '';
  return `
    <section class="task-section">
      <div class="section-header">
        <div class="section-title-wrap">
          <h2 class="section-title ${variant}">${esc(title)}</h2>
          <span class="section-badge ${variant}">${tasks.length}</span>
        </div>
      </div>
      <div class="task-list">
        ${tasks.map((task) => renderTaskRow(task, today)).join('')}
      </div>
    </section>`;
}

function renderEmptyState(titleKey, subKey) {
  return `
    <div class="empty-state">
      <div class="empty-icon">
        <svg viewBox="0 0 24 24" width="24" height="24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
          <path d="M22 11.08V12a10 10 0 1 1-5.93-9.14"/>
          <polyline points="22 4 12 14.01 9 11.01"/>
        </svg>
      </div>
      <h3 class="empty-title">${esc(tr(titleKey))}</h3>
      <p class="empty-sub">${esc(tr(subKey))}</p>
    </div>`;
}

function renderTasksView() {
  if (state.view === 'habits') return;
  const today = todayIso();
  const q = state.searchQuery.trim();
  const filtered = q ? state.tasks.filter((task) => matchesSearch(task, q)) : state.tasks;

  let html = '';

  if (state.view === 'inbox') {
    const inboxTasks = sortDueTasks(filtered.filter(isInboxTask), today, state.overdueOrder);
    if (!inboxTasks.length) {
      html = renderEmptyState(q ? 'emptySearchTitle' : 'emptyInboxTitle', q ? 'emptySearchSub' : 'emptyInboxSub');
    } else {
      html = `<div class="task-list">${inboxTasks.map((task) => renderTaskRow(task, today)).join('')}</div>`;
    }
  } else if (state.view === 'today') {
    const { dueToday, overdue } = partitionTodayAndOverdue(filtered, today, state.overdueOrder);
    if (!dueToday.length && !overdue.length) {
      html = renderEmptyState(q ? 'emptySearchTitle' : 'emptyTodayTitle', q ? 'emptySearchSub' : 'emptyTodaySub');
    } else {
      // Due-today strictly prioritized above overdue, matching Android!
      html += renderTaskSection(tr('sectionToday'), dueToday, today, 'is-today');
      html += renderTaskSection(tr('sectionOverdue'), overdue, today, 'is-overdue');
    }
  } else if (state.view === 'upcoming') {
    const { tomorrow, next7, later } = groupUpcomingTasks(filtered, today);
    if (!tomorrow.length && !next7.length && !later.length) {
      html = renderEmptyState(
        q ? 'emptySearchTitle' : 'emptyUpcomingTitle',
        q ? 'emptySearchSub' : 'emptyUpcomingSub',
      );
    } else {
      html += renderTaskSection(tr('sectionTomorrow'), tomorrow, today, 'is-today');
      html += renderTaskSection(tr('sectionNext7'), next7, today);
      html += renderTaskSection(tr('sectionLater'), later, today);
    }
  } else if (state.view === 'all') {
    const active = sortDueTasks(filtered.filter(isActiveTask), today, state.overdueOrder);
    if (!active.length) {
      html = renderEmptyState(q ? 'emptySearchTitle' : 'emptyAllTitle', q ? 'emptySearchSub' : 'emptyAllSub');
    } else {
      html = `<div class="task-list">${active.map((task) => renderTaskRow(task, today)).join('')}</div>`;
    }
  } else if (state.view === 'completed') {
    const done = sortCompletedTasks(filtered);
    if (!done.length) {
      html = renderEmptyState(
        q ? 'emptySearchTitle' : 'emptyCompletedTitle',
        q ? 'emptySearchSub' : 'emptyCompletedSub',
      );
    } else {
      html = `<div class="task-list">${done.map((task) => renderTaskRow(task, today)).join('')}</div>`;
    }
  } else if (state.view === 'category') {
    const active = sortDueTasks(
      filtered.filter((task) => isActiveTask(task) && task.category.toLowerCase() === state.selectedCategory),
      today,
      state.overdueOrder,
    );
    if (!active.length) {
      html = renderEmptyState(q ? 'emptySearchTitle' : 'emptyAllTitle', q ? 'emptySearchSub' : 'emptyAllSub');
    } else {
      html = `<div class="task-list">${active.map((task) => renderTaskRow(task, today)).join('')}</div>`;
    }
  }

  dom.tasksContainer.innerHTML = html;
}

// ------------------------------------------------------------------ Habits View Rendering

function renderHabitCard(habit, selectedDate, windowDays, today) {
  const log = getLogFor(habit.id, selectedDate);
  const done = isHabitLogCompleted(habit, log);
  const value = log ? log.value : 0;
  const target = habitTargetCount(habit);
  const note = log?.note || '';
  const stats = computeHabitStats(habit, state.habitLogs, today);
  const noteOpen = state.openNoteHabitId === habit.id;

  const streakText =
    habit.frequency === 'weekly'
      ? tr('streakWeeksLabel', { n: stats.currentStreak })
      : tr('streakLabel', { n: stats.currentStreak });

  const miniDots = windowDays
    .map((dayIso) => {
      const l = getLogFor(habit.id, dayIso);
      const isDone = isHabitLogCompleted(habit, l);
      const isPartial = !isDone && l && l.value > 0;
      const cls = isDone ? 'done' : isPartial ? 'partial' : '';
      return `<span class="mini-dot ${cls} ${dayIso === selectedDate ? 'selected' : ''}" title="${esc(dayIso)}"></span>`;
    })
    .join('');

  const leftControl =
    habit.goalType === 'COUNT'
      ? `
        <div class="habit-count-ctrl">
          <button type="button" class="habit-step-btn" data-habit-action="dec" aria-label="Decrease">−</button>
          <span class="habit-count-val ${done ? 'done' : ''}">${value}/${target}</span>
          <button type="button" class="habit-step-btn" data-habit-action="inc" aria-label="Increase">+</button>
        </div>`
      : `
        <button
          type="button"
          class="habit-check-btn ${done ? 'checked' : ''}"
          data-habit-action="toggle"
          aria-label="${esc(habit.name)}"
        >
          <svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="3" stroke-linecap="round" stroke-linejoin="round">
            <polyline points="20 6 9 17 4 12"/>
          </svg>
        </button>`;

  const secondaryStat =
    habit.frequency === 'weekly'
      ? tr('weekProgressLabel', { done: stats.currentWeekProgress, target: habit.weeklyTarget })
      : tr('rate30dLabel', { pct: Math.round(stats.completionRate30d * 100) });

  return `
    <article class="habit-card ${done ? 'is-done' : ''} ${habit.archived ? 'is-archived' : ''}" style="--habit-color: ${esc(habit.color)}" data-habit-id="${esc(habit.id)}">
      <div class="habit-card-top">
        ${leftControl}

        <div class="habit-info">
          <div class="habit-name" dir="auto">${esc(habit.name)}</div>
          <div class="habit-stats-row">
            <span class="streak-badge ${stats.currentStreak === 0 ? 'zero' : ''}">${flameSvg()} ${esc(streakText)}</span>
            <span class="meta-pill">${esc(tr('bestStreakLabel', { n: stats.bestStreak }))}</span>
            <span class="meta-pill">${esc(secondaryStat)}</span>
            ${habit.unitLabel && habit.goalType === 'COUNT' ? `<span class="meta-pill" dir="auto">${esc(habit.unitLabel)}</span>` : ''}
            ${habit.reminderTime ? `<span class="meta-pill">${clockSvg()} ${esc(formatTimeDisplay(habit.reminderTime, state.lang))}</span>` : ''}
          </div>
        </div>

        <div class="habit-mini-week" aria-hidden="true">${miniDots}</div>

        <div class="habit-actions">
          <button
            type="button"
            class="note-trigger-btn ${note ? 'has-note' : ''}"
            data-habit-action="toggle-note"
            title="${esc(tr('checkInNoteAdd'))}"
          >
            <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
              <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z"/>
              <polyline points="14 2 14 8 20 8"/>
              <line x1="8" y1="13" x2="16" y2="13"/>
              <line x1="8" y1="17" x2="13" y2="17"/>
            </svg>
            <span>${esc(tr('checkInNoteBtn'))}</span>
          </button>

          <button type="button" class="icon-btn" data-habit-action="edit" title="${esc(tr('editHabit'))}" aria-label="${esc(tr('editHabit'))}">
            <svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
              <path d="M12 20h9"/>
              <path d="M16.5 3.5a2.121 2.121 0 0 1 3 3L7 19l-4 1 1-4L16.5 3.5z"/>
            </svg>
          </button>
        </div>
      </div>

      ${!noteOpen && note ? `<div class="habit-note-preview" dir="auto" data-habit-action="toggle-note">${esc(note)}</div>` : ''}

      ${
        noteOpen
          ? `
        <div class="habit-note-editor">
          <textarea
            class="meta-textarea habit-note-input"
            dir="auto"
            rows="2"
            placeholder="${esc(tr('checkInNotePlaceholder', { date: selectedDate }))}"
          >${esc(note)}</textarea>
          <div class="habit-note-editor-actions">
            <button type="button" class="btn-secondary btn-sm" data-habit-action="cancel-note">${esc(tr('cancel'))}</button>
            <button type="button" class="btn-primary btn-sm" data-habit-action="save-note">${esc(tr('saveNote'))}</button>
          </div>
        </div>`
          : ''
      }
    </article>`;
}

function renderHabitsView() {
  const today = todayIso();
  if (state.habitWindowEnd > today) state.habitWindowEnd = today;
  if (state.habitSelectedDate > today) state.habitSelectedDate = today;

  const q = state.searchQuery.trim().toLowerCase();
  const visibleHabits = state.habits.filter(
    (h) => !q || h.name.toLowerCase().includes(q) || h.notes.toLowerCase().includes(q),
  );
  const activeHabits = visibleHabits.filter((h) => !h.archived);
  const archivedHabits = visibleHabits.filter((h) => h.archived);

  const windowDays = getSevenDayWindow(state.habitWindowEnd);
  const dayLabels = getDayLabels(state.lang, false);

  const scheduledForDay = activeHabits.filter((h) => isHabitScheduled(h, state.habitSelectedDate));
  const otherForDay = activeHabits.filter((h) => !isHabitScheduled(h, state.habitSelectedDate));
  const doneCount = scheduledForDay.filter((h) =>
    isHabitLogCompleted(h, getLogFor(h.id, state.habitSelectedDate)),
  ).length;

  const stripHtml = windowDays
    .map((dayIso) => {
      const [y, m, d] = dayIso.split('-').map(Number);
      const dt = new Date(y, m - 1, d);
      const dowIdx = (dt.getDay() + 6) % 7; // 0=Mon..6=Sun
      const sched = activeHabits.filter((h) => isHabitScheduled(h, dayIso));
      const completed = sched.filter((h) => isHabitLogCompleted(h, getLogFor(h.id, dayIso))).length;
      const dotClass =
        sched.length > 0 && completed === sched.length ? 'done' : completed > 0 ? 'partial' : '';
      return `
        <button
          type="button"
          class="day-cell ${dayIso === state.habitSelectedDate ? 'selected' : ''} ${dayIso === today ? 'is-today' : ''}"
          data-habit-day="${esc(dayIso)}"
        >
          <span class="day-dow">${esc(dayLabels[dowIdx])}</span>
          <span class="day-num">${d}</span>
          <span class="day-indicator ${dotClass}"></span>
        </button>`;
    })
    .join('');

  const canGoNext = state.habitWindowEnd < today;

  let bodyHtml = `
    <section class="habit-date-bar">
      <div class="habit-date-top">
        <div class="section-title-wrap">
          <span class="habit-selected-label">${esc(formatFullDate(state.habitSelectedDate, state.lang))}</span>
          ${
            scheduledForDay.length
              ? `<span class="habit-progress-pill">${esc(tr('habitDoneCount', { done: doneCount, total: scheduledForDay.length }))}</span>`
              : ''
          }
        </div>
        <div class="habit-nav-btns">
          <button type="button" class="chip-btn" data-habit-nav="prev" aria-label="Previous week">‹</button>
          <button type="button" class="chip-btn ${state.habitSelectedDate === today ? 'active' : ''}" data-habit-nav="today">${esc(tr('jumpToday'))}</button>
          <button type="button" class="chip-btn" data-habit-nav="next" ${canGoNext ? '' : 'disabled'} aria-label="Next week">›</button>
        </div>
      </div>
      <div class="habit-strip">${stripHtml}</div>
    </section>`;

  if (!activeHabits.length && !archivedHabits.length) {
    bodyHtml += renderEmptyState('emptyHabitsTitle', 'emptyHabitsSub');
  } else {
    if (scheduledForDay.length) {
      bodyHtml += `
        <section class="task-section">
          <div class="section-header">
            <div class="section-title-wrap">
              <h2 class="section-title is-today">${esc(tr('scheduledHabits'))}</h2>
              <span class="section-badge is-today">${scheduledForDay.length}</span>
            </div>
          </div>
          <div class="habit-grid">
            ${scheduledForDay.map((h) => renderHabitCard(h, state.habitSelectedDate, windowDays, today)).join('')}
          </div>
        </section>`;
    }

    if (otherForDay.length) {
      bodyHtml += `
        <section class="task-section">
          <div class="section-header">
            <div class="section-title-wrap">
              <h2 class="section-title">${esc(tr('otherHabits'))}</h2>
              <span class="section-badge">${otherForDay.length}</span>
            </div>
          </div>
          <div class="habit-grid">
            ${otherForDay.map((h) => renderHabitCard(h, state.habitSelectedDate, windowDays, today)).join('')}
          </div>
        </section>`;
    }

    if (archivedHabits.length) {
      bodyHtml += `
        <div class="habits-footer-row">
          <button type="button" class="chip-btn" data-habit-nav="toggle-archived">
            ${esc(state.showArchivedHabits ? tr('hideArchived') : `${tr('showArchived')} (${archivedHabits.length})`)}
          </button>
        </div>`;

      if (state.showArchivedHabits) {
        bodyHtml += `
          <section class="task-section">
            <div class="section-header">
              <div class="section-title-wrap">
                <h2 class="section-title">${esc(tr('archivedSection'))}</h2>
                <span class="section-badge">${archivedHabits.length}</span>
              </div>
            </div>
            <div class="habit-grid">
              ${archivedHabits.map((h) => renderHabitCard(h, state.habitSelectedDate, windowDays, today)).join('')}
            </div>
          </section>`;
      }
    }
  }

  dom.habitsContainer.innerHTML = bodyHtml;
}

// ------------------------------------------------------------------ Inspector Rendering

function renderInspector() {
  if (state.inspectorMode === 'task') {
    const task = state.tasks.find((item) => item.id === state.selectedTaskId);
    if (!task) {
      closeInspector();
      return;
    }
    dom.inspectorTitle.textContent = tr('editTask');
    const standardRecurrences = ['', 'DAILY:1', 'WEEKLY:1', 'MONTHLY:1', 'YEARLY:1'];
    const isCustomRec = task.recurrence && !standardRecurrences.includes(task.recurrence.toUpperCase());

    dom.inspectorBody.innerHTML = `
      <form id="taskEditForm" class="form-stack">
        <div class="field">
          <label class="field-label" for="editTaskTitle">${esc(tr('taskTitleLabel'))}</label>
          <input type="text" id="editTaskTitle" class="field-input" dir="auto" value="${esc(task.title)}" required />
        </div>

        <div class="field-row">
          <div class="field">
            <label class="field-label" for="editTaskDate">${esc(tr('taskDueDateLabel'))}</label>
            <input type="date" id="editTaskDate" class="field-input" value="${esc(task.dueDate || '')}" />
          </div>
          <div class="field">
            <label class="field-label" for="editTaskTime">${esc(tr('taskDueTimeLabel'))}</label>
            <input type="time" id="editTaskTime" class="field-input" value="${esc(task.dueTime || '')}" />
          </div>
        </div>

        ${
          !task.completed
            ? `
        <div class="inspector-reschedule-row">
          <button type="button" class="chip-btn" data-insp-resched="today">${esc(tr('quickRescheduleToday'))}</button>
          <button type="button" class="chip-btn" data-insp-resched="tomorrow">${esc(tr('quickRescheduleTomorrow'))}</button>
          <button type="button" class="chip-btn" data-insp-resched="week">${esc(tr('quickRescheduleNextWeek'))}</button>
        </div>`
            : ''
        }

        <div class="field-row">
          <div class="field">
            <label class="field-label" for="editTaskPriority">${esc(tr('taskPriorityLabel'))}</label>
            <select id="editTaskPriority" class="field-select">
              <option value="0" ${task.priority === 0 ? 'selected' : ''}>${esc(tr('priorityNone'))}</option>
              <option value="1" ${task.priority === 1 ? 'selected' : ''}>${esc(tr('priorityLow'))}</option>
              <option value="2" ${task.priority === 2 ? 'selected' : ''}>${esc(tr('priorityMedium'))}</option>
              <option value="3" ${task.priority === 3 ? 'selected' : ''}>${esc(tr('priorityHigh'))}</option>
            </select>
          </div>
          <div class="field">
            <label class="field-label" for="editTaskRecurrence">${esc(tr('taskRecurrenceLabel'))}</label>
            <select id="editTaskRecurrence" class="field-select">
              <option value="" ${!task.recurrence ? 'selected' : ''}>${esc(tr('recurrenceNone'))}</option>
              <option value="DAILY:1" ${task.recurrence.toUpperCase() === 'DAILY:1' ? 'selected' : ''}>${esc(tr('recurrenceDaily'))}</option>
              <option value="WEEKLY:1" ${task.recurrence.toUpperCase() === 'WEEKLY:1' ? 'selected' : ''}>${esc(tr('recurrenceWeekly'))}</option>
              <option value="MONTHLY:1" ${task.recurrence.toUpperCase() === 'MONTHLY:1' ? 'selected' : ''}>${esc(tr('recurrenceMonthly'))}</option>
              <option value="YEARLY:1" ${task.recurrence.toUpperCase() === 'YEARLY:1' ? 'selected' : ''}>${esc(tr('recurrenceYearly'))}</option>
              ${isCustomRec ? `<option value="${esc(task.recurrence)}" selected>${esc(tr('recurrenceCustom'))} (${esc(task.recurrence)})</option>` : ''}
            </select>
          </div>
        </div>

        <div class="field">
          <label class="field-label" for="editTaskCategory">${esc(tr('taskCategoryLabel'))}</label>
          <input type="text" id="editTaskCategory" class="field-input" dir="auto" list="categoryDatalist" value="${esc(task.category)}" placeholder="${esc(tr('quickAddCategoryPlaceholder'))}" />
        </div>

        <label class="checkbox-field">
          <input type="checkbox" id="editTaskPinned" ${task.isPinnedToTop ? 'checked' : ''} />
          <span>${esc(tr('taskPinnedLabel'))}</span>
        </label>

        <div class="field">
          <label class="field-label" for="editTaskNotes">${esc(tr('taskNotesLabel'))}</label>
          <textarea id="editTaskNotes" class="field-textarea" dir="auto" rows="5">${esc(task.notes)}</textarea>
        </div>

        <div class="inspector-actions">
          <button type="submit" class="btn-primary">${esc(tr('saveChanges'))}</button>
          <div class="inspector-actions-row">
            <button type="button" id="inspectorToggleCompleteBtn" class="btn-secondary">
              ${esc(task.completed ? tr('markIncomplete') : tr('markComplete'))}
            </button>
            <button type="button" id="inspectorDeleteTaskBtn" class="btn-danger">
              ${esc(tr('deleteTask'))}
            </button>
          </div>
        </div>
      </form>`;

    const form = document.getElementById('taskEditForm');
    form.addEventListener('submit', async (e) => {
      e.preventDefault();
      const title = document.getElementById('editTaskTitle').value.trim();
      if (!title) return;
      await saveTaskEdits(task, {
        title,
        dueDate: document.getElementById('editTaskDate').value,
        dueTime: document.getElementById('editTaskTime').value,
        priority: Number(document.getElementById('editTaskPriority').value) || 0,
        recurrence: document.getElementById('editTaskRecurrence').value,
        category: document.getElementById('editTaskCategory').value.trim(),
        isPinnedToTop: document.getElementById('editTaskPinned').checked,
        notes: document.getElementById('editTaskNotes').value,
      });
    });

    form.querySelectorAll('[data-insp-resched]').forEach((btn) => {
      btn.addEventListener('click', () => {
        const today = todayIso();
        const kind = btn.getAttribute('data-insp-resched');
        const target = kind === 'today' ? today : kind === 'tomorrow' ? addDaysIso(today, 1) : addDaysIso(today, 7);
        document.getElementById('editTaskDate').value = target;
        rescheduleTask(task, target);
      });
    });

    document.getElementById('inspectorToggleCompleteBtn').addEventListener('click', () => {
      toggleTaskCompleted(task);
    });
    document.getElementById('inspectorDeleteTaskBtn').addEventListener('click', () => {
      deleteTaskTombstone(task);
    });
    return;
  }

  if (state.inspectorMode === 'habit') {
    const isNew = state.editingHabitId === 'NEW';
    const habit = isNew ? null : state.habits.find((h) => h.id === state.editingHabitId);
    if (!isNew && !habit) {
      closeInspector();
      return;
    }

    dom.inspectorTitle.textContent = isNew ? tr('newHabit') : tr('editHabit');
    const freq = habit?.frequency || 'daily';
    const selectedDays = new Set(habit?.targetDays?.length ? habit.targetDays : [1, 2, 3, 4, 5]);
    const goalType = habit?.goalType || 'CHECK';
    const color = habit?.color || HABIT_COLORS[0];
    const dayNarrow = getDayLabels(state.lang, true);

    dom.inspectorBody.innerHTML = `
      <form id="habitEditForm" class="form-stack">
        <div class="field">
          <label class="field-label" for="editHabitName">${esc(tr('habitNameLabel'))}</label>
          <input type="text" id="editHabitName" class="field-input" dir="auto" value="${esc(habit?.name || '')}" placeholder="${esc(tr('habitNamePlaceholder'))}" required />
        </div>

        <div class="field">
          <label class="field-label" for="editHabitFreq">${esc(tr('habitFrequencyLabel'))}</label>
          <select id="editHabitFreq" class="field-select">
            <option value="daily" ${freq === 'daily' ? 'selected' : ''}>${esc(tr('freqDaily'))}</option>
            <option value="weekdays" ${freq === 'weekdays' ? 'selected' : ''}>${esc(tr('freqWeekdays'))}</option>
            <option value="weekly" ${freq === 'weekly' ? 'selected' : ''}>${esc(tr('freqWeekly'))}</option>
          </select>
        </div>

        <div class="field ${freq === 'weekdays' ? '' : 'hidden'}" id="habitDaysField">
          <span class="field-label">${esc(tr('habitTargetDaysLabel'))}</span>
          <div class="weekday-picker" id="habitWeekdayPicker">
            ${[1, 2, 3, 4, 5, 6, 7]
              .map(
                (dayNum, idx) =>
                  `<button type="button" class="weekday-btn ${selectedDays.has(dayNum) ? 'active' : ''}" data-day="${dayNum}">${esc(dayNarrow[idx])}</button>`,
              )
              .join('')}
          </div>
        </div>

        <div class="field ${freq === 'weekly' ? '' : 'hidden'}" id="habitWeeklyField">
          <label class="field-label" for="editHabitWeeklyTarget">${esc(tr('habitWeeklyTargetLabel'))}</label>
          <input type="number" id="editHabitWeeklyTarget" class="field-input" min="1" max="7" value="${habit?.weeklyTarget || 3}" />
        </div>

        <div class="field">
          <label class="field-label" for="editHabitGoalType">${esc(tr('habitGoalTypeLabel'))}</label>
          <select id="editHabitGoalType" class="field-select">
            <option value="CHECK" ${goalType === 'CHECK' ? 'selected' : ''}>${esc(tr('goalCheck'))}</option>
            <option value="COUNT" ${goalType === 'COUNT' ? 'selected' : ''}>${esc(tr('goalCount'))}</option>
          </select>
        </div>

        <div class="field-row ${goalType === 'COUNT' ? '' : 'hidden'}" id="habitCountFields">
          <div class="field">
            <label class="field-label" for="editHabitTargetCount">${esc(tr('habitTargetCountLabel'))}</label>
            <input type="number" id="editHabitTargetCount" class="field-input" min="1" max="999" value="${habit?.targetCount || 1}" />
          </div>
          <div class="field">
            <label class="field-label" for="editHabitUnit">${esc(tr('habitUnitLabel'))}</label>
            <input type="text" id="editHabitUnit" class="field-input" value="${esc(habit?.unitLabel || '')}" placeholder="${esc(tr('habitUnitPlaceholder'))}" />
          </div>
        </div>

        <div class="field">
          <label class="field-label" for="editHabitReminder">${esc(tr('habitReminderLabel'))}</label>
          <input type="time" id="editHabitReminder" class="field-input" value="${esc(habit?.reminderTime || '')}" />
        </div>

        <div class="field">
          <span class="field-label">${esc(tr('habitColorLabel'))}</span>
          <div class="color-swatches" id="habitColorSwatches">
            ${HABIT_COLORS.map(
              (hex) =>
                `<button type="button" class="swatch-btn ${hex.toLowerCase() === color.toLowerCase() ? 'active' : ''}" data-color="${hex}" style="background:${hex}" aria-label="${hex}"></button>`,
            ).join('')}
          </div>
        </div>

        <div class="field">
          <label class="field-label" for="editHabitNotes">${esc(tr('habitNotesLabel'))}</label>
          <textarea id="editHabitNotes" class="field-textarea" dir="auto" rows="3">${esc(habit?.notes || '')}</textarea>
        </div>

        <div class="inspector-actions">
          <button type="submit" class="btn-primary">${esc(tr('saveChanges'))}</button>
          ${
            !isNew
              ? `
            <div class="inspector-actions-row">
              <button type="button" id="inspectorArchiveHabitBtn" class="btn-secondary">
                ${esc(habit.archived ? tr('habitUnarchive') : tr('habitArchive'))}
              </button>
              <button type="button" id="inspectorDeleteHabitBtn" class="btn-danger">
                ${esc(tr('habitDelete'))}
              </button>
            </div>`
              : ''
          }
        </div>
      </form>`;

    let pickedColor = color;
    const freqSel = document.getElementById('editHabitFreq');
    const daysField = document.getElementById('habitDaysField');
    const weeklyField = document.getElementById('habitWeeklyField');
    freqSel.addEventListener('change', () => {
      daysField.classList.toggle('hidden', freqSel.value !== 'weekdays');
      weeklyField.classList.toggle('hidden', freqSel.value !== 'weekly');
    });

    const goalSel = document.getElementById('editHabitGoalType');
    const countFields = document.getElementById('habitCountFields');
    goalSel.addEventListener('change', () => {
      countFields.classList.toggle('hidden', goalSel.value !== 'COUNT');
    });

    document.getElementById('habitWeekdayPicker').addEventListener('click', (e) => {
      const btn = e.target.closest('.weekday-btn');
      if (!btn) return;
      btn.classList.toggle('active');
    });

    document.getElementById('habitColorSwatches').addEventListener('click', (e) => {
      const btn = e.target.closest('.swatch-btn');
      if (!btn) return;
      pickedColor = btn.getAttribute('data-color');
      document.querySelectorAll('#habitColorSwatches .swatch-btn').forEach((b) => b.classList.remove('active'));
      btn.classList.add('active');
    });

    document.getElementById('habitEditForm').addEventListener('submit', async (e) => {
      e.preventDefault();
      const name = document.getElementById('editHabitName').value.trim();
      if (!name) return;
      const targetDays = Array.from(document.querySelectorAll('#habitWeekdayPicker .weekday-btn.active')).map((b) =>
        Number(b.getAttribute('data-day')),
      );
      await saveHabitEdits(habit, {
        name,
        notes: document.getElementById('editHabitNotes').value.trim(),
        frequency: freqSel.value,
        targetDays,
        weeklyTarget: Math.max(1, Math.min(7, Number(document.getElementById('editHabitWeeklyTarget').value) || 3)),
        goalType: goalSel.value,
        targetCount: Math.max(1, Number(document.getElementById('editHabitTargetCount').value) || 1),
        unitLabel: document.getElementById('editHabitUnit').value.trim(),
        reminderTime: document.getElementById('editHabitReminder').value,
        color: pickedColor,
      });
    });

    if (!isNew) {
      document.getElementById('inspectorArchiveHabitBtn').addEventListener('click', () => {
        toggleHabitArchived(habit);
      });
      document.getElementById('inspectorDeleteHabitBtn').addEventListener('click', () => {
        deleteHabitTombstone(habit);
      });
    }
  }
}

// ------------------------------------------------------------------ Notifications Scheduler

const NOTIFIED_KEYS_STORAGE = 'sahl_notified_keys';

function loadNotifiedKeys() {
  try {
    const raw = JSON.parse(localStorage.getItem(NOTIFIED_KEYS_STORAGE) || '{}');
    return raw && typeof raw === 'object' ? raw : {};
  } catch {
    return {};
  }
}

function saveNotifiedKeys(map) {
  const today = todayIso();
  const pruned = {};
  for (const [k, day] of Object.entries(map)) {
    if (day === today) pruned[k] = day;
  }
  try {
    localStorage.setItem(NOTIFIED_KEYS_STORAGE, JSON.stringify(pruned));
  } catch {
    // ignore quota errors
  }
}

function updateNotificationUi() {
  const supported = typeof Notification !== 'undefined';
  const enabled = supported && state.notificationsEnabled && Notification.permission === 'granted';
  dom.notifToggleBtn.classList.toggle('is-enabled', enabled);
  dom.notifToggleBtn.setAttribute('aria-pressed', String(enabled));
  dom.notifIconSlot.innerHTML = bellSvg(enabled);
  dom.notifLabel.textContent = enabled ? tr('notificationsOn') : tr('notificationsLabel');
  dom.notifToggleBtn.title = enabled ? tr('notificationsDisableTitle') : tr('notificationsEnableTitle');
}

async function toggleDesktopNotifications() {
  if (typeof Notification === 'undefined') {
    showToast(tr('notificationsUnsupported'));
    return;
  }

  if (state.notificationsEnabled && Notification.permission === 'granted') {
    state.notificationsEnabled = false;
    localStorage.setItem('sahl_notifications_enabled', '0');
    updateNotificationUi();
    showToast(tr('notificationsDisabledToast'));
    return;
  }

  let permission = Notification.permission;
  if (permission === 'default') {
    try {
      permission = await Notification.requestPermission();
    } catch {
      permission = 'denied';
    }
  }

  if (permission !== 'granted') {
    state.notificationsEnabled = false;
    localStorage.setItem('sahl_notifications_enabled', '0');
    updateNotificationUi();
    showToast(tr('notificationsDenied'));
    return;
  }

  state.notificationsEnabled = true;
  localStorage.setItem('sahl_notifications_enabled', '1');
  updateNotificationUi();
  showToast(tr('notificationsEnabledToast'));
  checkDueNotifications();
}

function triggerNativeNotification({ title, body, tag, onClickData }) {
  if (typeof Notification === 'undefined' || Notification.permission !== 'granted') return;
  try {
    const n = new Notification(title, {
      body,
      tag,
      icon: './icons/icon-192.png',
      badge: './icons/icon-192.png',
    });
    n.onclick = () => {
      window.focus();
      handleNotificationClick(onClickData);
      n.close();
    };
  } catch {
    // Fallback silently if Notification constructor is restricted
  }
}

function handleNotificationClick(data) {
  if (!data) return;
  if (data.kind === 'task' && data.id) {
    if (state.view === 'habits') setView('today');
    openTaskInspector(data.id);
  } else if (data.kind === 'habit' && data.id) {
    setView('habits');
    openHabitInspector(data.id);
  }
}

function currentMinuteOfDay() {
  const now = new Date();
  return now.getHours() * 60 + now.getMinutes();
}

function hhmmToMin(hhmm) {
  if (!hhmm || !/^\d{1,2}:\d{2}$/.test(hhmm)) return null;
  const [h, m] = hhmm.split(':').map(Number);
  return h * 60 + m;
}

function checkDueNotifications() {
  if (!state.user || !state.notificationsEnabled) return;
  if (typeof Notification === 'undefined' || Notification.permission !== 'granted') return;

  const today = todayIso();
  const nowMin = currentMinuteOfDay();
  const notified = loadNotifiedKeys();
  let changed = false;

  for (const task of state.tasks) {
    if (!isActiveTask(task) || task.dueDate !== today || !task.dueTime) continue;
    const dueMin = hhmmToMin(task.dueTime);
    if (dueMin == null) continue;
    if (nowMin === dueMin || nowMin === dueMin + 1) {
      const key = `task:${task.id}:${today}:${task.dueTime}`;
      if (notified[key]) continue;
      notified[key] = today;
      changed = true;
      playChime('reminder');
      triggerNativeNotification({
        title: tr('notificationTaskTitle'),
        body: task.title,
        tag: key,
        onClickData: { kind: 'task', id: task.id },
      });
    }
  }

  for (const habit of state.habits) {
    if (habit.archived || !habit.reminderTime) continue;
    if (!isHabitScheduled(habit, today)) continue;
    if (isHabitLogCompleted(habit, getLogFor(habit.id, today))) continue;
    const remMin = hhmmToMin(habit.reminderTime);
    if (remMin == null) continue;
    if (nowMin === remMin || nowMin === remMin + 1) {
      const key = `habit:${habit.id}:${today}:${habit.reminderTime}`;
      if (notified[key]) continue;
      notified[key] = today;
      changed = true;
      playChime('reminder');
      triggerNativeNotification({
        title: tr('notificationHabitTitle'),
        body: habit.name,
        tag: key,
        onClickData: { kind: 'habit', id: habit.id },
      });
    }
  }

  if (changed) saveNotifiedKeys(notified);
}

function startNotificationScheduler() {
  if (state.notifTimerId) clearInterval(state.notifTimerId);
  state.notifTimerId = setInterval(checkDueNotifications, 30000);
}

// ------------------------------------------------------------------ Focus Timer (Pomodoro)

function formatClock(totalSeconds) {
  const s = Math.max(0, Math.floor(totalSeconds));
  const m = Math.floor(s / 60);
  const rem = s % 60;
  return `${String(m).padStart(2, '0')}:${String(rem).padStart(2, '0')}`;
}

function renderFocusTimer() {
  const f = state.focus;
  const clock = formatClock(f.remainingSec);
  const isPaused = !f.running && f.remainingSec < f.presetMin * 60 && f.remainingSec > 0;

  dom.focusTimerDisplay.textContent = clock;
  dom.focusPopoverClock.textContent = clock;
  dom.focusTimerPill.classList.toggle('is-running', f.running);
  dom.focusTimerPill.classList.toggle('is-paused', isPaused);
  dom.focusTimerPill.setAttribute('aria-expanded', String(f.popoverOpen));
  dom.focusPopover.classList.toggle('hidden', !f.popoverOpen);

  dom.focusPlayIcon.innerHTML = f.running ? pauseSvg() : playSvg();
  dom.focusPlayLabel.textContent = f.running ? tr('focusTimerPause') : tr('focusTimerStart');

  document.querySelectorAll('.focus-preset-btn').forEach((btn) => {
    const mins = Number(btn.getAttribute('data-focus-min'));
    btn.classList.toggle('active', mins === f.presetMin);
    btn.textContent = tr('focusTimerPresetMin', { m: mins });
  });

  const linkedTask = f.linkedTaskId ? state.tasks.find((item) => item.id === f.linkedTaskId) : null;
  dom.focusLinkedTask.classList.toggle('hidden', !linkedTask);
  if (linkedTask) {
    dom.focusLinkedTaskTitle.textContent = linkedTask.title;
  }
}

function stopFocusInterval() {
  if (state.focus.intervalId) {
    clearInterval(state.focus.intervalId);
    state.focus.intervalId = null;
  }
}

function completeFocusSession() {
  stopFocusInterval();
  state.focus.running = false;
  state.focus.remainingSec = state.focus.presetMin * 60;
  state.focus.endTimeMs = 0;

  const linkedTask = state.focus.linkedTaskId
    ? state.tasks.find((item) => item.id === state.focus.linkedTaskId)
    : null;
  const body = linkedTask ? linkedTask.title : tr('focusTimerCompleteBody');

  playChime('focus');
  showToast(`${tr('focusTimerCompleteTitle')} — ${body}`);
  if (state.notificationsEnabled) {
    triggerNativeNotification({
      title: tr('focusTimerCompleteTitle'),
      body,
      tag: `focus-${Date.now()}`,
      onClickData: linkedTask ? { kind: 'task', id: linkedTask.id } : null,
    });
  }
  renderFocusTimer();
}

function startFocusTimer() {
  if (state.focus.running) return;
  state.focus.running = true;
  state.focus.endTimeMs = Date.now() + state.focus.remainingSec * 1000;
  stopFocusInterval();
  state.focus.intervalId = setInterval(() => {
    const left = Math.ceil((state.focus.endTimeMs - Date.now()) / 1000);
    if (left <= 0) {
      completeFocusSession();
      return;
    }
    state.focus.remainingSec = left;
    renderFocusTimer();
  }, 500);
  renderFocusTimer();
}

function pauseFocusTimer() {
  if (!state.focus.running) return;
  const left = Math.max(1, Math.ceil((state.focus.endTimeMs - Date.now()) / 1000));
  stopFocusInterval();
  state.focus.running = false;
  state.focus.remainingSec = left;
  state.focus.endTimeMs = 0;
  renderFocusTimer();
}

function resetFocusTimer() {
  stopFocusInterval();
  state.focus.running = false;
  state.focus.remainingSec = state.focus.presetMin * 60;
  state.focus.endTimeMs = 0;
  renderFocusTimer();
}

function setFocusPreset(minutes) {
  stopFocusInterval();
  state.focus.presetMin = minutes;
  state.focus.running = false;
  state.focus.remainingSec = minutes * 60;
  state.focus.endTimeMs = 0;
  renderFocusTimer();
}

function toggleFocusPopover(forceState) {
  state.focus.popoverOpen = typeof forceState === 'boolean' ? forceState : !state.focus.popoverOpen;
  renderFocusTimer();
}

// ------------------------------------------------------------------ Smart Category Combobox

function getCategoryMenuItems() {
  const query = dom.qaCategory.value.trim();
  const qLower = query.toLowerCase();
  const categories = extractCategories(state.tasks);
  const items = [];

  if (!query || tr('navInbox').toLowerCase().includes(qLower) || 'inbox'.includes(qLower)) {
    items.push({ kind: 'inbox', value: '', label: tr('categoryNoneInbox'), count: state.tasks.filter(isInboxTask).length });
  }

  for (const cat of categories) {
    if (!qLower || cat.key.includes(qLower)) {
      items.push({ kind: 'existing', value: cat.name, label: cat.name, count: cat.count });
    }
  }

  const exactExists =
    qLower === 'inbox' || categories.some((c) => c.key === qLower);
  if (query && !exactExists) {
    items.push({ kind: 'create', value: query, label: tr('categoryCreateNew', { name: query }), count: null });
  }

  return items;
}

function renderCategoryMenu() {
  const items = getCategoryMenuItems();
  if (state.qaCatActiveIdx >= items.length) state.qaCatActiveIdx = items.length - 1;
  dom.qaCategoryMenu.innerHTML = items
    .map(
      (item, idx) => `
      <button
        type="button"
        role="option"
        class="cat-option ${item.kind === 'create' ? 'is-create' : ''} ${idx === state.qaCatActiveIdx ? 'active' : ''}"
        data-cat-value="${esc(item.value)}"
      >
        <span class="cat-option-name" dir="auto">${esc(item.label)}</span>
        ${item.count != null && item.count > 0 ? `<span class="cat-option-count">${item.count}</span>` : ''}
      </button>`,
    )
    .join('');
}

function openCategoryMenu() {
  state.qaCatOpen = true;
  state.qaCatActiveIdx = -1;
  dom.qaCategory.setAttribute('aria-expanded', 'true');
  dom.qaCategoryMenu.classList.remove('hidden');
  renderCategoryMenu();
}

function closeCategoryMenu() {
  state.qaCatOpen = false;
  state.qaCatActiveIdx = -1;
  dom.qaCategory.setAttribute('aria-expanded', 'false');
  dom.qaCategoryMenu.classList.add('hidden');
}

// ------------------------------------------------------------------ Event Bindings

function bindEvents() {
  // Theme & Language toggles (auth screen + sidebar)
  const toggleTheme = () => {
    state.theme = state.theme === 'dark' ? 'light' : 'dark';
    applyTheme();
  };
  const toggleLang = () => {
    state.lang = state.lang === 'en' ? 'ar' : 'en';
    applyLanguage();
    renderAll();
  };

  dom.themeToggleBtn.addEventListener('click', toggleTheme);
  dom.authThemeBtn.addEventListener('click', toggleTheme);
  dom.langToggleBtn.addEventListener('click', toggleLang);
  dom.authLangBtn.addEventListener('click', toggleLang);

  // Google Sign-In
  dom.googleSignInBtn.addEventListener('click', async () => {
    dom.authError.classList.add('hidden');
    if (!navigator.onLine) {
      dom.authError.textContent = tr('signInOffline');
      dom.authError.classList.remove('hidden');
      return;
    }
    dom.googleSignInBtn.disabled = true;
    dom.googleSignInLabel.textContent = tr('signingIn');
    try {
      await signInWithGoogle();
    } catch (err) {
      console.warn('[SahlTasks] Google sign-in error:', err);
      const cancelled = err?.code === 'auth/popup-closed-by-user';
      dom.authError.textContent = cancelled ? tr('signInCancelled') : err?.message || tr('signInError');
      dom.authError.classList.remove('hidden');
    } finally {
      dom.googleSignInBtn.disabled = false;
      dom.googleSignInLabel.textContent = tr('signInGoogle');
    }
  });

  // Sign Out
  dom.signOutBtn.addEventListener('click', async () => {
    detachFirestoreListeners();
    closeInspector();
    await signOutUser();
    showToast(tr('toastSignedOut'));
  });

  // Sidebar navigation
  document.querySelectorAll('.sidebar-nav > .nav-item[data-view]').forEach((btn) => {
    btn.addEventListener('click', () => setView(btn.getAttribute('data-view')));
  });

  dom.categoriesList.addEventListener('click', (e) => {
    const btn = e.target.closest('[data-category]');
    if (!btn) return;
    setView('category', btn.getAttribute('data-category'));
  });

  dom.openSidebarBtn.addEventListener('click', openMobileSidebar);
  dom.closeSidebarBtn.addEventListener('click', closeMobileSidebar);
  dom.sidebarBackdrop.addEventListener('click', closeMobileSidebar);

  dom.closeInspectorBtn.addEventListener('click', closeInspector);
  dom.inspectorBackdrop.addEventListener('click', closeInspector);

  // Instant search
  dom.searchInput.addEventListener('input', () => {
    state.searchQuery = dom.searchInput.value;
    dom.clearSearchBtn.classList.toggle('hidden', !state.searchQuery);
    if (state.view === 'habits') renderHabitsView();
    else renderTasksView();
  });

  dom.clearSearchBtn.addEventListener('click', () => {
    state.searchQuery = '';
    dom.searchInput.value = '';
    dom.clearSearchBtn.classList.add('hidden');
    dom.searchInput.focus();
    if (state.view === 'habits') renderHabitsView();
    else renderTasksView();
  });

  // Overdue sort toggle (Closest first / Oldest first)
  dom.overdueSortBtn.addEventListener('click', () => {
    state.overdueOrder = state.overdueOrder === 'closest' ? 'oldest' : 'closest';
    localStorage.setItem('sahl_overdue_order', state.overdueOrder);
    renderHeader();
    renderTasksView();
  });

  // Notifications toggle
  dom.notifToggleBtn.addEventListener('click', toggleDesktopNotifications);

  // Focus Timer controls
  dom.focusTimerPill.addEventListener('click', (e) => {
    e.stopPropagation();
    toggleFocusPopover();
  });
  dom.focusPlayPauseBtn.addEventListener('click', () => {
    if (state.focus.running) pauseFocusTimer();
    else startFocusTimer();
  });
  dom.focusResetBtn.addEventListener('click', resetFocusTimer);
  dom.focusClearTaskBtn.addEventListener('click', () => {
    state.focus.linkedTaskId = null;
    renderFocusTimer();
  });
  document.querySelectorAll('.focus-preset-btn').forEach((btn) => {
    btn.addEventListener('click', () => {
      setFocusPreset(Number(btn.getAttribute('data-focus-min')) || 25);
    });
  });

  // Smart Category Combobox in Quick Add
  dom.qaCategory.addEventListener('focus', openCategoryMenu);
  dom.qaCategory.addEventListener('input', () => {
    if (!state.qaCatOpen) openCategoryMenu();
    else {
      state.qaCatActiveIdx = -1;
      renderCategoryMenu();
    }
  });
  dom.qaCategory.addEventListener('keydown', (e) => {
    const items = getCategoryMenuItems();
    if (e.key === 'ArrowDown') {
      e.preventDefault();
      if (!state.qaCatOpen) openCategoryMenu();
      state.qaCatActiveIdx = Math.min(items.length - 1, state.qaCatActiveIdx + 1);
      renderCategoryMenu();
    } else if (e.key === 'ArrowUp') {
      e.preventDefault();
      if (!state.qaCatOpen) openCategoryMenu();
      state.qaCatActiveIdx = Math.max(0, state.qaCatActiveIdx - 1);
      renderCategoryMenu();
    } else if (e.key === 'Enter' && state.qaCatOpen && state.qaCatActiveIdx >= 0 && items[state.qaCatActiveIdx]) {
      e.preventDefault();
      dom.qaCategory.value = items[state.qaCatActiveIdx].value;
      closeCategoryMenu();
    } else if (e.key === 'Escape' && state.qaCatOpen) {
      e.preventDefault();
      e.stopPropagation();
      closeCategoryMenu();
    }
  });
  dom.qaCategoryToggleBtn.addEventListener('click', (e) => {
    e.stopPropagation();
    if (state.qaCatOpen) closeCategoryMenu();
    else {
      dom.qaCategory.focus();
      openCategoryMenu();
    }
  });
  dom.qaCategoryMenu.addEventListener('click', (e) => {
    const opt = e.target.closest('[data-cat-value]');
    if (!opt) return;
    dom.qaCategory.value = opt.getAttribute('data-cat-value') || '';
    closeCategoryMenu();
  });

  // Close popovers on outside click
  document.addEventListener('click', (e) => {
    if (state.qaCatOpen && !dom.qaCategoryWrap.contains(e.target)) {
      closeCategoryMenu();
    }
    if (state.focus.popoverOpen && !dom.focusTimerWrap.contains(e.target)) {
      toggleFocusPopover(false);
    }
  });

  // New Habit button
  dom.newHabitHeaderBtn.addEventListener('click', () => openHabitInspector('NEW'));

  // Quick Add Bar
  dom.quickAddForm.addEventListener('submit', (e) => {
    e.preventDefault();
    createTaskFromQuickAdd();
  });

  document.querySelectorAll('[data-qa-date]').forEach((btn) => {
    btn.addEventListener('click', () => {
      const today = todayIso();
      const type = btn.getAttribute('data-qa-date');
      const target =
        type === 'today' ? today : type === 'tomorrow' ? addDaysIso(today, 1) : addDaysIso(today, 7);
      dom.qaDate.value = dom.qaDate.value === target ? '' : target;
      updateQuickAddDateChips();
    });
  });

  dom.qaDate.addEventListener('change', updateQuickAddDateChips);

  dom.qaNotesToggleBtn.addEventListener('click', () => {
    const willOpen = dom.qaNotesWrap.classList.contains('hidden');
    dom.qaNotesWrap.classList.toggle('hidden', !willOpen);
    dom.qaNotesToggleBtn.setAttribute('aria-expanded', String(willOpen));
    dom.qaNotesToggleBtn.classList.toggle('active', willOpen);
    if (willOpen) dom.qaNotes.focus();
  });

  // Delegated Task List clicks
  dom.tasksContainer.addEventListener('click', (e) => {
    const row = e.target.closest('.task-row[data-task-id]');
    if (!row) return;
    const taskId = row.getAttribute('data-task-id');
    const task = state.tasks.find((item) => item.id === taskId);
    if (!task) return;

    const actionEl = e.target.closest('[data-action]');
    if (actionEl) {
      const action = actionEl.getAttribute('data-action');
      e.stopPropagation();
      if (action === 'toggle-task') toggleTaskCompleted(task);
      else if (action === 'delete-task') deleteTaskTombstone(task);
      else if (action === 'resched-today') rescheduleTask(task, todayIso());
      else if (action === 'resched-tomorrow') rescheduleTask(task, addDaysIso(todayIso(), 1));
      else if (action === 'resched-week') rescheduleTask(task, addDaysIso(todayIso(), 7));
      return;
    }

    openTaskInspector(task.id);
  });

  // Delegated Habits View clicks
  dom.habitsContainer.addEventListener('click', async (e) => {
    const dayBtn = e.target.closest('[data-habit-day]');
    if (dayBtn) {
      state.habitSelectedDate = dayBtn.getAttribute('data-habit-day');
      state.openNoteHabitId = null;
      renderHeader();
      renderHabitsView();
      return;
    }

    const navBtn = e.target.closest('[data-habit-nav]');
    if (navBtn) {
      const nav = navBtn.getAttribute('data-habit-nav');
      const today = todayIso();
      if (nav === 'prev') {
        state.habitWindowEnd = addDaysIso(state.habitWindowEnd, -7);
        state.habitSelectedDate = addDaysIso(state.habitSelectedDate, -7);
      } else if (nav === 'next') {
        const nextEnd = addDaysIso(state.habitWindowEnd, 7);
        state.habitWindowEnd = nextEnd > today ? today : nextEnd;
        const nextSel = addDaysIso(state.habitSelectedDate, 7);
        state.habitSelectedDate = nextSel > today ? today : nextSel;
      } else if (nav === 'today') {
        state.habitWindowEnd = today;
        state.habitSelectedDate = today;
      } else if (nav === 'toggle-archived') {
        state.showArchivedHabits = !state.showArchivedHabits;
      }
      state.openNoteHabitId = null;
      renderHeader();
      renderHabitsView();
      return;
    }

    const actionBtn = e.target.closest('[data-habit-action]');
    if (!actionBtn) return;
    const card = actionBtn.closest('.habit-card[data-habit-id]');
    if (!card) return;
    const habit = state.habits.find((h) => h.id === card.getAttribute('data-habit-id'));
    if (!habit) return;

    const action = actionBtn.getAttribute('data-habit-action');
    if (action === 'toggle') {
      await toggleHabitCheckIn(habit, state.habitSelectedDate);
    } else if (action === 'inc') {
      await stepHabitCount(habit, state.habitSelectedDate, 1);
    } else if (action === 'dec') {
      await stepHabitCount(habit, state.habitSelectedDate, -1);
    } else if (action === 'edit') {
      openHabitInspector(habit.id);
    } else if (action === 'toggle-note') {
      state.openNoteHabitId = state.openNoteHabitId === habit.id ? null : habit.id;
      renderHabitsView();
      if (state.openNoteHabitId === habit.id) {
        const textarea = dom.habitsContainer.querySelector(
          `.habit-card[data-habit-id="${CSS.escape(habit.id)}"] .habit-note-input`,
        );
        if (textarea) textarea.focus();
      }
    } else if (action === 'cancel-note') {
      state.openNoteHabitId = null;
      renderHabitsView();
    } else if (action === 'save-note') {
      const textarea = card.querySelector('.habit-note-input');
      const noteText = textarea ? textarea.value : '';
      state.openNoteHabitId = null;
      await saveHabitDayNote(habit, state.habitSelectedDate, noteText);
      renderHabitsView();
    }
  });

  // Ctrl+Enter inside habit note editor saves immediately
  dom.habitsContainer.addEventListener('keydown', async (e) => {
    if ((e.ctrlKey || e.metaKey) && e.key === 'Enter' && e.target.classList.contains('habit-note-input')) {
      const card = e.target.closest('.habit-card[data-habit-id]');
      if (!card) return;
      const habit = state.habits.find((h) => h.id === card.getAttribute('data-habit-id'));
      if (!habit) return;
      state.openNoteHabitId = null;
      await saveHabitDayNote(habit, state.habitSelectedDate, e.target.value);
      renderHabitsView();
    }
  });

  // Keyboard shortcuts: / focuses search, N focuses quick add, Escape closes drawers
  document.addEventListener('keydown', (e) => {
    const tag = (e.target?.tagName || '').toLowerCase();
    const isTyping = tag === 'input' || tag === 'textarea' || tag === 'select';

    if (e.key === 'Escape') {
      if (state.focus.popoverOpen) toggleFocusPopover(false);
      else if (state.qaCatOpen) closeCategoryMenu();
      else if (state.inspectorMode) closeInspector();
      else closeMobileSidebar();
      return;
    }

    if (isTyping || !state.user) return;
    if (e.key === '/') {
      e.preventDefault();
      dom.searchInput.focus();
    } else if (e.key === 'n' && state.view !== 'habits' && state.view !== 'completed') {
      e.preventDefault();
      dom.qaTitle.focus();
    }
  });

  // Online / Offline listeners
  window.addEventListener('online', () => {
    state.online = true;
    updateSyncPill();
  });
  window.addEventListener('offline', () => {
    state.online = false;
    updateSyncPill();
  });

  // PWA Install Prompt
  window.addEventListener('beforeinstallprompt', (e) => {
    e.preventDefault();
    state.deferredInstallPrompt = e;
    dom.installPwaBtn.classList.remove('hidden');
  });

  dom.installPwaBtn.addEventListener('click', async () => {
    if (!state.deferredInstallPrompt) return;
    state.deferredInstallPrompt.prompt();
    const choice = await state.deferredInstallPrompt.userChoice;
    if (choice?.outcome === 'accepted') {
      dom.installPwaBtn.classList.add('hidden');
    }
    state.deferredInstallPrompt = null;
  });

  window.addEventListener('appinstalled', () => {
    dom.installPwaBtn.classList.add('hidden');
    state.deferredInstallPrompt = null;
  });
}

// ------------------------------------------------------------------ User Profile UI

function renderUserProfile(user) {
  const email = user.email || '';
  const name = user.displayName || email.split('@')[0] || 'User';
  dom.userName.textContent = name;
  dom.userEmail.textContent = email;

  if (user.photoURL) {
    dom.userAvatar.innerHTML = `<img src="${esc(user.photoURL)}" alt="" referrerpolicy="no-referrer" />`;
  } else {
    dom.userAvatar.textContent = name.trim().charAt(0).toUpperCase() || 'S';
  }
}

// ------------------------------------------------------------------ Boot & Service Worker

async function registerServiceWorker() {
  if (!('serviceWorker' in navigator)) return;
  try {
    await navigator.serviceWorker.register('./sw.js');
    navigator.serviceWorker.addEventListener('message', (event) => {
      if (event.data?.type === 'SAHL_NOTIFICATION_CLICK') {
        handleNotificationClick(event.data.data);
      }
    });
  } catch (err) {
    console.warn('[SahlTasks] SW registration skipped:', err);
  }
}

function boot() {
  applyTheme();
  applyLanguage();
  bindEvents();
  registerServiceWorker();
  startNotificationScheduler();

  // Never block initial auth restore (especially offline) on getRedirectResult
  consumeRedirectResult();

  let authResolved = false;
  const bootFallbackTimer = setTimeout(() => {
    if (!authResolved) {
      dom.bootScreen.classList.add('hidden');
      dom.authScreen.classList.remove('hidden');
    }
  }, 3500);

  subscribeAuth((user) => {
    authResolved = true;
    clearTimeout(bootFallbackTimer);
    state.user = user;
    dom.bootScreen.classList.add('hidden');

    if (user) {
      dom.authScreen.classList.add('hidden');
      dom.appShell.classList.remove('hidden');
      renderUserProfile(user);
      syncQuickAddDefaults();
      attachFirestoreListeners(user.uid);
      renderAll();
    } else {
      detachFirestoreListeners();
      state.tasks = [];
      state.habits = [];
      state.habitLogs = [];
      closeInspector();
      dom.appShell.classList.add('hidden');
      dom.authScreen.classList.remove('hidden');
    }
  });
}

boot();
