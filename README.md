# Cloneout: Duplicate Cleaner (native Android, Kotlin + Jetpack Compose)

Scans shared storage for byte-identical files of **any type** (photos, videos, audio,
documents, downloads, archives…) and lets you delete the extras. Detection is by
content (size → 64 KB hash → full SHA-256), so renamed copies are caught. One copy per
group is always kept; the oldest is kept by default.

Skipped: files under 1 KB, hidden files/folders (names starting with `.`), `/Android`, and the app's own trash.

## Previewing before you decide
Tap any file in a group to open a full-screen preview: pinch-zoom for images, tap-to-play video,
play/pause for audio, page-by-page PDFs, and the start of text files. Other types (Word, Excel…)
show details and an "Open in another app" button. Previous/Next copy flips through the group, and
you can mark a copy for trash or keep it right from the preview.

## Choosing what to remove
- Everything except one copy per group is pre-selected. **Smart** is the default and picks the copy to keep
  by scoring where it lives (organised folders beat Downloads / WhatsApp / Telegram / cache folders),
  its name ("report (1).pdf" and "Copy of report.pdf" lose), and how many files sit beside it. Ties go
  to the oldest copy. Each group shows why that copy was chosen.
- When the scores are too close, the group is flagged **"Not sure about this one"** and listed first.
  Tap **Looks good** to accept, or change it; the "Show only these" filter lists just the uncertain groups.
  Smart is a heuristic and can be wrong, which is why everything goes to the trash first.
- Other rules: **Oldest**, **Newest**, **Shortest** path, or **Keep here** on a folder from the
  "Where the duplicates are" summary. You can still tick or untick individual files.
- Tuning: weights and the confidence margin are in `data/SmartKeeper.kt`.
- Files are **moved to a trash folder** (`Cloneout Trash` on internal storage, keeps the
  original folder structure, hidden from gallery apps via `.nomedia`), not deleted.
  **Restore all** puts them back; **Empty trash** deletes them permanently and frees the space.

## How scanning scales
1. Files are listed in parallel (top-level folders are scanned side by side).
2. Files are grouped by exact size; unique sizes are dropped immediately.
3. Same-size files get a sampled hash (start, middle and end, 64 KB each) in parallel. Files up
   to 192 KB are hashed fully here, so small-file matches are final.
4. Only files whose samples match get a full SHA-256, in parallel, with byte-based progress.

A pool of 2–4 workers is used (based on CPU cores) to speed things up without overheating the
phone. The app must stay open during a scan; there is no background service yet.

## Business model (freemium + light ads)
- **Free:** unlimited scanning, previews and trash/restore, plus **500 MB of cleanup** (+50 MB per rewarded ad, up to 2 ads a day; similar-photo cleanup is Pro only).
- **Rewarded ad:** +50 MB of free cleanup each time, at most 2 per day (free users only).
- **Analytics and crash reports:** Firebase Analytics and Crashlytics, off until consent and the Settings switch "Share anonymous usage data" allow them. No file names, paths or contents are ever sent. Needs `app/google-services.json` (CI writes it from the `GOOGLE_SERVICES_JSON` secret); without it the app runs with telemetry off. Event code lives in `telemetry/Telemetry.kt`.
- **Pro, one-time in-app purchase** (`pro_unlock`): unlimited cleanup, no ads. No subscription.
- **Ads:** one banner on the results list and the rewarded ad. Never during scanning, previews or deleting.
- Tune `Entitlements.FREE_BYTES` / `REWARD_BYTES` in `billing/Entitlements.kt`.
- The allowance and Pro flag are enforced on the device, which is fine for a launch but can be bypassed on a
  rooted phone. Add server-side purchase verification if abuse appears.
- Setup steps for AdMob, Play Billing and the store forms: `docs/PLAY_STORE_CHECKLIST.md`.
  Permission declaration text: `docs/ALL_FILES_ACCESS_DECLARATION.md`. Future features: `ROADMAP.md`.

