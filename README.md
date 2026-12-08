# Sahl Tasks · سهل للمهام

A calm, offline, ad-free task manager for Android crafted in **Emerald & Gold** as part of the **Sahl Apps** family.

## Highlights

- **100% Pure Platform Android** — Zero AndroidX, Material, Compose, Room, or third-party runtime dependencies.
- **Smart Views & Custom Lists** — Inbox, Today, Next 7 Days, All Active, Completed, Trash (with restore / empty trash), and custom color-coded lists.
- **Unlimited Checklists** — Add as many checklist items per task as you need, with fast Enter-to-add, inline editing, up/down reordering, and a live `done / total` progress bar.
- **Per-Device Folder Sync** — Pick any shared folder (such as one synced by **Sahl Sync**). Each device writes only `sahl_tasks_<deviceId>.json` and merges everyone's snapshots deterministically via per-record Last-Write-Wins with tombstone propagation.
- **TickTick CSV Import & JSON Backup** — Import directly from official TickTick backup `.csv` files (including checklists and subtasks) and export/restore full JSON backups via SAF.
- **Bilingual (Arabic & English)** — Full RTL support with bundled offline **Thmanyah Sans** Arabic typography.

## Build & Test

```bash
python3 -m unittest discover -s tools -p 'test_prepare_thmanyah.py'
./gradlew testDebugUnitTest lintDebug assembleDebug
python3 tools/prepare_thmanyah.py --check-apk app/build/outputs/apk/debug/app-debug.apk
```
