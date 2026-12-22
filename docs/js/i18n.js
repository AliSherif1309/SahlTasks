const STRINGS = {
  en: {
    appName: 'SahlTasks',
    appTagline: 'Calm, offline-first tasks & habits synced with Android.',
    signInSubtitle: 'Sign in with Google to sync your tasks, habits, and daily check-in notes across Android and desktop.',
    signInGoogle: 'Continue with Google',
    signingIn: 'Signing in…',
    signInOffline: 'You are currently offline. Connect to the internet to sign in.',
    signInCancelled: 'Sign-in was cancelled.',
    signInError: 'Could not sign in. Please try again.',
    offlineReadyBadge: 'Offline-first · Real-time sync · Zero ads',

    navInbox: 'Inbox',
    navToday: 'Today & Overdue',
    navUpcoming: 'Upcoming',
    navAll: 'All Tasks',
    navCompleted: 'Completed',
    navHabits: 'Habits',
    navLists: 'Categories',
    navAllLists: 'Inbox',

    notificationsLabel: 'Alerts',
    notificationsOn: 'Alerts on',
    notificationsOff: 'Alerts off',
    notificationsEnableTitle: 'Enable desktop notifications',
    notificationsDisableTitle: 'Disable desktop notifications',
    notificationsUnsupported: 'Notifications are not supported in this browser.',
    notificationsDenied: 'Notifications are blocked by your browser settings.',
    notificationsEnabledToast: 'Desktop alerts enabled',
    notificationsDisabledToast: 'Desktop alerts disabled',
    notificationTaskTitle: 'Task due now',
    notificationHabitTitle: 'Habit reminder',

    focusTimerLabel: 'Focus',
    focusTimerStart: 'Start focus',
    focusTimerPause: 'Pause',
    focusTimerReset: 'Reset',
    focusTimerPresetMin: '{m}m',
    focusTimerLinkedTo: 'Focusing on',
    focusTimerNoTask: 'No linked task',
    focusTimerClearTask: 'Unlink task',
    focusTimerCompleteTitle: 'Focus session complete',
    focusTimerCompleteBody: 'Great work! Take a short break.',

    quickRescheduleToday: 'Today',
    quickRescheduleTomorrow: 'Tomorrow',
    quickRescheduleNextWeek: '+1w',
    quickRescheduleTitle: 'Reschedule',
    toastRescheduled: 'Rescheduled to {date}',

    categoryNoneInbox: 'Inbox (No category)',
    categoryCreateNew: 'Create "{name}"',
    categoryDropdownAria: 'Show categories',

    undoAction: 'Undo',
    toastUndone: 'Action undone',

    syncSynced: 'Synced',
    syncSyncing: 'Syncing…',
    syncOffline: 'Offline',
    syncError: 'Sync issue',
    signOut: 'Sign out',
    installApp: 'Install App',
    lightMode: 'Light mode',
    darkMode: 'Dark mode',
    switchLang: 'العربية',

    searchPlaceholder: 'Search tasks, notes, tags…',
    clearSearch: 'Clear search',
    overdueSortLabel: 'Overdue:',
    overdueClosest: 'Closest first',
    overdueOldest: 'Oldest first',

    quickAddPlaceholder: 'Add a task… (Press Enter)',
    quickAddNotesPlaceholder: 'Add notes (optional)…',
    quickAddCategoryPlaceholder: 'Category (e.g. Work)',
    quickAddBtn: 'Add',
    quickAddNotesToggle: 'Notes',
    presetToday: 'Today',
    presetTomorrow: 'Tomorrow',
    presetNextWeek: '+7d',
    presetClear: 'Clear',

    priorityNone: 'No priority',
    priorityLow: 'Low',
    priorityMedium: 'Medium',
    priorityHigh: 'High',

    recurrenceNone: 'No repeat',
    recurrenceDaily: 'Daily',
    recurrenceWeekly: 'Weekly',
    recurrenceMonthly: 'Monthly',
    recurrenceYearly: 'Yearly',
    recurrenceCustom: 'Custom repeat',

    sectionToday: 'Today',
    sectionOverdue: 'Overdue',
    sectionTomorrow: 'Tomorrow',
    sectionNext7: 'Next 7 Days',
    sectionLater: 'Later',
    sectionPinned: 'Pinned',
    sectionNoDueDate: 'No due date',

    emptyInboxTitle: 'Inbox is clear',
    emptyInboxSub: 'Tasks without a category will appear here.',
    emptyTodayTitle: 'All clear for today',
    emptyTodaySub: 'Add a task above or enjoy the calm.',
    emptyUpcomingTitle: 'No upcoming tasks',
    emptyUpcomingSub: 'Schedule tasks with future due dates to see them here.',
    emptyAllTitle: 'No active tasks',
    emptyAllSub: 'Capture your first task using the quick add bar above.',
    emptyCompletedTitle: 'No completed tasks yet',
    emptyCompletedSub: 'Completed tasks will appear here.',
    emptySearchTitle: 'No matching tasks',
    emptySearchSub: 'Try another keyword or clear your search.',
    emptyHabitsTitle: 'No habits yet',
    emptyHabitsSub: 'Create a daily or weekly habit to track streaks and daily check-in notes.',

    editTask: 'Task Details',
    taskTitleLabel: 'Title',
    taskNotesLabel: 'Notes',
    taskDueDateLabel: 'Due Date',
    taskDueTimeLabel: 'Due Time',
    taskPriorityLabel: 'Priority',
    taskRecurrenceLabel: 'Recurrence',
    taskCategoryLabel: 'Category / List',
    taskPinnedLabel: 'Pin to top',
    saveChanges: 'Save',
    markComplete: 'Mark complete',
    markIncomplete: 'Reopen task',
    deleteTask: 'Delete task',
    close: 'Close',
    cancel: 'Cancel',

    habitsTitle: 'Habits',
    newHabit: 'New Habit',
    editHabit: 'Edit Habit',
    habitNameLabel: 'Habit Name',
    habitNamePlaceholder: 'e.g. Read 20 pages, Morning walk…',
    habitNotesLabel: 'Description / Motivation',
    habitFrequencyLabel: 'Frequency',
    freqDaily: 'Every day',
    freqWeekdays: 'Specific days',
    freqWeekly: 'Weekly target',
    habitTargetDaysLabel: 'Scheduled Days',
    habitWeeklyTargetLabel: 'Days per week',
    habitGoalTypeLabel: 'Goal Type',
    goalCheck: 'Check-in (Yes/No)',
    goalCount: 'Counter (Target count)',
    habitTargetCountLabel: 'Daily Target',
    habitUnitLabel: 'Unit (optional)',
    habitUnitPlaceholder: 'pages, mins, cups…',
    habitColorLabel: 'Color',
    habitReminderLabel: 'Reminder Time',
    habitArchive: 'Archive habit',
    habitUnarchive: 'Restore habit',
    habitDelete: 'Delete habit',
    showArchived: 'Show archived',
    hideArchived: 'Hide archived',
    archivedSection: 'Archived',
    jumpToday: 'Today',
    scheduledHabits: 'Scheduled',
    otherHabits: 'Other habits',
    habitDoneCount: '{done} / {total} completed',
    streakLabel: '{n}d streak',
    streakWeeksLabel: '{n}w streak',
    bestStreakLabel: 'Best: {n}',
    rate30dLabel: '30d: {pct}%',
    weekProgressLabel: '{done}/{target} this week',
    checkInNoteBtn: 'Note',
    checkInNoteAdd: 'Add check-in note',
    checkInNotePlaceholder: 'Write a check-in note for {date}…',
    saveNote: 'Save note',
    noteSaved: 'Check-in note saved',
    completedOn: 'Completed',
    overdueBy: '{n}d overdue',
    dueToday: 'Today',
    dueTomorrow: 'Tomorrow',
    dueYesterday: 'Yesterday',

    toastTaskAdded: 'Task added',
    toastTaskUpdated: 'Task saved',
    toastTaskCompleted: 'Task completed',
    toastTaskNextCreated: 'Completed · next occurrence scheduled',
    toastTaskReopened: 'Task reopened',
    toastTaskDeleted: 'Task deleted',
    toastHabitSaved: 'Habit saved',
    toastHabitDeleted: 'Habit deleted',
    toastSignedOut: 'Signed out',
    confirmDeleteTask: 'Delete this task? This syncs to all your devices.',
    confirmDeleteHabit: 'Delete this habit? This syncs to all your devices.',

    daysShort: ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'],
    daysNarrow: ['M', 'T', 'W', 'T', 'F', 'S', 'S'],
  },
  ar: {
    appName: 'سهل للمهام',
    appTagline: 'مهام وعادات هادئة تعمل دون إنترنت وتتزامن لحظيًا مع أندرويد.',
    signInSubtitle: 'سجّل الدخول بحساب Google لمزامنة مهامك وعاداتك وملاحظات الإنجاز اليومي بين الهاتف والكمبيوتر.',
    signInGoogle: 'المتابعة عبر Google',
    signingIn: 'جارٍ تسجيل الدخول…',
    signInOffline: 'أنت غير متصل بالإنترنت حاليًا. اتصل بالشبكة لتسجيل الدخول.',
    signInCancelled: 'تم إلغاء تسجيل الدخول.',
    signInError: 'تعذر تسجيل الدخول. يرجى المحاولة مرة أخرى.',
    offlineReadyBadge: 'يعمل دون إنترنت · مزامنة لحظية · بدون إعلانات',

    navInbox: 'صندوق الوارد',
    navToday: 'اليوم والمتأخرة',
    navUpcoming: 'القادمة',
    navAll: 'كل المهام',
    navCompleted: 'المكتملة',
    navHabits: 'العادات',
    navLists: 'القوائم',
    navAllLists: 'الوارد',

    notificationsLabel: 'التنبيهات',
    notificationsOn: 'التنبيهات مفعّلة',
    notificationsOff: 'التنبيهات متوقفة',
    notificationsEnableTitle: 'تفعيل إشعارات سطح المكتب',
    notificationsDisableTitle: 'إيقاف إشعارات سطح المكتب',
    notificationsUnsupported: 'المتصفح لا يدعم الإشعارات.',
    notificationsDenied: 'تم حظر الإشعارات من إعدادات المتصفح.',
    notificationsEnabledToast: 'تم تفعيل إشعارات سطح المكتب',
    notificationsDisabledToast: 'تم إيقاف إشعارات سطح المكتب',
    notificationTaskTitle: 'موعد المهمة الآن',
    notificationHabitTitle: 'تذكير عادة',

    focusTimerLabel: 'تركيز',
    focusTimerStart: 'بدء التركيز',
    focusTimerPause: 'إيقاف مؤقت',
    focusTimerReset: 'إعادة ضبط',
    focusTimerPresetMin: '{m} د',
    focusTimerLinkedTo: 'التركيز على',
    focusTimerNoTask: 'بدون مهمة مرتبطة',
    focusTimerClearTask: 'فك الارتباط',
    focusTimerCompleteTitle: 'انتهت جلسة التركيز',
    focusTimerCompleteBody: 'أحسنت! خذ استراحة قصيرة.',

    quickRescheduleToday: 'اليوم',
    quickRescheduleTomorrow: 'غدًا',
    quickRescheduleNextWeek: '+أسبوع',
    quickRescheduleTitle: 'إعادة جدولة',
    toastRescheduled: 'أُعيدت الجدولة إلى {date}',

    categoryNoneInbox: 'صندوق الوارد (بدون قائمة)',
    categoryCreateNew: 'إنشاء "{name}"',
    categoryDropdownAria: 'عرض القوائم',

    undoAction: 'تراجع',
    toastUndone: 'تم التراجع عن الإجراء',

    syncSynced: 'تمت المزامنة',
    syncSyncing: 'جارٍ المزامنة…',
    syncOffline: 'غير متصل',
    syncError: 'خطأ في المزامنة',
    signOut: 'تسجيل الخروج',
    installApp: 'تثبيت التطبيق',
    lightMode: 'الوضع النهاري',
    darkMode: 'الوضع الليلي',
    switchLang: 'English',

    searchPlaceholder: 'ابحث في المهام، الملاحظات، الوسوم…',
    clearSearch: 'مسح البحث',
    overdueSortLabel: 'المتأخرة:',
    overdueClosest: 'الأقرب أولًا',
    overdueOldest: 'الأقدم أولًا',

    quickAddPlaceholder: 'أضف مهمة جديدة… (اضغط Enter)',
    quickAddNotesPlaceholder: 'أضف ملاحظات (اختياري)…',
    quickAddCategoryPlaceholder: 'القائمة (مثل: العمل)',
    quickAddBtn: 'إضافة',
    quickAddNotesToggle: 'ملاحظات',
    presetToday: 'اليوم',
    presetTomorrow: 'غدًا',
    presetNextWeek: '+7 أيام',
    presetClear: 'مسح',

    priorityNone: 'بدون أولوية',
    priorityLow: 'منخفضة',
    priorityMedium: 'متوسطة',
    priorityHigh: 'عالية',

    recurrenceNone: 'بدون تكرار',
    recurrenceDaily: 'يوميًا',
    recurrenceWeekly: 'أسبوعيًا',
    recurrenceMonthly: 'شهريًا',
    recurrenceYearly: 'سنويًا',
    recurrenceCustom: 'تكرار مخصص',

    sectionToday: 'اليوم',
    sectionOverdue: 'المتأخرة',
    sectionTomorrow: 'غدًا',
    sectionNext7: 'الأيام السبعة القادمة',
    sectionLater: 'لاحقًا',
    sectionPinned: 'مثبّتة',
    sectionNoDueDate: 'بدون تاريخ',

    emptyInboxTitle: 'صندوق الوارد فارغ',
    emptyInboxSub: 'ستظهر هنا المهام التي لا تنتمي إلى قائمة محددة.',
    emptyTodayTitle: 'يومك صافٍ تمامًا',
    emptyTodaySub: 'أضف مهمة جديدة من الأعلى أو استمتع بالهدوء.',
    emptyUpcomingTitle: 'لا توجد مهام قادمة',
    emptyUpcomingSub: 'المهام ذات التواريخ المستقبلية ستظهر هنا.',
    emptyAllTitle: 'لا توجد مهام نشطة',
    emptyAllSub: 'ابدأ بإضافة أول مهمة من شريط الإضافة السريعة.',
    emptyCompletedTitle: 'لا توجد مهام مكتملة بعد',
    emptyCompletedSub: 'ستظهر المهام التي تنجزها هنا.',
    emptySearchTitle: 'لا توجد نتائج مطابقة',
    emptySearchSub: 'جرّب كلمة أخرى أو امسح البحث.',
    emptyHabitsTitle: 'لا توجد عادات بعد',
    emptyHabitsSub: 'أنشئ عادة يومية أو أسبوعية لمتابعة السلسلة وملاحظات كل يوم.',

    editTask: 'تفاصيل المهمة',
    taskTitleLabel: 'العنوان',
    taskNotesLabel: 'الملاحظات',
    taskDueDateLabel: 'تاريخ الاستحقاق',
    taskDueTimeLabel: 'وقت الاستحقاق',
    taskPriorityLabel: 'الأولوية',
    taskRecurrenceLabel: 'التكرار',
    taskCategoryLabel: 'القائمة / التصنيف',
    taskPinnedLabel: 'تثبيت في الأعلى',
    saveChanges: 'حفظ',
    markComplete: 'إكمال المهمة',
    markIncomplete: 'إعادة الفتح',
    deleteTask: 'حذف المهمة',
    close: 'إغلاق',
    cancel: 'إلغاء',

    habitsTitle: 'العادات',
    newHabit: 'عادة جديدة',
    editHabit: 'تعديل العادة',
    habitNameLabel: 'اسم العادة',
    habitNamePlaceholder: 'مثل: قراءة 20 صفحة، مشي صباحي…',
    habitNotesLabel: 'وصف / دافع',
    habitFrequencyLabel: 'التكرار',
    freqDaily: 'يوميًا',
    freqWeekdays: 'أيام محددة',
    freqWeekly: 'هدف أسبوعي',
    habitTargetDaysLabel: 'الأيام المجدولة',
    habitWeeklyTargetLabel: 'أيام في الأسبوع',
    habitGoalTypeLabel: 'نوع الهدف',
    goalCheck: 'إنجاز (نعم/لا)',
    goalCount: 'عدّاد (عدد يومي)',
    habitTargetCountLabel: 'الهدف اليومي',
    habitUnitLabel: 'الوحدة (اختياري)',
    habitUnitPlaceholder: 'صفحة، دقيقة، كوب…',
    habitColorLabel: 'اللون',
    habitReminderLabel: 'وقت التذكير',
    habitArchive: 'أرشفة العادة',
    habitUnarchive: 'استعادة العادة',
    habitDelete: 'حذف العادة',
    showArchived: 'عرض المؤرشفة',
    hideArchived: 'إخفاء المؤرشفة',
    archivedSection: 'المؤرشفة',
    jumpToday: 'اليوم',
    scheduledHabits: 'مجدولة لهذا اليوم',
    otherHabits: 'عادات أخرى',
    habitDoneCount: 'أُنجز {done} من {total}',
    streakLabel: 'سلسلة {n} يوم',
    streakWeeksLabel: 'سلسلة {n} أسبوع',
    bestStreakLabel: 'الأفضل: {n}',
    rate30dLabel: '30 يومًا: {pct}%',
    weekProgressLabel: '{done}/{target} هذا الأسبوع',
    checkInNoteBtn: 'ملاحظة',
    checkInNoteAdd: 'أضف ملاحظة لليوم',
    checkInNotePlaceholder: 'اكتب ملاحظة الإنجاز ليوم {date}…',
    saveNote: 'حفظ الملاحظة',
    noteSaved: 'تم حفظ ملاحظة اليوم',
    completedOn: 'أُنجزت',
    overdueBy: 'متأخرة {n} يوم',
    dueToday: 'اليوم',
    dueTomorrow: 'غدًا',
    dueYesterday: 'أمس',

    toastTaskAdded: 'تمت إضافة المهمة',
    toastTaskUpdated: 'تم حفظ المهمة',
    toastTaskCompleted: 'تم إكمال المهمة',
    toastTaskNextCreated: 'تم الإكمال · وجُدول التكرار القادم',
    toastTaskReopened: 'تمت إعادة فتح المهمة',
    toastTaskDeleted: 'تم حذف المهمة',
    toastHabitSaved: 'تم حفظ العادة',
    toastHabitDeleted: 'تم حذف العادة',
    toastSignedOut: 'تم تسجيل الخروج',
    confirmDeleteTask: 'حذف هذه المهمة؟ سيتم مزامنة الحذف مع جميع أجهزتك.',
    confirmDeleteHabit: 'حذف هذه العادة؟ سيتم مزامنة الحذف مع جميع أجهزتك.',

    daysShort: ['إثنين', 'ثلاثاء', 'أربعاء', 'خميس', 'جمعة', 'سبت', 'أحد'],
    daysNarrow: ['ن', 'ث', 'ر', 'خ', 'ج', 'س', 'ح'],
  },
};