## Permissions
- Android 11+, asked first (since 1.5.0): **"Photos & videos only"** through Android's normal prompt,
  `READ_MEDIA_IMAGES/VIDEO` (13+) or `READ_EXTERNAL_STORAGE` (11–12, which also covers audio). "Allow limited access" (14+)
  counts as access: the app works with the photos chosen, doesn't ask again, and one banner says so and offers "Allow all". Files are listed through MediaStore (`data/MediaAccess.kt`) and cleaned
  through Android's own trash / delete confirmation (kept 30 days by the system), not the app's Trash.
  Needs the Play declaration in `docs/PHOTO_VIDEO_PERMISSION_DECLARATION.md`. The allowance marker can't
  be written in this mode, so the allowance relies on app data and Auto Backup only.
- Android 11+, offered later: **All files access** (`MANAGE_EXTERNAL_STORAGE`), granted by the user in Settings, from
  the "Photos & videos only" banner on Home, after the results, and on the lists that leave something out. After a
  no to the first prompt, the next tap shows a short explainer (`ui/AccessUi.kt`) with both choices.
- What photos & videos mode leaves out: documents, downloads, APKs, music (13+), and in WhatsApp its documents,
  voice notes and "Sent" copies. There is no in-app Undo: restore from the phone's trash.
- Android 8–10: `READ/WRITE_EXTERNAL_STORAGE`, which gives everything.
- Android 13+: `POST_NOTIFICATIONS`, asked once after the first clean, for the weekly check.

## Similar photos and fewer taps (1.3.0)
- **Best shot**: inside each similar group the photo to keep is scored by resolution (×3), sharpness (×2,
  Laplacian variance at 160 px), exposure (×1), where it lives (camera beats WhatsApp / Telegram / Downloads /
  screenshots, ×0.5) and file size (×0.5). The group shows the reason; photos under half the sharpest are tagged
  Blurry. Weights are in `SimilarGrouper.build` (`data/Similar.kt`).
- **Bursts**: shots taken close together need less likeness to count (see Similar photos below), and a
  group of 3+ shots within 60 s is titled "Burst".
- **WhatsApp**: duplicate, similar and Large files scans include `Android/media/com.whatsapp*`; `Databases` and
  `Backups` folders under WhatsApp are always skipped.
- **Fewer taps**: a clean takes what is ticked on the open page, never on another one; moving to Trash skips the confirm dialog for
  Pro and shows Undo (free users still confirm, with how much allowance it uses; deleting for good and removing
  every copy always confirm; Large files / WhatsApp media always confirm).

## Retention features (1.3.0)
- **Weekly check** (`work/WeeklyCheck.kt`, WorkManager): first run 3 days after install, then weekly, only when
  the battery isn't low. One MediaStore query, sampled hashes of same-size files only. Notifies only when
  ≥3 new duplicates / ≥20 MB, or ≥150 MB of new WhatsApp media. Settings → Reminders turns it off.
- **Rating prompt**: Google Play's in-app review card after a clean of ≥100 MB; at most 3 asks, 60 days apart
  (Play applies its own quota on top).
- **Hash cache** (`data/FileHashCache.kt`): sampled and full hashes keyed by path + size + modified time, so
  rescans only read new or changed files.
- New analytics events: `access_explainer_view`, `access_choice`, `media_permission_result`,
  `access_upgrade_tap`, `notif_prompt_view`, `notif_prompt_answer`, `notif_permission_result`,
  `notification_open`, `review_prompt`, `clean_system_cancel`; `scan_complete` and `clean_complete` gain `access`.

> Google Play restricts `MANAGE_EXTERNAL_STORAGE`. Publishing needs the "All files access"
> declaration in Play Console and approval is not guaranteed. If it is rejected, switch to
> a MediaStore-only scan (media files, no special permission).

## One screen per storage (1.6.0)
Every storage opens on the same page of summary cards, one per kind of clutter (`ui/OverviewScreen.kt`): size, what it is in a few words, and
small pictures of what is inside. A card opens its own page; Back returns to the cards, then Home. The Screenshots and Large files shortcuts on Home
open their list straight away, and Back goes Home. Types and rules are in `Place.kt`, shared parts in `ui/TypeUi.kt`:

| | Device | WhatsApp | Cloud |
|---|---|---|---|
| Duplicate files | yes | yes | yes |
| Similar photos (cleaning is Pro) | yes | yes | yes, by the provider's small pictures |
| Screenshots | yes | no: WhatsApp renames what it saves | yes, by file or folder name |
| Large files | 50 MB and more | 5 MB and more | 50 MB and more |
| Old and sent files | no | older than 3 months, or sent by you | no |
| Also on this device | | | yes |

