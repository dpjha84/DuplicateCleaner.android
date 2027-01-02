# Google Drive: setup and verification

The app asks for `https://www.googleapis.com/auth/drive`, a **restricted** scope. No client ID goes in the code: Google
recognises the app by package name + signing certificate.

## 1. Turn it on for testing (owner, about 15 minutes)
**Done on 26 Dec 2026** in the Google Cloud project `cloneout`: 1, 3, 4, 5, and of 2 the name and emails. Still open: logo, homepage, privacy policy and
domain in 2 (needed for verification, after the merge to `main`), then 6 and 7. Test user: the owner's account.

In [Google Cloud Console](https://console.cloud.google.com), in a **separate project for Cloneout**. Not the Firebase project (Movieverse): its sign-in
screen, publishing status and 100-user cap are shared with the live MovieBuddy and ColorSort apps, and the steps below would change them:
1. APIs & Services → Library → **Google Drive API** → Enable.
2. Google Auth Platform → Branding: app name `Cloneout`, support and contact email, logo `docs/store/icon-512.png`,
   homepage `https://dpjha84.github.io/DuplicateCleaner.android/`, privacy policy `.../privacy.html`, authorised domain `dpjha84.github.io`.
3. Audience: External, stay in **Testing**, add your own Google accounts as test users.
4. Data access: add the scope `.../auth/drive`.
5. Clients → Create → Android, package `com.dpjha.cloneout`, once per SHA-1:
   - Play Console → Test and release → App integrity → **App signing key** certificate (installs from Play)
   - the **previous app signing key** on the same page (the key was upgraded, so some installs may still use it)
   - the **Upload key** certificate on the same page (CI's `-release.apk`)
   The page also lists a post-quantum key (`14:C4:…`), not registered. If sign-in fails only in installs from Play, add it too.
   CI's debug APKs are signed with a different key every time, so Drive sign-in never works in them.
6. GitHub → Settings → Secrets and variables → Actions → Variables: `DRIVE_ENABLED` = `true`. Without it, release builds have no Drive.
7. Push, install the `-release.apk`, connect, and try a clean and an Undo with files you can spare.

## 2. Verification (before going to everyone)
Until it is approved, people see "Google hasn't verified this app", and at most 100 people can ever connect. So **don't put a build with
`DRIVE_ENABLED=true` on the production track before approval**; internal testing is fine. Allow several weeks.
1. Merge to `main` so the homepage and the new privacy policy are live. Verify the homepage in [Search Console](https://search.google.com/search-console)
   (URL prefix, HTML file in `docs/`) with the same Google account. Merged and verified on 26 Dec 2026;
   the Branding page (logo, homepage, privacy policy, domain) is filled in too, and accepted `dpjha84.github.io`.
   `docs/googlee03e7addfb902ea0.html` proves ownership: never delete it. The main address `https://dpjha84.github.io/` is verified too, with the
   same file in the `dpjha84.github.io` repository.
   If Google doesn't accept a github.io address as the authorised domain, a domain of your own is needed (about ₹800 a year).
2. Record the video below, upload it to YouTube as Unlisted. Done on 26 Dec 2026: https://youtu.be/p29fQhrnXAQ (test account `cloneoutdemo@gmail.com`).
3. Audience → Publish app, then Verification centre → submit with the texts below.
   Published (In production) on 26 Dec 2026. Google verifies the branding first (Branding → Verify branding), and only then opens the Drive
   access form. The first branding check said the homepage "is not registered to you", hours after it was verified in Search Console: Google
   asks to wait 24 hours, then Branding → View issues → "I have fixed the issues".

The yearly security assessment is for apps that store or send restricted data through a server. Cloneout has none; say so if asked.
Google decides.

### Scope justification (paste)
Cloneout is a storage cleaner for Android. With the user's permission it finds files stored more than once in the user's own Google Drive
and lets the user move the extra copies to Drive's trash. In the same list it shows similar photos, screenshots and large files, so the user can
clean those too. It needs to (1) list all files the user owns with size, md5Checksum, parents, shared status, imageMediaMetadata and
thumbnailLink, because a duplicate can be in any folder and may have been added by any app, and (2) set trashed=true, or false for
Undo, on the files the user selects.
drive.file is not enough: it only covers files created with or opened by Cloneout, so no existing duplicate would be visible.
drive.metadata.readonly and drive.readonly can list files but can't move them to the trash, which is the point of the feature.
Cloneout never deletes files permanently, never downloads file contents (similar photos are compared on the phone by Drive's small thumbnails), and shares nothing. All requests go directly from the user's phone to
the Drive API. There is no backend server, and Drive data is stored only on the user's phone, in the app's private storage: the account email, storage totals and the file list, so later scans only fetch changes. Disconnecting deletes it.

### Demo video (about 90 seconds, English)
1. Show the app's name and the homepage in a browser.
2. Open Cloneout → Google Drive → Connect. Show the whole Google consent screen, with the app name and the requested access readable.
3. The summary cards, then Duplicate files: groups of copies, one of each kept. Say: "Listing all files is needed to find copies in any folder."
4. Clean up → confirm → open Drive's trash in a browser and show the file there → Undo in the app, and show it back.
5. Back to the cards. Similar photos (say: "Compared on the phone, by Drive's small previews"), Screenshots, Large files, then Also on this device (compares checksums on the device).
6. Settings → Cloud storage → Disconnect.
Use a test account without private files.
The video recorded before build 96 shows older screens (no summary cards, similar photos or screenshots): record it again before submitting.

## 3. Going live
1. Privacy policy live, Data safety re-checked (`docs/DATA_SAFETY.md`), listing text from `docs/store/LISTING.md` ("1.6.0").
2. `DRIVE_ENABLED=true` in the build you upload. Roll out to 20% first and watch `cloud_*` events and non-fatal errors.

## Adding another provider
Implement `cloud/CloudProvider.kt` and add it to `cloud/CloudProviders.kt`. Home, the welcome page, results, Settings and Undo pick it up; there is
no other UI to write. `androidTest/.../FakeCloud.kt` shows the smallest possible one.