export function getStoredLang() {
  const saved = localStorage.getItem('sahl_lang');
  if (saved === 'ar' || saved === 'en') return saved;
  const nav = (navigator.language || '').toLowerCase();
  return nav.startsWith('ar') ? 'ar' : 'en';
}

export function applyLangToDocument(lang) {
  const safe = lang === 'ar' ? 'ar' : 'en';
  document.documentElement.lang = safe;
  document.documentElement.dir = safe === 'ar' ? 'rtl' : 'ltr';
  localStorage.setItem('sahl_lang', safe);
}

export function t(lang, key, vars = null) {
  const dict = STRINGS[lang] || STRINGS.en;
  let str = dict[key] ?? STRINGS.en[key] ?? key;
  if (vars) {
    for (const [k, v] of Object.entries(vars)) {
      str = str.replaceAll(`{${k}}`, String(v));
    }
  }
  return str;
}

export function getDayLabels(lang, narrow = false) {
  const dict = STRINGS[lang] || STRINGS.en;
  return narrow ? dict.daysNarrow : dict.daysShort;
}

export function formatTimeDisplay(hhmm, lang) {
  if (!hhmm || !/^\d{1,2}:\d{2}$/.test(hhmm)) return '';
  const [hStr, mStr] = hhmm.split(':');
  const h = Number(hStr);
  const m = Number(mStr);
  const date = new Date(2000, 0, 1, h, m);
  try {
    return new Intl.DateTimeFormat(lang === 'ar' ? 'ar-EG' : 'en-US', {
      hour: 'numeric',
      minute: '2-digit',
    }).format(date);
  } catch {
    return hhmm;
  }
}