- **Similar photos are compared only when their card is opened**, newest first; groups show while it goes on.
  Screenshots and large files are counted right after the scan, for their cards. Types with nothing in them share one line.
- **Every page opens with the likely junk ticked** (`Junk.kt`, one rule for all storages; the page says what was ticked): all screenshots; old and sent files: photos,
  videos and audio older than 3 months; large files: videos on the device older than 1 year, installers and screen recordings older than 30 days, chat media and video or audio downloads older than 3 months; on all of them
  the extra copies, with one kept; also on this device: everything but unknown types. Documents, archives, unknown types, videos in a cloud outside Downloads and chat folders, and cloud files that are shared, synced or in a project are never ticked for their age or size.
- **What starts ticked can be changed** in Settings ("Ticked for you") or with Change on the page itself (`TickRules`): screenshots: all, older than 30 days or none; videos on the
  device in Large files: older than 3 months, 6 months, 1 year or never. A change only touches what the rule decides; ticks set by hand stay.
- Pages keep what was ticked. A clean or Undo in one updates the others; if the kept copy of a group is cleaned from another page, the next one is kept.
- The one to keep is marked Keep, or Best for similar photos; a round tick means "clean this". Lists with only photos and videos show them as picture
  tiles, and can be put biggest, oldest or newest first. Large files and Old and sent files open with the ticked ones first, oldest on top; unticking one does not move it.
- Drive's trash is called what Drive calls it in the phone's region: "trash" in the US, Canada and the Philippines, "bin" elsewhere (`binWord`).
- WhatsApp's files are on the device too, so never add the amounts of two storages up.
- Similar photos in the cloud: fingerprints of 320 px pictures, 8 at a time, cached until the account is disconnected. Files that a synced computer or
  a code project counts on are left out, shared ones never picked, and the photo that stays is looked up again before a clean.

## Welcome page and cloud storage (1.6.0)
- **Welcome story** (`ui/WelcomeScreen.kt`, drawings in `ui/StoryPictures.kt`), once on a fresh install: four slides of 4 seconds, "Scan my device" on each, the phone's
  real storage on the last. All cloud providers share one slide. Tap a side or swipe to move, hold to pause; it stands still with animations off or a
  screen reader on. `welcome_choice` says what they chose (`choice`) and on which slide (`slide`).
