<div align="center">
  <img src="docs/banner.svg" alt="Sahl Tasks · سهل للمهام" width="100%"/><br/><br/>
  <a href="https://github.com/AliSherif1309/SahlTasks/releases/latest"><img src="https://img.shields.io/github/v/release/AliSherif1309/SahlTasks?label=Download%20APK&color=0B5D4B&style=for-the-badge" alt="Download APK"/></a>
  <a href="https://github.com/AliSherif1309/SahlTasks/actions"><img src="https://img.shields.io/github/actions/workflow/status/AliSherif1309/SahlTasks/build.yml?label=Build&color=1E8A70&style=for-the-badge" alt="Build"/></a>
  <img src="https://img.shields.io/badge/Language-Arabic%20%26%20English-D4AF37?style=for-the-badge" alt="Arabic & English"/>
  <img src="https://img.shields.io/badge/Privacy-Ad--Free%20%26%20Offline-073D32?style=for-the-badge" alt="Ad-Free & Offline"/>
</div>

## ✨ Highlights

| Feature | What it gives you |
|---|---|
| ✅ **Smart Views & Checklists** | Inbox, Today, Next 7 Days, All Active, Completed, Trash (restore or empty), custom color-coded lists, tags, quick-add parsing, and unlimited checklists with reordering and live progress bars. |
| 🔁 **Habits & Global Calendar** | Dedicated Habits tab with a global calendar, navigable day strip, scheduled vs. non-scheduled days, missed catch-up badges, persistent reminders, and per-day check-in notes. |
| 📅 **Calendar, Focus & Alerts** | Built-in Calendar view, Eisenhower Matrix, Focus stopwatch/timer, Statistics, Morning Briefing, interactive pinned mini-dashboard notification, priority alert cards, and Sahl Bloom completion sound. |
| 🔄 **Offline Sync & TickTick Import** | Deterministic per-device folder sync (`sahl_tasks_<deviceId>.json`, compatible with Sahl Sync), TickTick CSV tasks & habits import, JSON backup/restore via SAF, and home screen widgets. |
| 🌙 **Emerald & Gold Theme** | 100% pure platform Android Views with zero third-party runtime dependencies, full Arabic RTL, bundled offline **Thmanyah Sans**, and light & dark modes. |

## 📲 Install in Seconds

1. Tap **Download Latest APK** above.
2. Open the downloaded `.apk` file on your Android phone to install.
3. **Sahl Tasks** checks for new versions automatically so you stay up to date in one tap.

## 🛠️ Build & Test

Requires JDK 17 and Android SDK 35:

```bash
python3 -m unittest discover -s tools -p 'test_prepare_thmanyah.py'
./gradlew testDebugUnitTest lintDebug assembleDebug
python3 tools/prepare_thmanyah.py --check-apk app/build/outputs/apk/debug/app-debug.apk
```

🌿 The Sahl Apps Family · عائلة تطبيقات سهل  
A calm, ad-free, bilingual (Arabic & English) suite of everyday Android apps crafted in Emerald & Gold:

🎨 Sahl Theme · 🕌 Sahl Adhan · 🧭 Sahl Qibla · 📞 Sahl Phone · 👤 Sahl Contacts · 💬 Sahl Messages · 🎙️ Sahl Voice · 📷 Sahl Camera · 🖼️ Sahl Gallery · 📁 Sahl Files · 📄 Sahl PDF · 🛠️ Sahl Tools · ☁️ Sahl Sync · 📺 Sahl TV