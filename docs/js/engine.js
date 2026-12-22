/**
 * Pure domain logic matching SahlTasks Android:
 * - CloudSyncEngine.kt schema (`users/{uid}/tasks`, `users/{uid}/habits`, `users/{uid}/habit_logs`)
 * - Models.kt `TaskRules` (Today prioritized above Overdue, Closest/Oldest overdue toggle)
 * - RecurrenceEngine.kt recurrence rules
 * - HabitEngine.kt scheduling, 7-day window & streak calculation
 */

export const HABIT_COLORS = [
  '#1E8A70',
  '#0B5D4B',
  '#E5BC54',
  '#3A7BD5',
  '#8E5BD0',
  '#D0645B',
  '#E39B3B',
  '#5F7A8A',
];

const ISO_DATE_RE = /^\d{4}-\d{2}-\d{2}$/;
const TIME_RE = /^(\d{1,2}):(\d{2})(?::\d{2})?$/;
const WEEKDAY_MAP = { MON: 1, TUE: 2, WED: 3, THU: 4, FRI: 5, SAT: 6, SUN: 7 };

// ------------------------------------------------------------------ Date Helpers

export function pad2(n) {
  return String(n).padStart(2, '0');
}

export function dateToIso(date) {
  return `${date.getFullYear()}-${pad2(date.getMonth() + 1)}-${pad2(date.getDate())}`;
}

export function todayIso() {
  return dateToIso(new Date());
}

export function isoToEpochDay(iso) {
  if (!iso || !ISO_DATE_RE.test(iso)) return null;
  const [y, m, d] = iso.split('-').map(Number);
  return Math.floor(Date.UTC(y, m - 1, d) / 86400000);
}

export function epochDayToIso(epochDay) {
  const dt = new Date(epochDay * 86400000);
  return `${dt.getUTCFullYear()}-${pad2(dt.getUTCMonth() + 1)}-${pad2(dt.getUTCDate())}`;
}

export function addDaysIso(iso, deltaDays) {
  const day = isoToEpochDay(iso);
  if (day === null) return iso;
  return epochDayToIso(day + deltaDays);
}

/** ISO day of week: Monday = 1 .. Sunday = 7 (matching java.time.DayOfWeek). */
export function isoWeekday(iso) {
  const [y, m, d] = iso.split('-').map(Number);
  const jsDay = new Date(Date.UTC(y, m - 1, d)).getUTCDay(); // 0=Sun..6=Sat
  return jsDay === 0 ? 7 : jsDay;
}

export function mondayOfWeekEpochDay(epochDay) {
  const dow = isoWeekday(epochDayToIso(epochDay)); // 1..7
  return epochDay - (dow - 1);
}

export function daysBetweenIso(fromIso, toIso) {
  const a = isoToEpochDay(fromIso);
  const b = isoToEpochDay(toIso);
  if (a === null || b === null) return 0;
  return b - a;
}

export function generateUuid() {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, (c) => {
    const r = (Math.random() * 16) | 0;
    const v = c === 'x' ? r : (r & 0x3) | 0x8;
    return v.toString(16);
  });
}

// ------------------------------------------------------------------ Normalization (CloudSyncEngine parity)

export function toEpochMs(raw) {
  if (raw == null) return 0;
  if (typeof raw === 'number' && Number.isFinite(raw)) return Math.max(0, Math.trunc(raw));
  if (typeof raw === 'object' && typeof raw.toMillis === 'function') {
    return Math.max(0, Math.trunc(raw.toMillis()));
  }
  if (typeof raw === 'object' && typeof raw.seconds === 'number') {
    return Math.max(0, Math.trunc(raw.seconds * 1000));
  }
  if (typeof raw === 'string') {
    const trimmed = raw.trim();
    const asNum = Number(trimmed);
    if (trimmed && Number.isFinite(asNum)) return Math.max(0, Math.trunc(asNum));
    const parsed = Date.parse(trimmed);
    return Number.isFinite(parsed) ? Math.max(0, Math.trunc(parsed)) : 0;
  }
  return 0;
}