export function formatShortDate(isoDate, todayIso, lang) {
  if (!isoDate) return '';
  if (isoDate === todayIso) return t(lang, 'dueToday');

  const d = parseLocalIsoDate(isoDate);
  const today = parseLocalIsoDate(todayIso);
  const diffDays = Math.round((d - today) / 86400000);
  if (diffDays === 1) return t(lang, 'dueTomorrow');
  if (diffDays === -1) return t(lang, 'dueYesterday');

  const sameYear = d.getFullYear() === today.getFullYear();
  try {
    return new Intl.DateTimeFormat(lang === 'ar' ? 'ar-EG' : 'en-US', {
      month: 'short',
      day: 'numeric',
      ...(sameYear ? {} : { year: 'numeric' }),
    }).format(d);
  } catch {
    return isoDate;
  }
}

export function formatFullDate(isoDate, lang) {
  if (!isoDate) return '';
  const d = parseLocalIsoDate(isoDate);
  try {
    return new Intl.DateTimeFormat(lang === 'ar' ? 'ar-EG' : 'en-US', {
      weekday: 'long',
      month: 'long',
      day: 'numeric',
    }).format(d);
  } catch {
    return isoDate;
  }
}

export function formatRecurrenceLabel(rule, lang) {
  if (!rule) return '';
  const upper = rule.toUpperCase();
  if (upper === 'DAILY:1' || upper === 'DAILY') return t(lang, 'recurrenceDaily');
  if (upper === 'WEEKLY:1' || upper === 'WEEKLY') return t(lang, 'recurrenceWeekly');
  if (upper === 'MONTHLY:1' || upper.startsWith('MONTHLY:1:') || upper === 'MONTHLY') {
    return t(lang, 'recurrenceMonthly');
  }
  if (upper === 'YEARLY:1' || upper.startsWith('YEARLY:1:') || upper === 'YEARLY') {
    return t(lang, 'recurrenceYearly');
  }
  return t(lang, 'recurrenceCustom');
}

function parseLocalIsoDate(iso) {
  const [y, m, d] = iso.split('-').map(Number);
  return new Date(y, (m || 1) - 1, d || 1);
}