- **Google Drive** (`cloud/`): extra copies (by Google's md5 checksum), files of 50 MB and more, and files on the phone that are in Drive too.
  Only files you own. Files shared with others are marked and never preselected. Docs, Sheets and Slides have no checksum and are left out.
- The file list is saved on the phone (`cloud/drive/DriveListing.kt`): an interrupted scan goes on where it stopped, later ones only fetch Drive's list of
  changes. "Scan again" lists everything. Disconnecting deletes it.
- During a long first scan the copies found so far can already be looked through and ticked; cleaning opens when the scan is done.
- Files in Drive's "Computers" section are synced with that computer: never preselected, not counted as space to win, labelled, their groups folded into one row, and a clean with them
  picked by hand warns first.
- Files in code projects (a folder with a project file such as `.sln` or `package.json`, or a tool folder such as `node_modules`) and libraries (`.dll`) are treated the same way,
  without the warning: projects need the same file in several places (`CloudMatcher.projectFiles`).
- Before a clean the copies that stay are looked up again; if one is gone or changed, its group is not touched. Cleaned files go to the
  provider's trash, Undo takes them back out. Uses the same free allowance as the phone.
- Another provider = one `CloudProvider` class. Setup, verification and the release switch: `docs/GOOGLE_DRIVE_SETUP.md`.

## Every screen size (1.6.0)
- One set of rules in `ui/Adaptive.kt`, based on the room there is (Material window size classes), never on the device: phones both ways round, foldables, tablets, split screen, desktop windows.
- From 600 dp wide: navigation rail instead of the bottom bar, more pictures per card. Windows wider than high: Home in two columns. Lists (`AdaptiveList`) take as many columns as fit.
- The preview flips through the files of its list by swiping (a short one is enough; a zoomed picture pans instead), with the arrows or the keyboard.
- From 840 dp wide: the preview opens beside the list (`OverlayRoot`), the open file is outlined and the list follows it. Left / Right / Escape work on a keyboard.
- Low windows (a phone on its side): the preview has its buttons beside the picture. The ad banner stands before the clean-up bar where both fit; it stays the same banner, so resizing makes no new ad request.
- An open preview or question survives rotating, folding and resizing. Tests: `WindowSizesTest`.

## Build locally
Open in Android Studio (JDK 17) and run, or use any Gradle 8.11+ with `ANDROID_HOME` set:
`gradle assembleDebug`. CI installs Gradle itself; no wrapper is committed.

## CI: APK and AAB (`.github/workflows/build.yml`)
Runs on every push to every branch, and manually. `<v>` is `Cloneout-<versionName>-<versionCode>`.

| Artifact | Use |
|---|---|
| `<v>-debug-apk` | Install on a device for testing |
| `<v>-release-aab` | Upload to Play Console (signed if secrets below are set) |
| `<v>-release-apk` | Signed release APK (only when secrets are set) |

Once a version is live on Play, run **Publish GitHub release** (`release.yml`) with the ID of the CI run whose AAB was uploaded: it tags that commit and attaches those exact files.
`versionCode` is the workflow run number, so each upload to Play is higher than the last.

### Signing secrets (Settings → Secrets and variables → Actions)
Create an upload key once:

```
keytool -genkeypair -v -keystore upload.jks -alias upload -keyalg RSA -keysize 2048 -validity 10000
base64 -w 0 upload.jks     # macOS: base64 -i upload.jks
```

Add these repository secrets:
`KEYSTORE_BASE64` (output above), `KEYSTORE_PASSWORD`, `KEY_ALIAS` (e.g. `upload`), `KEY_PASSWORD`.

Optional, for real ads in release builds: `ADMOB_APP_ID`, `ADMOB_BANNER_ID`, `ADMOB_REWARDED_ID`.
Without them, Google's test ad IDs are used (safe for testing; no revenue). Debug builds always use test ads.

Keep `upload.jks` backed up and never commit it (it is in `.gitignore`). Enrol in Play App
Signing when you create the app in Play Console.

## UI revamp (v1.0)
- Bottom navigation: Home, Trash (with badge), Settings.
- Home: scan-type chips (photos, videos, audio, documents, archives, apps, other), lifetime stats.
- Results: smart keep with reasons, per-group Keep all / Clean all / Reset, type filters, "Which copy to keep?" sheet.
- Trash: thumbnails, preview, selective restore, delete forever, empty trash.
- Settings: plan and usage, min file size, trash vs delete, theme, privacy policy.
- New adaptive launcher icon; store assets in docs/store/ (icon-512.png, feature-graphic.png).

## Similar photos (v1.1)
- Finds photos that look alike even when the files differ: resized, recompressed, brightness or contrast
  edits, light watermarks, copies saved with a different rotation tag.
- Runs when its card is opened (since 1.6.0), and fills in as groups are found.
- Method (`data/Similar.kt`): a small grey picture of each photo is laid over the other's, moved and slightly zoomed until they fit best, and the
  colours are compared. How alike they must be depends on when they were taken: least within a minute, more within the hour, most at any other time.
  Candidates come from locality-sensitive hashing and from the photos taken just before and after. The app decides; there is no level to choose.
  Fingerprints are cached in a local SQLite file, so rescans only decode new or changed photos.
- Everything but the best photo is ticked. Screenshots and blank pictures are read at a bigger size first and are only shown together when they say the
  same (the clock does not count). Photographed documents are the one thing shown unticked, unless a close look finds no difference.
- Monetization: cleaning similar photos is a Pro feature (the free allowance and rewarded ads only apply to
  exact duplicates). Free users get a taste: the first `FREE_SIMILAR_GROUPS` (3, in `MainViewModel.kt`) groups
  are shown in full with keep/clean marks; the rest appear as blurred, locked teaser cards under an
  "Unlock to see N more groups" banner that opens the paywall.
- Safety: the best photo (highest resolution, then largest, then oldest) is kept by default, every other
  photo goes to Trash (restorable).
- Known limits: heavy crops, large camera shifts and different angles are not matched. Exact copies are under Duplicate files, not here.

## Large files and WhatsApp media (v1.2)
Two list tools on the Home screen, next to the duplicate scan (`data/FileFinder.kt`, `ui/ToolScreen.kt`).
- **Large files**: files of 50 MB or more on shared storage, biggest first, all of them. Size chips (50 MB / 100 MB / 500 MB / 1 GB) and a type filter narrow the list on screen.
- **WhatsApp media**: everything under `Android/media/com.whatsapp/WhatsApp/Media`, the legacy `WhatsApp/Media`, and the Business equivalents. Stickers, profile photos and hidden status caches are left out. Filter by Photos, Videos, Voice notes, Audio, Documents or GIFs.
- Likely junk is pre-selected (see `Junk.kt`). Cleaning uses the same Trash, free allowance, rewarded-ad top-ups and Pro rules as duplicates, and only acts on files that are currently shown.
- Events: `tool_open`, `tool_scan_complete`, and the usual `clean_*` / `paywall_view` with `tool` or `tab` = `large` / `whatsapp`.

## WhatsApp & photo cleaner (1.4.0)
Repositioned around what built-in cleaners do badly: WhatsApp junk, duplicate photos and screenshots.
- **What a scan covers:** all known file types, unless changed in Settings → Duplicate scan (Home says so when narrowed).
  Unknown types ("Other") are off by default; when switched on, their copies are listed last and never picked: an app or game may need each of them.
- **Home** (`ui/HomeScreen.kt`): free space from `StatFs` (`data/StorageInfo.kt`, no permission), the
  "Find duplicates" scan with shortcuts to Screenshots and Large files, below them the space of connected clouds, and "Also clean": WhatsApp and the clouds, with live sizes. Sizes come
  from the same finders the screens use, so the numbers match; counted at most once a minute, off the main thread.
- **WhatsApp**: byte-identical copies (the same photo or video received in several chats; full SHA-256 via
  `DuplicateScanner.findDuplicates`, hash cache reused) are pre-selected, one copy of each kept by `SmartKeeper`.
  They are under Duplicate files since 1.6.0. Quick select chips on Old and sent files: Older than 3 months, Sent by you. Each selects the matching files shown;
  tapping again unselects them.
- **Screenshots** (`FileFinder.findScreenshots`): images in any folder named like "Screenshots" (one MediaStore
  query, works in both access modes), newest first. All are pre-selected.
- **Low storage alert** (`work/StorageWatch.kt`): every 12 h reads free space; when under 10% (capped at 5 GB)
  posts one notification, at most every 3 days. Settings → Reminders turns it off.
- **Widget** (`widget/StorageWidget.kt`): free space and a bar; tap opens the app. Updated hourly, on app
  resume and after cleans.
- **Share** (`ui/ShareCard.kt`): Home's "Freed so far" card has Share: a 1080² picture drawn on the device plus
  a Play link, through the system share sheet.
- Events: `quick_pick` (pick, on, tool), `share_tap` (mb), `tool_scan_complete` gains `dupes`,
  `settings_change` setting `low_storage_alert`, `notification_open` open = `home` (low storage alert).

## First scan and buying (1.5.0)
- **First scan**: tap → Android's prompt → scan. See Permissions above.
- **Buying** (`billing/BillingManager.kt`): opening the Pro screen reconnects and reloads the price. A Buy or Retry tap
  while the store isn't ready waits up to 15 s and then opens checkout by itself, unless the Pro screen was
  closed. Only one checkout can open at a time. Play's calls sit behind `billing/StoreClient.kt`, so tests use a fake.
- **Messages** from the store and ads show inside the Pro screen while it is open, otherwise in the snackbar.
- **Over the allowance** the button still says "Clean up"; the Pro screen offers "Clean all X with Pro · price" and
  "Clean Y free" (biggest files that fit, cleaned in one tap with Undo). Deleting for good and removing every copy
  still ask, the lists (large files, WhatsApp, screenshots) always ask, and so does Android in photos & videos mode. Similar photos stay Pro-only ("Unlock").
- Events are listed in `docs/RETENTION_ANALYTICS.md`.

## Free allowance and reinstalls
The used/bonus counters are kept in app preferences, in Android Auto Backup (restored on reinstall or a new
phone) and in a signed hidden marker file `.cloneout_state` in shared storage (survives uninstall and clear
data; the app already has all-files access). Counters only go up, so the larger value wins. Limits: a user who
deletes the marker and disables backup can still reset it. Closing that fully needs a server (Play Integrity
device recall + a small backend); only worth it if abuse shows up in the numbers.