export function normalizeDueDate(raw) {
  if (raw == null) return null;
  if (typeof raw === 'string') {
    const s = raw.trim().slice(0, 10);
    return ISO_DATE_RE.test(s) ? s : null;
  }
  if (typeof raw === 'number' && Number.isFinite(raw)) {
    const v = Math.trunc(raw);
    if (v >= 100_000_000) {
      const dt = new Date(v);
      return `${dt.getUTCFullYear()}-${pad2(dt.getUTCMonth() + 1)}-${pad2(dt.getUTCDate())}`;
    }
    return epochDayToIso(v);
  }
  return null;
}

export function normalizeTime(raw) {
  if (raw == null) return null;
  if (typeof raw === 'number' && Number.isFinite(raw)) {
    const mins = Math.trunc(raw);
    if (mins < 0 || mins > 1439) return null;
    return `${pad2(Math.floor(mins / 60))}:${pad2(mins % 60)}`;
  }
  if (typeof raw === 'string') {
    const m = TIME_RE.exec(raw.trim());
    if (!m) return null;
    const h = Number(m[1]);
    const min = Number(m[2]);
    if (h < 0 || h > 23 || min < 0 || min > 59) return null;
    return `${pad2(h)}:${pad2(min)}`;
  }
  return null;
}

export function timeToMinutes(hhmm) {
  if (!hhmm) return null;
  const m = TIME_RE.exec(hhmm);
  if (!m) return null;
  return Number(m[1]) * 60 + Number(m[2]);
}

export function normalizePriority(raw) {
  if (typeof raw === 'number' && Number.isFinite(raw)) {
    return Math.min(3, Math.max(0, Math.trunc(raw)));
  }
  if (typeof raw === 'string') {
    const s = raw.trim().toLowerCase();
    if (s === '3' || s === 'high' || s === 'urgent') return 3;
    if (s === '2' || s === 'medium' || s === 'med') return 2;
    if (s === '1' || s === 'low') return 1;
  }
  return 0;
}

export function normalizeRecurrence(raw) {
  const s = typeof raw === 'string' ? raw.trim() : '';
  if (!s || s.toLowerCase() === 'none') return '';
  switch (s.toLowerCase()) {
    case 'daily':
      return 'DAILY:1';
    case 'weekly':
      return 'WEEKLY:1';
    case 'monthly':
      return 'MONTHLY:1';
    case 'yearly':
      return 'YEARLY:1';
    default:
      return s;
  }
}

