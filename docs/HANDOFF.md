# Handoff

Read CLAUDE.md first. State on 31 December 2026:
- **1.5.0 (64)** is live on Play. New name, short description and Hindi listing were sent for review on 26 Dec; sending more listing changes restarts it.
- **1.6.0** is on `feature/1.6.0-unified` and goes out **without Google Drive** (owner, 31 Dec): the repository variable `DRIVE_ENABLED` is `false`.
  The code stays; set it to `true` and build again once Google has approved Drive. Steps for Google: `docs/GOOGLE_DRIVE_SETUP.md`.
- Google's branding check refuses the github.io homepage ("not registered to you", twice). Likely fix: a domain the owner buys.
- Real Drive sign-in is untested until the OAuth client exists; tests use a stand-in provider and a local server.

## Pricing
- New Year offer until 15 Jan 2027, by changing the base price: India ₹49 (was ₹99), elsewhere from US$2.99 (was US$4.99).
- On 15 Jan: restore the old prices, remove the "NEW YEAR OFFER" first line from the English and Hindi descriptions, the offer block in
  docs/store/LISTING.md and the offer line in docs/MARKETING.md, then compare Pro purchases / paywall views before and during.
  Keep ₹49 for good only if purchases at least doubled; too few to tell → extend to the end of January.

## Decisions
- No in-app Hindi translation; Hindi store listing only.
- Think big: features most cleaners don't have (cloud storage first). More providers after Drive.
- Google Photos cleanup is not possible: its API only shows an app its own uploads.
