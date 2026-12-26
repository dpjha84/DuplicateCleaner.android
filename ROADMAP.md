# Roadmap

Ordered by expected value for a freemium cleaner. Build one, measure, then pick the next.

1. ~~Similar-photo detection~~ **Built (v1.1).** Next steps: burst/crop tolerance (needs a different feature
   than the current gradient hash), similar videos, and a "favourites" signal so the best pick also considers
   sharpness.
2. ~~Large-file finder and WhatsApp media~~ **Built (1.2).** Next: a storage breakdown ("what is using my space?").
3. ~~Weekly reminder, rating prompt, photos & videos only mode, hash cache~~ **Built (1.3.0).**
4. ~~Faster first scan, buying that survives a slow store, "clean what fits free"~~ **Built (1.5.0).** Measure for a few
   weeks before anything else: at least 50% of new users should start a scan (`first_scan` / `first_open`).
5. **Foreground-service scanning.** Long scans survive leaving the app.
6. **Optimise ads for an in-app event** (`scan_complete`) once it fires ~30 times a week.
7. **Hindi UI** (the store listing has a Hindi draft in `docs/store/LISTING.md`).
8. ~~Cloud duplicates (Google Drive)~~ **Built (1.6.0)**, live once Google has verified it (`docs/GOOGLE_DRIVE_SETUP.md`). Next providers
   (OneDrive, Dropbox) plug into `cloud/CloudProvider.kt`. Google Photos can't be done: its API only shows an app its own uploads.

Done earlier: Firebase analytics and crash reports, EEA consent (UMP SDK).

Not planned: duplicate contacts (sensitive permission), "RAM boosters" and similar fake cleaners.