export function parseTagsCsv(csv) {
  if (!csv || typeof csv !== 'string') return [];
  const seen = new Set();
  const out = [];
  for (const part of csv.split(',')) {
    const clean = part.trim().replace(/^#+/, '').trim();
    if (!clean) continue;
    const key = clean.toLowerCase();
    if (!seen.has(key)) {
      seen.add(key);
      out.push(clean);
    }
  }
  return out;
}

export function normalizeTask(docId, data = {}) {
  const id = (typeof data.id === 'string' && data.id.trim()) || docId;
  const deleted = Boolean(data.deleted) || toEpochMs(data.deletedAt) > 0;
  const trashedAt = toEpochMs(data.trashedAt);
  const completed = Boolean(data.completed ?? data.isCompleted ?? false);
  const updatedAt = Math.max(toEpochMs(data.updatedAt), toEpochMs(data.deletedAt));
  return {
    id,
    title: typeof data.title === 'string' ? data.title : '',
    notes: typeof data.notes === 'string' ? data.notes : '',
    dueDate: normalizeDueDate(data.dueDate ?? data.dueDateEpochDay),
    dueTime: normalizeTime(data.dueTime ?? data.dueTimeMin),
    priority: normalizePriority(data.priority),
    completed,
    completedAt: completed ? toEpochMs(data.completedAt) : 0,
    recurrence: normalizeRecurrence(data.recurrence ?? data.recurrenceRule),
    category: typeof data.category === 'string' ? data.category.trim() : '',
    listId: typeof data.listId === 'string' && data.listId.trim() ? data.listId.trim() : null,
    tagsCsv: typeof data.tagsCsv === 'string' ? data.tagsCsv : '',
    tags: parseTagsCsv(data.tagsCsv),
    isPinnedToTop: Boolean(data.isPinnedToTop),
    sortOrder: typeof data.sortOrder === 'number' ? data.sortOrder : 0,
    createdAt: toEpochMs(data.createdAt),
    updatedAt,
    trashedAt,
    deleted,
  };
}

export function normalizeTargetDays(raw) {
  let parts = [];
  if (Array.isArray(raw)) {
    parts = raw;
  } else if (typeof raw === 'string' && raw.trim()) {
    parts = raw.split(',');
  }
  const out = new Set();
  for (const item of parts) {
    let n = null;
    if (typeof item === 'number' && Number.isFinite(item)) {
      n = Math.trunc(item);
    } else if (typeof item === 'string') {
      const trimmed = item.trim().toUpperCase();
      if (/^\d+$/.test(trimmed)) n = Number(trimmed);
      else n = WEEKDAY_MAP[trimmed.slice(0, 3)] ?? null;
    }
    if (n === 0) n = 7;
    if (n != null && n >= 1 && n <= 7) out.add(n);
  }
  return Array.from(out).sort((a, b) => a - b);
}

export function normalizeFrequency(raw, targetDays) {
  const s = typeof raw === 'string' ? raw.trim().toLowerCase() : '';
  if (s === 'daily') return 'daily';
  if (s === 'weekdays' || s === 'custom' || s === 'specific_days') return 'weekdays';
  if (s === 'weekly' || s === 'weekly_target') return 'weekly';
  return targetDays.length > 0 && targetDays.length < 7 ? 'weekdays' : 'daily';
}

export function normalizeHabit(docId, data = {}) {
  const id = (typeof data.id === 'string' && data.id.trim()) || docId;
  const deleted = Boolean(data.deleted) || toEpochMs(data.deletedAt) > 0;
  const targetDays = normalizeTargetDays(data.targetDays ?? data.weekdaysCsv);
  const frequency = normalizeFrequency(data.frequency ?? data.frequencyType, targetDays);
  const rawColor = (data.color ?? data.colorHex ?? '').toString().trim();
  const color = /^#[0-9a-fA-F]{6}([0-9a-fA-F]{2})?$/.test(rawColor) ? rawColor : HABIT_COLORS[0];
  const rawGoal = (data.goalType || 'CHECK').toString().toUpperCase();
  const goalType = rawGoal === 'COUNT' ? 'COUNT' : 'CHECK';
  const targetCount = Math.max(1, Number.isFinite(Number(data.targetCount)) ? Math.trunc(Number(data.targetCount)) : 1);
  const weeklyTarget = Math.max(
    1,
    Math.min(7, Number.isFinite(Number(data.weeklyTarget)) ? Math.trunc(Number(data.weeklyTarget)) : 3),
  );
  return {
    id,
    name: typeof data.name === 'string' ? data.name : '',
    notes: typeof data.notes === 'string' ? data.notes : '',
    frequency,
    targetDays: frequency === 'daily' ? [1, 2, 3, 4, 5, 6, 7] : targetDays,
    weeklyTarget,
    goalType,
    targetCount,
    unitLabel: typeof data.unitLabel === 'string' ? data.unitLabel : '',
    reminderTime: normalizeTime(data.reminderTime ?? data.reminderTimeMin),
    color,
    archived: Boolean(data.archived ?? data.isArchived ?? false),
    sortOrder: typeof data.sortOrder === 'number' ? data.sortOrder : 0,
    createdAt: toEpochMs(data.createdAt),
    updatedAt: Math.max(toEpochMs(data.updatedAt), toEpochMs(data.deletedAt)),
    deleted,
    promptNoteOnCheckIn: Boolean(data.promptNoteOnCheckIn),
  };
}

export function habitLogDocId(habitId, dateIso) {
  return `${habitId}_${dateIso}`;
}

export function parseHabitLogDocId(docId) {
  const idx = docId.lastIndexOf('_');
  if (idx <= 0 || idx >= docId.length - 1) return null;
  const habitId = docId.slice(0, idx);
  const date = docId.slice(idx + 1);
  if (!ISO_DATE_RE.test(date)) return null;
  return { habitId, date };
}

export function normalizeHabitLog(docId, data = {}) {
  const parsed = parseHabitLogDocId(docId);
  const habitId = (typeof data.habitId === 'string' && data.habitId.trim()) || parsed?.habitId || '';
  const date = normalizeDueDate(data.date ?? data.epochDay) || parsed?.date || '';
  if (!habitId || !date) return null;
  const deleted = Boolean(data.deleted) || toEpochMs(data.deletedAt) > 0;
  const value =
    typeof data.value === 'number' && Number.isFinite(data.value) ? Math.max(0, Math.trunc(data.value)) : null;
  const completed = Boolean(data.completed ?? (value != null && value > 0 && !deleted));
  return {
    docId: habitLogDocId(habitId, date),
    habitId,
    date,
    epochDay: isoToEpochDay(date),
    completed: !deleted && completed,
    value: deleted ? 0 : value ?? (completed ? 1 : 0),
    note: typeof data.note === 'string' ? data.note : '',
    updatedAt: Math.max(toEpochMs(data.updatedAt), toEpochMs(data.deletedAt)),
    deleted,
  };
}

// ------------------------------------------------------------------ Task Filtering & Sorting

export function isActiveTask(task) {
  return !task.deleted && task.trashedAt === 0 && !task.completed;
}

/**
 * Matches Android Models.kt `SmartView.INBOX` (!isCompleted && listId == null)
 * and CloudSyncEngine.kt (empty or "Inbox" category maps to listId = null).
 */
export function isInboxTask(task) {
  if (!isActiveTask(task)) return false;
  if (task.listId && task.listId.trim()) return false;
  const cat = (task.category || '').trim().toLowerCase();
  return !cat || cat === 'inbox';
}

export function isVisibleCompletedTask(task) {
  return !task.deleted && task.trashedAt === 0 && task.completed;
}

export function matchesSearch(task, query) {
  const q = (query || '').trim().toLowerCase();
  if (!q) return true;
  const qTag = q.startsWith('#') ? q.slice(1) : q;
  return (
    task.title.toLowerCase().includes(q) ||
    task.notes.toLowerCase().includes(q) ||
    task.category.toLowerCase().includes(q) ||
    task.tagsCsv.toLowerCase().includes(qTag)
  );
}

function comparePinned(a, b) {
  return (b.isPinnedToTop ? 1 : 0) - (a.isPinnedToTop ? 1 : 0);
}

function compareDueTime(a, b) {
  const ma = timeToMinutes(a.dueTime) ?? 99999;
  const mb = timeToMinutes(b.dueTime) ?? 99999;
  return ma - mb;
}

function comparePriorityAndOrder(a, b) {
  if (b.priority !== a.priority) return b.priority - a.priority;
  if (a.sortOrder !== b.sortOrder) return a.sortOrder - b.sortOrder;
  return (b.createdAt || b.updatedAt) - (a.createdAt || a.updatedAt);
}

/**
 * Matches Android Models.kt `TaskRules.dueComparator` + `overdueComparator`:
 * - Due-today tasks ALWAYS come before overdue tasks.
 * - Overdue tasks sort by `closest` (dueDate DESC, yesterday first) or `oldest` (dueDate ASC).
 */
export function sortDueTasks(tasks, today, overdueOrder = 'closest') {
  return [...tasks].sort((a, b) => {
    const pin = comparePinned(a, b);
    if (pin !== 0) return pin;

    const bucket = (t) => {
      if (!t.dueDate) return 3;
      if (t.dueDate === today) return 0;
      if (t.dueDate < today) return 1;
      return 2;
    };
    const ba = bucket(a);
    const bb = bucket(b);
    if (ba !== bb) return ba - bb;

    if (ba === 1) {
      // Overdue
      if (a.dueDate !== b.dueDate) {
        return overdueOrder === 'oldest'
          ? a.dueDate.localeCompare(b.dueDate)
          : b.dueDate.localeCompare(a.dueDate);
      }
    } else if (ba === 2) {
      // Future
      if (a.dueDate !== b.dueDate) return a.dueDate.localeCompare(b.dueDate);
    }

    const tm = compareDueTime(a, b);
    if (tm !== 0) return tm;

    return comparePriorityAndOrder(a, b);
  });
}

export function partitionTodayAndOverdue(tasks, today, overdueOrder = 'closest') {
  const active = tasks.filter((task) => isActiveTask(task) && task.dueDate && task.dueDate <= today);
  const dueToday = sortDueTasks(
    active.filter((task) => task.dueDate === today),
    today,
    overdueOrder,
  );
  const overdue = sortDueTasks(
    active.filter((task) => task.dueDate < today),
    today,
    overdueOrder,
  );
  return { dueToday, overdue };
}

export function groupUpcomingTasks(tasks, today) {
  const tomorrow = addDaysIso(today, 1);
  const plus7 = addDaysIso(today, 7);
  const future = sortDueTasks(
    tasks.filter((task) => isActiveTask(task) && task.dueDate && task.dueDate > today),
    today,
    'closest',
  );
  return {
    tomorrow: future.filter((task) => task.dueDate === tomorrow),
    next7: future.filter((task) => task.dueDate > tomorrow && task.dueDate <= plus7),
    later: future.filter((task) => task.dueDate > plus7),
  };
}

export function sortCompletedTasks(tasks) {
  return [...tasks]
    .filter(isVisibleCompletedTask)
    .sort((a, b) => (b.completedAt || b.updatedAt) - (a.completedAt || a.updatedAt));
}

export function extractCategories(tasks) {
  const counts = new Map();
  const display = new Map();
  const listIds = new Map();
  for (const task of tasks) {
    if (!isActiveTask(task) || !task.category) continue;
    const key = task.category.toLowerCase();
    if (key === 'inbox') continue;
    if (!display.has(key)) display.set(key, task.category);
    if (!listIds.has(key) && task.listId) listIds.set(key, task.listId);
    counts.set(key, (counts.get(key) || 0) + 1);
  }
  return Array.from(counts.entries())
    .sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0]))
    .map(([key, count]) => ({
      key,
      name: display.get(key),
      count,
      listId: listIds.get(key) || null,
    }));
}

