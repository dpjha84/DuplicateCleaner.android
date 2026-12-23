# Handoff (from cloud session, 23 Dec 2026)

Read CLAUDE.md first (rules: commit format, CI, UI tests, owner preferences).

## 1.5.0 (on branch `claude/1-5-first-scan-and-buying-1cd090`, not merged or published)
- Scope agreed with the owner: faster first scan (photos & videos first), buying that survives a slow store, "clean what
  fits free", tracking. Nothing else until the installs campaign (after 15 Jan 2027) and the decision at the end of February.
- Details: README "First scan and buying (1.5.0)"; events and the 50% target: docs/RETENTION_ANALYTICS.md.
- Before publishing: PERMISSION paragraph and release notes in docs/store/LISTING.md, and re-read the two permission
  declarations in Play Console (photos & videos is now asked first).

## State
- 1.4.0 published on Play (build #51). `main` == `1.4` (fast-forwarded). Next work: new branch from `main`.
- 1.4.0 shipped: WhatsApp-first Home with storage meter, WhatsApp extra copies preselected + quick picks
  (old / sent), Screenshots tool, low-storage alert + widget, share-freed card, file details (video/audio
  length, PDF pages, APK name), video/audio preview with Play button + seek bar, All files access
  returns by itself up to Android 13 (Android 14+ blocks it: hint "Turn on Cloneout, then press Back"),
  no in-app notification dialog (only Android's prompt after first clean; weekly check + low-storage
  alert on by default).
- UI tests: 14 tests on API 30/33/34/35/36, all green on 150ca2f.

## Pricing (live now)
- New Year offer until 15 Jan 2027, done by changing the base price (no Play "Offer": the app reads
  only the base price, owner doesn't want a code change for offers).
- India ₹49 (was ₹99); other countries converted from US$2.99 (was US$4.99).
- On 15 Jan: restore old prices (owner kept a screenshot), remove the "NEW YEAR OFFER" first line from
  the English + Hindi full descriptions, remove the offer block in docs/store/LISTING.md and the offer
  line in docs/MARKETING.md, then compare Pro purchases / paywall views (Firebase) before vs during.
  Keep ₹49 for good only if purchases at least doubled; too few to tell → extend to end of January.

## Decisions
- No in-app Hindi translation (users are mostly English: IN/UK/US); Hindi store listing only.
- Store name "Cloneout: Photo & Chat Cleaner"; listing + release notes (EN/HI) in docs/store/LISTING.md.
- Growth plan (docs/MARKETING.md): store listing conversion + experiments, ratings, weekly short videos
  and WhatsApp forwards; paid Google Ads only as a small ₹2-3k learning test (paid installs lose money).

## Open offers to the owner (not started)
- Set up the ₹2-3k Google Ads test plan or a store listing experiment.
- Offer support in billing code (owner declined for now).
