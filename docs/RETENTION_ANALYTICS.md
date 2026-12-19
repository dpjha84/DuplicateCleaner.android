# Measuring retention

## 1. What the app sends (from 1.3.0)
Automatic (Firebase): `first_open`, `session_start`, `user_engagement`. These alone give retention.

Added for splitting users into groups (user properties):

| Property | Values | Question it answers |
|---|---|---|
| `access` | `full`, `media`, `none` | Do people who refuse All files access leave? Does "Photos & videos only" keep them? |
| `weekly_check` | `on`, `off` | Do reminders bring people back? |
| `notifications` | `on`, `off` | Same, for whether notifications are actually allowed |
| `cleans` | `0`, `1`, `2-4`, `5+` | Do users who clean once come back? |
| `plan` | `free`, `pro` | (already there) |

Every event also carries `days_since_install`, so you can see *when* returning users come back
(e.g. `notification_open` on day 3 = the first weekly check worked).

Limits: Analytics only counts users who accepted the consent form (EEA/UK) and kept
"Share anonymous usage data" on, and debug builds send nothing. **Play Console is the complete count**
(see 4); use Firebase for the "why".

## 2. One-time setup in the console (5 minutes)
Firebase console → Analytics opens Google Analytics (GA4) for the project.
1. **Register the user properties**: GA4 → Admin → Custom definitions → Create custom dimension →
   Scope **User**, one per property: `access`, `weekly_check`, `notifications`, `cleans`, `plan`.
   (Without this they can't be used in reports. Data counts only from the day you register.)
2. **Register `days_since_install`**: Custom definitions → Custom metrics → Scope Event, unit Standard.
3. **Mark key events**: Admin → Events → mark `scan_complete` and `clean_complete` as key events.

## 3. Where to look
- **Quick view:** Firebase console → Analytics Dashboard → "User retention" card
  (Day 1 / Day 7 / Day 30 of each week's new users).
- **GA4 → Reports → Engagement (or Retention)**: returning users and cohort retention over 42 days.
- **The useful one, GA4 → Explore → Cohort exploration:**
  - Cohort inclusion: `first_open`
  - Return criteria: **`scan_start`** (someone who opens and leaves isn't "retained" for a cleaner;
    a new scan is)
  - Granularity: Weekly (daily is too noisy at this volume)
  - Breakdown: `access`, then `weekly_check`, then `cleans`
- **Funnel exploration** (first-week funnel): `first_open` → `access_explainer_view` → `access_choice`
  → `scan_complete` → `clean_complete` → `notification_open`. The biggest drop is where to work next.

## 4. Play Console (the complete numbers)
- Statistics → **Installed audience** / **Uninstalls**, per day, all users.
- User acquisition → **Retained installers** (day 1/7/15/30 per traffic source, ads vs organic).
  Compare Google Ads vs organic here before raising the budget.

## 5. What "good" looks like for a cleaner app
Rough targets at this size: day-1 retained installers ≥ 40%, day-7 ≥ 20%, and a weekly `scan_start`
return rate that goes *up* for `weekly_check = on` versus `off`. Expect noise until about 300 new
users per cohort; judge trends over 2-3 weekly cohorts, not single days.