// ------------------------------------------------------------------ Recurrence Engine

function addMonthsClamped(iso, months, anchorDay = null) {
  const [y, m, d] = iso.split('-').map(Number);
  const anchor = anchorDay || d;
  const totalMonths = y * 12 + (m - 1) + months;
  const targetYear = Math.floor(totalMonths / 12);
  const targetMonth = (totalMonths % 12) + 1;
  const maxDay = new Date(Date.UTC(targetYear, targetMonth, 0)).getUTCDate();
  return `${targetYear}-${pad2(targetMonth)}-${pad2(Math.min(anchor, maxDay))}`;
}

export function computeNextDueDate(rule, dueDateIso, completionDateIso) {
  const normalized = normalizeRecurrence(rule);
  if (!normalized) return null;

  const baseIso = dueDateIso || completionDateIso;
  if (!baseIso || !ISO_DATE_RE.test(baseIso)) return null;

  // Handle simple RRULE:FREQ=...;INTERVAL=...
  if (normalized.startsWith('RRULE:')) {
    const fields = Object.fromEntries(
      normalized
        .slice(6)
        .split(';')
        .map((pair) => {
          const [k, v] = pair.split('=');
          return [k?.toUpperCase(), v];
        }),
    );
    const freq = fields.FREQ;
    const every = Math.max(1, Number(fields.INTERVAL) || 1);
    const fromComp = fields.FROMCOMPLETION === '1';
    const ref = fromComp ? completionDateIso : baseIso;
    const anchor = Number(fields.ANCHOR) || null;
    if (freq === 'DAILY') return addDaysIso(ref, every);
    if (freq === 'WEEKLY') return addDaysIso(ref, every * 7);
    if (freq === 'MONTHLY') return addMonthsClamped(ref, every, anchor);
    if (freq === 'YEARLY') return addMonthsClamped(ref, every * 12, anchor);
    return null;
  }

  const parts = normalized.split(':');
  if (parts.length < 2 || parts.length > 3) return null;
  const kind = parts[0].toUpperCase();

  if (kind === 'AFTER_COMPLETE') {
    const m = /^([1-9]\d{0,3})([DWMY])$/i.exec(parts[1]);
    if (!m) return null;
    const amount = Number(m[1]);
    const unit = m[2].toUpperCase();
    if (unit === 'D') return addDaysIso(completionDateIso, amount);
    if (unit === 'W') return addDaysIso(completionDateIso, amount * 7);
    if (unit === 'M') return addMonthsClamped(completionDateIso, amount);
    return addMonthsClamped(completionDateIso, amount * 12);
  }

  const every = Number(parts[1]);
  if (!Number.isInteger(every) || every < 1 || every > 9999) return null;
  const extra = parts[2] || '';

  if (kind === 'DAILY') return addDaysIso(baseIso, every);

  if (kind === 'WEEKLY') {
    if (!extra) return addDaysIso(baseIso, every * 7);
    const days = extra
      .split(',')
      .map((tok) => WEEKDAY_MAP[tok.trim().toUpperCase().slice(0, 3)])
      .filter(Boolean)
      .sort((a, b) => a - b);
    if (!days.length) return addDaysIso(baseIso, every * 7);
    const curDow = isoWeekday(baseIso);
    const baseEpoch = isoToEpochDay(baseIso);
    const mondayEpoch = baseEpoch - (curDow - 1);
    const later = days.find((d) => d > curDow);
    if (later != null) return epochDayToIso(mondayEpoch + (later - 1));
    return epochDayToIso(mondayEpoch + every * 7 + (days[0] - 1));
  }

  if (kind === 'MONTHLY') {
    const anchor = extra && /^\d+$/.test(extra) ? Number(extra) : null;
    return addMonthsClamped(baseIso, every, anchor);
  }

  if (kind === 'YEARLY') {
    const anchor = extra && /^\d+$/.test(extra) ? Number(extra) : null;
    return addMonthsClamped(baseIso, every * 12, anchor);
  }

  return null;
}

