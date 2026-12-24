# "All files access" declaration (1.5.0): draft answers

Play Console → App content → Sensitive app permissions → All files access (`MANAGE_EXTERNAL_STORAGE`).
Copy and adjust. Keep the wording consistent with your store listing, because reviewers compare them.

> Policy caveat: Google's policy lists file management, backup, antivirus, document management and
> on-device search as permitted core uses. Duplicate finders are not named. Frame the app as a
> **file maintenance / file management** tool, and expect a possible rejection. See "If it is rejected".

> **Harder to argue since 1.5.0:** the app is useful with photos and videos alone, so a reviewer may ask why it needs more.
> Don't claim it can't work without this access. The case is what photos-only access can't reach: documents, downloads, archives, APKs.

## Core use case (pick)
File management (accessing, editing and maintaining files and folders outside app-specific storage).

## Why the permission is needed (draft)
> Cloneout finds and removes duplicate files on the user's shared storage. It starts with access to photos and videos only.
> All files access is an optional step the user turns on later, to maintain the rest of their storage: documents,
> downloads, archives, APKs, music and every file WhatsApp saves. For this the app must read files of every type in the user's
> folders to compare their contents, and move the copies the user chooses into a recoverable trash folder on the
> same storage. MediaStore with the media permissions shows only photos and videos, not documents, downloads or other
> file types. The Storage Access Framework cannot be used because the user would have to pick folders one at a time, and
> it cannot cover the whole storage volume. Without this permission, duplicates of these other files cannot be found.
>
> The same access lets the user list their largest files and the media WhatsApp saved, review them, and move what they
> choose to the same recoverable trash. Nothing leaves the device.

## What the app does with the access (draft)
> Files are read locally to compute hashes. No file content, name or hash is uploaded or shared.
> The app suggests which extra copies to clean and always keeps one; the user can change every choice. Nothing is removed until
> the user taps to clean. Files then move to a visible "Cloneout Trash" folder, where the user can restore them or delete
> them for good. Permanent deletion is a separate setting that always asks first.

## Demo video checklist (Play asks for one)
Full shot list: `store/DEMO_VIDEO_SCRIPT.md`.
1. Fresh install: tap **Find duplicates**, allow photos and videos, show the results.
2. On the **Photos & videos only** card, tap **Allow** and turn on All files access in Android's settings.
3. Scan again: show a duplicate document that was not found before.
4. Open a preview, review the selected copies, clean them.
5. Open the **Trash** tab: show restoring a file and **Empty Trash**.
6. Say aloud (or caption) what the permission is used for.

## If it is rejected
Ship the fallback instead of arguing:
- **Media-only build:** scan with MediaStore (photos, video, audio), no special permission. The previous
  version of this project did exactly that.
- **Folder-pick build:** let the user choose folders through the Storage Access Framework
  (`ACTION_OPEN_DOCUMENT_TREE`) and scan them with `DocumentFile`. This covers documents without
  the restricted permission, but the file code would need rewriting.
- Offer the all-files version only as a sideloaded APK from GitHub Releases.
