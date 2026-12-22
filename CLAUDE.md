# Cloneout (Duplicate Cleaner, Android): notes for Claude sessions

## Top requirement: UI consistency and top-notch UX
- The same thing looks and behaves the same everywhere. One group-card layout, one selection control
  (checkbox = "clean this"), one wording ("Keep" / "Clean"), same colours and spacing on every screen.
- Calm by default: no red banners or coloured pills on every row. Error colour only for real danger
  (deleting for good, removing every copy).
- Fewest taps that are still safe: undo beats confirm dialogs where the action is reversible.
- Before adding UI, reuse the shared components in `ui/GroupUi.kt` and `ui/Components.kt`.
- Check new screens against the existing ones before shipping; screenshots from the owner are the
  reference for what "cluttered" means.

## Owner preferences
- Short, to-the-point answers. Careful about payment, ads and free-allowance regressions.
- Don't sit blocked on CI: push, trigger the workflow on the branch, check the result separately.
- Price stays ₹99 one-time unless the owner says otherwise.

## Build and release
- No Android SDK in cloud sessions: CI (`.github/workflows/build.yml`) is the compile check. It runs on
  pushes to `main`; for other branches trigger it with
  `gh api -X POST repos/dpjha84/DuplicateCleaner.android/actions/workflows/build.yml/dispatches -f ref=<branch>`.
- versionCode = CI run number; versionName in `app/build.gradle.kts`. CI names outputs `Cloneout-<versionName>-<code>-debug.apk` / `-release.aab` / `-release.apk`.
- Every commit message starts with the version name and the expected version code, then what changed:
  `1.3.0 (43): Preview arrows now switch files`. The code is the next CI run number
  (`gh api 'repos/dpjha84/DuplicateCleaner.android/actions/runs?per_page=1' --jq '.workflow_runs[0].run_number'` + 1).
  When triggering CI by hand, pass the same subject as the run title so the Actions list shows it:
  `gh api -X POST .../actions/workflows/build.yml/dispatches -f ref=<branch> -f 'inputs[title]=<subject>'`.
- UI tests: `app/src/androidTest` runs on API 30/33/34/35/36 emulators via `.github/workflows/ui-test.yml` (every push).
  `FullAppPreviewTest` drives the real app (scan, preview, arrows). Never call a UI bug fixed without a test
  that failed on the old code and passes on the new; dispatch with `-f 'inputs[app_ref]=<sha>'` to run the
  full-app test against an older commit's app code.
- See README.md for features, permissions and analytics; ROADMAP.md for what's next.