// ------------------------------------------------------------------ Habit Engine (HabitEngine.kt parity)

export function habitTargetCount(habit) {
  return habit.goalType === 'COUNT' ? Math.max(1, habit.targetCount || 1) : 1;
}

export function isHabitScheduled(habit, dateIso) {
  if (habit.frequency === 'daily' || habit.frequency === 'weekly') return true;
  if (habit.frequency === 'weekdays') {
    return habit.targetDays.includes(isoWeekday(dateIso));
  }
  return true;
}

export function isHabitLogCompleted(habit, log) {
  if (!log || log.deleted) return false;
  const target = habitTargetCount(habit);
  if (habit.goalType === 'COUNT') {
    return log.value >= target || (log.completed && log.value === 0);
  }
  return log.completed || log.value >= 1;
}

export function getSevenDayWindow(windowEndIso) {
  const days = [];
  for (let i = 6; i >= 0; i--) {
    days.push(addDaysIso(windowEndIso, -i));
  }
  return days;
}

export function computeHabitStats(habit, habitLogs, today) {
  const todayEpoch = isoToEpochDay(today);
  const startEpoch =
    habit.createdAt > 0 ? isoToEpochDay(dateToIso(new Date(habit.createdAt))) : null;

  const completedDays = new Set();
  for (const log of habitLogs) {
    if (log.habitId !== habit.id || log.deleted) continue;
    if (log.epochDay == null || log.epochDay > todayEpoch) continue;
    if (!isHabitScheduled(habit, log.date)) continue;
    if (isHabitLogCompleted(habit, log)) {
      completedDays.add(log.epochDay);
    }
  }

  const weekStart = mondayOfWeekEpochDay(todayEpoch);
  let currentWeekProgress = 0;
  for (let d = weekStart; d <= todayEpoch; d++) {
    if (completedDays.has(d)) currentWeekProgress++;
  }

  const rateStart = startEpoch != null ? Math.max(todayEpoch - 29, startEpoch) : todayEpoch - 29;
  let scheduled30 = 0;
  let completed30 = 0;
  for (let d = rateStart; d <= todayEpoch; d++) {
    if (isHabitScheduled(habit, epochDayToIso(d))) {
      scheduled30++;
      if (completedDays.has(d)) completed30++;
    }
  }
  const completionRate30d = scheduled30 === 0 ? 0 : completed30 / scheduled30;

  if (
    completedDays.size === 0 ||
    (habit.frequency === 'weekdays' && habit.targetDays.length === 0)
  ) {
    return {
      currentStreak: 0,
      bestStreak: 0,
      totalCompletions: 0,
      completionRate30d,
      currentWeekProgress,
    };
  }

  if (habit.frequency === 'weekly') {
    const weeklyTarget = Math.max(1, habit.weeklyTarget || 1);
    const weekCounts = new Map();
    for (const d of completedDays) {
      const ws = mondayOfWeekEpochDay(d);
      weekCounts.set(ws, (weekCounts.get(ws) || 0) + 1);
    }
    const goodWeeks = Array.from(weekCounts.entries())
      .filter(([, count]) => count >= weeklyTarget)
      .map(([ws]) => ws)
      .sort((a, b) => a - b);
    const goodSet = new Set(goodWeeks);

    let best = 0;
    let streak = 0;
    let prev = null;
    for (const ws of goodWeeks) {
      streak = prev != null && ws - prev === 7 ? streak + 1 : 1;
      best = Math.max(best, streak);
      prev = ws;
    }

    let cursor = goodSet.has(weekStart) ? weekStart : weekStart - 7;
    let current = 0;
    while (goodSet.has(cursor)) {
      current++;
      cursor -= 7;
    }

    return {
      currentStreak: current,
      bestStreak: best,
      totalCompletions: completedDays.size,
      completionRate30d,
      currentWeekProgress,
    };
  }

  const sortedDays = Array.from(completedDays).sort((a, b) => a - b);
  const nextScheduled = (day) => {
    let next = day + 1;
    let guard = 0;
    while (!isHabitScheduled(habit, epochDayToIso(next)) && guard++ < 14) next++;
    return next;
  };
  const prevScheduled = (day) => {
    let prev = day - 1;
    let guard = 0;
    while (!isHabitScheduled(habit, epochDayToIso(prev)) && guard++ < 14) prev--;
    return prev;
  };

  let best = 0;
  let streak = 0;
  let prev = null;
  for (const day of sortedDays) {
    streak = prev != null && nextScheduled(prev) === day ? streak + 1 : 1;
    best = Math.max(best, streak);
    prev = day;
  }

  let cursor = todayEpoch;
  let guard = 0;
  while (!isHabitScheduled(habit, epochDayToIso(cursor)) && guard++ < 14) cursor--;
  if (cursor === todayEpoch && !completedDays.has(cursor)) {
    cursor = prevScheduled(cursor);
  }
  let current = 0;
  while (completedDays.has(cursor)) {
    current++;
    cursor = prevScheduled(cursor);
  }

  return {
    currentStreak: current,
    bestStreak: best,
    totalCompletions: completedDays.size,
    completionRate30d,
    currentWeekProgress,
  };
}
