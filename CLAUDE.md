# FocusGuard — context for Claude Code

Offline Android app (Kotlin, Jetpack Compose/Material3, Hilt, Room v5, DataStore, WorkManager) that blocks
Instagram Reels / YouTube Shorts, runs focus sessions & schedules, daily app limits with a Regain-style mindful
pause, goals/streaks, stats (dataviz), a home-screen widget, and offline JSON backup/restore.
Package `com.focusguard.app`, minSdk 26, targetSdk 35, compileSdk 36. **No INTERNET permission — keep it that way.**
See README.md for the feature list.

## Build & test
- `./gradlew.bat assembleDebug testDebugUnitTest` (JVM unit tests in `app/src/test`, all must pass).
- Device testing is over USB on the owner's OnePlus (ColorOS):
  adb = `$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe`; install with `install -r --user 0`;
  launch apps with `monkey -p <pkg> -c android.intent.category.LAUNCHER 1`; find/tap UI via `uiautomator dump`.
- Debug-only health check trigger: `adb shell am broadcast -a com.focusguard.app.DEBUG_HEALTH_CHECK -n com.focusguard.app/.debug.DebugHealthReceiver`.
- OnePlus quirks: adb `pm grant`/appops grants are blocked; force-stop drops the accessibility service; the
  logcat buffer rotates fast (stream with `logcat -s FocusGuard:V` to a file); installs may wait on a security prompt.
- Room schema changes need a migration in `data/db/AppDatabase.kt` + registration in `di/AppModule.kt`.
- Backup format (`backup/BackupManager.kt`) must stay backward compatible (new fields need defaults).

## Architecture map
- `service/BlockerAccessibilityService.kt` — today does everything: foreground detection, whole-app blocks
  (focus/schedule), app limits → `pause/PauseActivity` (mindful pause / times-up / limit reached + 5 s Continue),
  5-min usage reminders, Reels/Shorts detection (view-ID rules in `assets/detection_rules.json`), Reels allowance +
  floating counter (`ReelsCounterBubble`), strict-mode self-protection.
- `service/GuardService.kt` — Regain-style keep-alive foreground service (stopWithTask=false, START_STICKY, restart on task removal, boot/update receiver).
- `data/goals` — GoalEngine (incl. APP_LIMITS goal, judged only from each limit's `createdDay`), streaks, weekly report.
- `work/HealthWorker.kt` — every 15 min: service-off alert, app-update re-check notice, weekly report, widget refresh.
- `widget/TodayWidget.kt` — RemoteViews widget (screen time, streak, Reels/allowance, tightest limit, focus countdown).
- UI: `ui/screens/*`, single floating nav pill (`ui/components/Components.kt`, `LocalBottomBarSpace` for bottom padding).

## Reverse-engineering references
NoScroll / Regain / Block / BrainPal APKs were analysed with REA (JADX) for approaches only; no code or assets copied.
Regain: usage-stats `MyMonitorService` + overlay; accessibility optional. Block: same (`fgappscanner`, optional a11y).

## In progress / next (as of v1.0.0)
1. **Regain approach (requested):** move whole-app logic (focus/schedule blocks, limits, pause, reminders) out of the
   accessibility service into a Usage-Access monitor in `GuardService` + "Display over other apps" (SYSTEM_ALERT_WINDOW)
   so banking apps stop refusing to open; accessibility becomes optional (Reels/Shorts + counter only).
2. Owner reported "a few bugs" — details not yet provided.
3. Reminder cadence restarted once early in a visit; diagnostic log line in `startReminders` to confirm the cause.
4. Widget showed 13 Reels vs allowance 3 — verify counting vs blocking.
5. Unverified on device: split-screen blocking, `:id/reply_bar_edittext` (Reels-from-chats), Sunday weekly notification.
6. Remote git repo: owner will provide the URL later (branch `master`).
