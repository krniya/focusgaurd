# FocusGuard 1.1.0

Offline Android productivity app: blocks Instagram Reels / YouTube Shorts, and a focus mode that blocks apps you mark as distracting.

## Principles
- **Fully offline.** No `INTERNET` permission in the manifest, no analytics, no remote config. Detection rules ship in `assets/detection_rules.json`.
- **User owns the data.** Cloud backup/device transfer is disabled; the in-app **Backup & restore** writes a JSON file through the system file picker (no storage permission).

## Open it
1. Open the `FocusGuard/` folder in Android Studio (Ladybug or newer, JDK 17). It will sync and generate the Gradle wrapper.
2. Run on a device/emulator (minSdk 26).
3. In the app: *Enable blocking service* -> turn on FocusGuard in Accessibility settings.

## Layout
```
app/src/main
  assets/detection_rules.json     view-ID signatures for Reels/Shorts (VERIFY per app version)
  java/com/focusguard/app
    FocusGuardApp.kt              Hilt app, seeds default rules on first run
    MainActivity.kt / BlockActivity.kt
    data/db                       Room: feature rules, distracting apps, schedules, sessions
    data/settings                 DataStore settings (included in backups)
    data/repo                     FocusRepository
    detection/DetectionRules.kt   loads bundled signatures
    service/BlockerAccessibilityService.kt   the blocker
    service/FocusSessionService.kt           foreground service + countdown
    backup/BackupManager.kt       JSON backup/restore (validate first, restore in one transaction)
    ui/screens                    Home, Rules, Apps (TODO), Backup
```

## How blocking works (Regain-style, since 1.1.0)
- **Usage Access + "Display over other apps" (required):** `service/GuardService` reads Android's app-switch events
  (~every 0.7 s while unlocked) and feeds `service/AppGuard` (focus/schedule blocks, app limits, mindful pause,
  "limit reached" + Continue, 5-min reminders). Pages are drawn as overlay windows (`overlay/`), like Regain's
  overlay page, because ColorOS & others block background activity starts.
- **Accessibility (optional):** only Reels/Shorts blocking + counter, faster detection, split-screen and strict-mode
  self-protection. Banking apps that refuse to run with third-party accessibility services work while it's off.

## Features
- **Focus**: timer sessions (15 min - 2 h) with a progress ring, optional strict mode (can't end early), daily focus goal, screen time and block stats.
- **Schedule**: recurring windows (days + start/end, overnight supported), suggested presets. Focus-mode apps are blocked while one is active.
- **Blocks**: daily per-app time limits (via Usage Access), Reels/Shorts blocking that keeps the rest of the app usable, focus-mode app list with picker.
- **Settings**: live permission checklist, strict mode, goal, offline backup/restore (JSON via system file picker).

- **Onboarding** (first launch): features, live permission checklist (incl. "Allow restricted settings" help for sideloaded installs), battery + phone-maker keep-alive tips.
- **Anti-bypass**: every on-screen app window is checked, so split-screen / floating windows of a blocked app are caught. In a strict session, Settings/uninstall screens that mention FocusGuard are closed, and the strict switch, restore and removing focus apps are locked.
- **Allow Reels from chats** (optional): skips blocking when the DM reply bar is visible.
- **Stats** tab (Compose Canvas charts, built per the dataviz method: validated categorical palette, thin marks, tap-for-value, legend for >1 series):
  screen time today (hero + delta vs average) and 7-day columns, most-used apps with opens, Reels/Shorts blocked/watched/watch time,
  blocks per day stacked by reason, blocks-by-hour heatmap, focus time vs goal.
  Data is stored locally in `daily_stats` (usage snapshots, app opens, short-video views/time) so history survives Android dropping old usage events, and it's part of backups.

Design: "Midnight Violet" (indigo-black canvas, violet glow/accent, lavender CTA, floating nav). Layout patterns were inspired by Regain; no assets were copied.

- **Reels/Shorts daily allowance + floating counter** (modelled on BrainPal's `reelsAllowedCount` + `ReelsCounterFloatingService`): allow N per day (0 = block), each new Reel/Short or swipe counts (saved immediately), the (N+1)th is bounced back; a "Reels limit reached" page shows once per day. The draggable counter bubble (ring fills toward the limit) is a `TYPE_ACCESSIBILITY_OVERLAY` window from the existing service, so no "display over other apps" permission is needed.
- **Mindful pause** (Regain-style sheet over the dimmed app, `pause/PauseActivity`): when an app with a daily limit opens → limit card (spent today / limit left, per-app streak) + "How long do you want to use?" 2/5/10/20 min, "Close <app>", "Turn off" (for today; hidden in strict sessions). When the picked time ends the sheet returns ("Your 5 minutes are up"); when the limit is used up it shows "limit reached" with only Close. Stats counts asked / closed / kept going.
  When the limit is used up the sheet shows the daily-goals streak at the top ("🔥 6-day streak · continuing breaks it") and a **Continue** button that unlocks after a 5 s countdown; it grants 5 more minutes, then asks again (hidden in strict sessions; counted as `limit_override:` in stats).
- **Usage reminders**: a notification every 5 minutes of a visit to an app with a daily limit ("Instagram · 1h 19m used today · 41m left"); short interruptions (the pause sheet, a caller-ID popup, a quick switch under 1 min) don't restart the count. Tapping it goes home.
- **App limits in the streak**: daily goal "Stay under app limits" (on by default) — a day counts only if every limited app stayed under its limit. Days before a limit was added aren't judged (`app_limits.createdDay`, DB v5).
- **Keep-alive** (modelled on Regain's `MyMonitorService`): `service/GuardService` foreground service (`stopWithTask=false`, `START_STICKY`, silent notification), restart scheduled from `onTaskRemoved`, started on boot / app update / every health check. On OnePlus also lock the app card in Recents.
- **Goals & streaks** (Stats tab): daily goals (screen time, focus-mode app time, Reels/Shorts watched, app opens, focus time), today's progress, current/best streak, month calendar heatmap, "This week" summary (same weekdays vs last week).
- **Reliability checks** (`work/HealthWorker`, WorkManager every 15 min, offline): "Blocking is off" / "FocusGuard was stopped" alerts (service heartbeat), "Instagram/YouTube was updated – open Reels/Shorts once to re-check" (detection remembers the app version it last worked on; status shown on each Blocks card), weekly report notification Sunday after 19:00.
  Debug builds can run the check immediately: `adb shell am broadcast -a com.focusguard.app.DEBUG_HEALTH_CHECK -n com.focusguard.app/.debug.DebugHealthReceiver`.

## Tests
`./gradlew testDebugUnitTest` - schedule math (overnight/weekday windows), backup compatibility (v1 files still restore) and round-trip, bundled rules file, formatting.

## Not yet verified on a device
- Split-screen/floating-window blocking and strict-mode self-protection.
- `:id/reply_bar_edittext` for the "Reels from chats" exception (taken from NoScroll's config).

## TODO (next)
- Room: turn on schema export + migration test before the next schema change.
- UI Automator tests for Reels/Shorts detection against current Instagram/YouTube builds.
