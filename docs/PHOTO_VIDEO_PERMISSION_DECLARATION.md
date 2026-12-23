# Photo and video permissions declaration (1.3.0): draft answers

1.3.0 adds `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO` and `READ_MEDIA_AUDIO` (Android 13+), and
`READ_EXTERNAL_STORAGE` up to Android 12. They power the **"Photos & videos only"** mode for users
who decline All files access. Play Console asks for a declaration before the release can go out:
Play Console → App content → Photo and video permissions.

> Policy caveat: Google allows `READ_MEDIA_IMAGES/VIDEO` only when the app needs broad, ongoing
> access to photos and videos as core functionality; otherwise it expects the system photo picker.
> A duplicate-photo cleaner needs to compare the whole library, which the picker cannot do, so this
> is a reasonable case, but approval is not guaranteed. **If it is rejected**, remove the three
> `READ_MEDIA_*` lines from `AndroidManifest.xml` and set `READ_EXTERNAL_STORAGE`'s `maxSdkVersion`
> back to 29. The app then keeps everything else in 1.3.0 and simply doesn't offer the mode on
> Android 13+ (the dialog shows "Not now" instead).

## Core feature that needs the permission (draft)
> Cloneout finds and removes duplicate and visually similar photos and videos across the user's whole
> library. To do that it must read every photo and video on the device and compare their contents
> (hashes and visual fingerprints), on the device only. The photo picker cannot be used because the
> user would have to select every photo by hand, which defeats the purpose of finding duplicates
> they don't know about.

## How it is used
> Read-only, on the device. Nothing is uploaded. Removing a file always goes through Android's own
> trash / delete confirmation dialog, and trashed items stay restorable for 30 days.

## Note for the All files access declaration
**Since 1.5.0 photos & videos is asked first** and All files access is offered later, for documents, downloads, APKs
and all of WhatsApp's folders. `READ_MEDIA_VISUAL_USER_SELECTED` was added only to recognise "Select photos". Check
that the answers in Play Console still describe the app before 1.5.0 goes out. The text below is from 1.3.0.

Unchanged. All files access stays the main mode (it also covers documents, downloads and APKs);
the media permissions are only the fallback for users who decline it.
