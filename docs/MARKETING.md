# Marketing plan (1.4.0): WhatsApp & photo cleaner

Goal: 1,000 installs and better retention. That needs about 25 installs a day for 5 to 6 weeks.
Today (Dec 2026): about 58 installed users, nearly all in English (India 24, UK 16, US 15 per Play Console).
Budget: zero to start. Paid ads only once the numbers below show the listing converts.

## Week 1: listing (biggest lever, costs nothing)
1. Publish 1.4.0 with the new listing in `docs/store/LISTING.md` (name, short and full description, release notes).
2. Add the Hindi translation of the listing (same file). App name stays English.
3. New screenshots, in the order and with the captions in LISTING.md. The first two matter most.
4. Start a **store listing experiment** (Play Console → Grow users → Store presence → Store listing experiments):
   - A: short description "Clean WhatsApp junk, duplicate photos & old screenshots. Free up space safely."
   - B: "Phone full? Clear WhatsApp duplicates and old screenshots in one tap."
   - 50/50, run until Play shows a result (usually 2 to 3 weeks). Then test screenshot 1 the same way.

## Week 1 to 2: first 50 honest reviews
- Ask people who really use it (friends, family, colleagues) to try the WhatsApp cleanup and rate it.
  Never pay for reviews or swap them; Play removes them and can suspend the app.
- Reply to every review within a day, especially bad ones (say what was fixed and in which version).
- The app already asks for a rating after a clean of 100 MB or more.

## Ongoing: free channels where the problem is felt
| Channel | What to post | How often |
|---|---|---|
| Own WhatsApp groups and status | The forward message below, plus your own "freed X GB" share card | Once, then when you free a lot |
| Reddit r/androidapps | "I built…" post with before/after numbers (read the sub's self-promo rules first) | Once per release |
| Reddit r/developersIndia | Showcase thread: what you built and what you learned | Once |
| YouTube Shorts / Instagram Reels | 20 s screen recording (script below) | 1 to 2 a week for a month |
| Small Indian tech YouTubers (10k to 100k subs) | Short email; offer Pro promo codes for them and their viewers | 10 emails, expect 1 to 2 yes |
| Telegram Android / tech groups | Same as the WhatsApp message, only where promotion is allowed | Once each |

Pro promo codes: in Play Console search "Promo codes" and create codes for the Pro in-app product (one-time products support them).

## Templates
**New Year offer line (until 15 Jan 2027), add to any post:** "Pro is ₹49 instead of ₹99 until 15 Jan, one-time, no subscription." / "Pro 15 जनवरी तक ₹99 की जगह सिर्फ़ ₹49, एक बार की ख़रीद।"

**WhatsApp forward (English):**
> My phone was full again. Turned out WhatsApp had saved the same photos and videos over and over. This app found 2.3 GB of extra copies and old screenshots, keeps one of each, and moves the rest to a Trash you can undo. Free: https://play.google.com/store/apps/details?id=com.dpjha.cloneout

**WhatsApp forward (Hindi):**
> फ़ोन फिर से भर गया था। पता चला WhatsApp एक ही फ़ोटो और वीडियो बार-बार सेव कर रहा था। इस ऐप ने 2.3 GB की अतिरिक्त कॉपी और पुराने स्क्रीनशॉट ढूंढे, हर फ़ाइल की एक कॉपी रखी, बाकी ट्रैश में (वापस ला सकते हैं)। फ़्री: https://play.google.com/store/apps/details?id=com.dpjha.cloneout

Replace 2.3 GB with what you really freed. Never quote a number you didn't see.

**Reel / Short script (20 s, screen recording on a test phone with no private content):**
1. 0 to 3 s: Home screen, storage bar nearly full. Text: "Phone full again?"
2. 3 to 8 s: tap WhatsApp; the list shows "Extra copies" selected with the size. Text: "WhatsApp saves every forward again"
3. 8 to 13 s: tap Clean up; the snackbar shows the space moved to Trash. Text: "One tap. One copy of each kept."
4. 13 to 17 s: Screenshots, "Older than 30 days". Text: "Old screenshots too"
5. 17 to 20 s: logo and "Cloneout on Google Play".

**Email to a YouTuber:**
> Hi <name>, I'm an independent developer in India. My app Cloneout finds the duplicate photos and videos WhatsApp saves every time something is forwarded, and old screenshots, and cleans them safely (Trash with undo, nothing uploaded). If it fits a "free up storage" video, I'd be glad to send Pro codes for you and your viewers. No payment involved, and honest opinions are welcome. Play link: <link>

## Paid (only after the listing converts)
- Google Ads App campaign, India, Android, target "installs", ₹300 to ₹500 a day for 7 days.
- Go on only if cost per install × (1 / share of users who buy Pro) is below ₹99. Otherwise stop: it loses money.

## Measure every Monday (10 minutes)
| Where | Number | Why |
|---|---|---|
| Play Console → Statistics → Store listing acquisitions | Visitors → installers conversion | Is the listing working? Aim for over 30% |
| Play Console → Statistics | Installs, uninstalls, installed audience | Growth vs churn |
| Firebase → Retention | Day 1 and day 7 return | Retention |
| Firebase → Events | `tool_open` (whatsapp), `quick_pick`, `clean_complete`, `share_tap`, `notification_open` | Which 1.4 features are used |
| Play Console → Monetize | Pro purchases | Revenue |

Write the numbers in a simple sheet, one row per week. Change one thing at a time so you know what worked.
