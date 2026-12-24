# Photo and video permissions declaration (1.5.0): draft answers

1.3.0 adds `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO` and `READ_MEDIA_AUDIO` (Android 13+), and
`READ_EXTERNAL_STORAGE` up to Android 12. **Since 1.5.0 photos and videos is the first access the app asks for** and all
most users need; All files access is offered later. `READ_MEDIA_VISUAL_USER_SELECTED` (1.5.0) only recognises Android 14's
"Select photos" answer. Play Console asks for a declaration before the release can go out:
Play Console → App content → Photo and video permissions.

> Policy caveat: Google allows `READ_MEDIA_IMAGES/VIDEO` only when the app needs broad, ongoing
> access to photos and videos as core functionality; otherwise it expects the system photo picker.
> A duplicate-photo cleaner needs to compare the whole library, which the picker cannot do, so this
> is a reasonable case, but approval is not guaranteed. **If it is rejected**, remove the three
> `READ_MEDIA_*` lines from `AndroidManifest.xml` and set `READ_EXTERNAL_STORAGE`'s `maxSdkVersion`
> back to 29. **Since 1.5.0 that alone is not enough:** the first scan asks for this access on Android 11+, so the first-scan
> flow would have to go back to asking for All files access before such a build goes out.

## Core feature that needs the permission (draft)
> This is the app's main access, asked for when the user starts their first scan. Cloneout finds and removes duplicate and visually similar photos and videos across the user's whole
> library. To do that it must read every photo and video on the device and compare their contents
> (hashes and visual fingerprints), on the device only. The photo picker cannot be used because the
> user would have to select every photo by hand, which defeats the purpose of finding duplicates
> they don't know about.

## How it is used
> On the device only. Nothing is uploaded. In this mode, removing a file always goes through Android's own
> trash / delete confirmation dialog, and trashed items stay restorable for 30 days (unless the user chose permanent
> deletion in Settings).

## Together with the All files access declaration
Both are declared, and reviewers compare them: photos and videos first, All files access as an optional step for everything
else. See `ALL_FILES_ACCESS_DECLARATION.md`.
