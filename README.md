# Meal Log

An Android companion for [FX Watcher](https://github.com/ahaverty/fx-watcher) (CamAPS FX users).
Right after you bolus for a meal, Meal Log slides up over CamAPS and asks what you're eating, with
your likely meals ready to tap: what you usually have at this time of day, for about this many carbs.
It's the moment you remember best, and one tap beats being asked an hour later.

**[Download the latest Meal Log (meal-log.apk)](https://github.com/ahaverty/meal-log/releases/latest/download/meal-log.apk)**
· [What's new](https://github.com/ahaverty/meal-log/releases)

> **Unofficial and not a medical device.** Not made by or affiliated with CamDiab or Ypsomed.
> Meal Log only records food. It never doses insulin, never suggests a dose and never touches CamAPS.

## What it does

- **After a meal bolus** (10 g or more, changeable): a sheet over CamAPS with up to four guesses
  from your own food history. Tap one to log it at the bolus time; Undo is there for a few seconds.
  Or type: foods you've had before come up as you type, or log your words as typed. "Nothing to
  log" for corrections, and X, "Not now", the dim area or Back to dismiss.
- **Open it any time**: it guesses from the time of day and shows what's logged today.
- **Remind me to bolus**: ordering now, eating in 10 minutes? Pick 5-30 min. If FX Watcher sees a
  bolus before then the reminder cancels itself; if not, it rings like an alarm.
- **Eat timer**: after a pre-bolus (the plan says bolus now, eat in N min) a silent countdown note:
  a buzz at prep time (reaches a watch), "eat now" at eat time or sooner if glucose is under 6.5 and
  falling, a buzz 5 min late and one sound 15 min late (the same note turning loud). A Meal Log plan's bolus
  counts as eaten at the plan's eat time: no late buzz or sound, the note says so and goes 15 min after.
  Glucose up 1.5+ since the bolus after eat time ends it too. Eating now / +5 min / Not eating it; past
  eat time Ate at HH:MM / Other time (Log page) / Not eating it. Optional
  server calls `GET /eat-timer?at=&meal=` (`{prep_min, meal, nudge}`) and `POST /eat-timer/cue {text, kind}`
  (`{home, spoke}`: out of home there is no prep cue).
- **Plan a meal**: describe it or photograph the plate or menu, say when you're eating, and the
  meal server's planner gives the CamAPS entry and when to bolus. Its reminders set themselves.
- **Treat a low**: 4 / 8 / 12 g or your own amount, the suggested one first. One tap logs it and sets
  a 15 min recheck that closes itself if you're rising; meanwhile it says "It's working, don't eat
  more yet." Below it, your usual rebound after a low with today's line on top.
- **Eating out**: plan each course as it lands, drinks count towards the night, a 3 h check, steps
  for leaving (walk home or a lift) and how the night went next morning.
- **Can I have this and stay under 10?**: ask it on the Plan page; the answer comes from your own
  similar meals, with the smallest change if the odds are poor.
- **Experiments**: the changes you're trying, with meals since and the verdict.
- **Updates itself** from this repo's releases (quiet notification, or Settings > Check for update).

Long-press the icon for shortcuts. Links open pages too: `meallog://plan?text=...&camera=1`,
`meallog://log`, `meallog://reminders`, `meallog://remind?min=15&text=...`, `meallog://settings`,
`meallog://hypo`, `meallog://out`, `meallog://experiments`.

## Notification lifetimes

Every notification clears itself when what it is about happens, and otherwise ends at a set time (`NotifLife.kt`,
9 Dec 2026). An urgent one still unanswered (a bolus not seen, a glucose check that is still true) is never cleared
early; it keeps nagging and then turns into a "Missed" note. After a reboot or update, notes for anything already
closed are taken away.

| Notification | Clears when | Otherwise ends |
|---|---|---|
| Bolus alarm (rings, popup) | CamAPS shows the bolus (FX Watcher), Done, Skip, plan replaced or cancelled | never while unanswered: nags every 5 min, then Missed |
| Bolus check "Wait 10 min" / "Don't bolus yet" | the recheck rings, bolus seen, Done | 5 min after its recheck time |
| Glucose check ("if under 5 and falling") | glucose no longer matches (checked with live glucose on every ring, every 5 min) | Missed after 4 rings; closed 30 min after its time |
| Plan step (Boost at 22:30, slow meal) | Done, Skip, Boost or Ease-off seen started, plan replaced or cancelled | 45 min after its time |
| Log what you ate | the meal is logged (app, sheet or voice) | 2 h after its time |
| Missed note | "I did it" | 2 h |
| Countdown to the next reminder | nothing open in the next 6 h | follows the reminders |
| What are you eating? (sheet) | the sheet is opened or the meal is logged | 2 h |
| Logged for you / Logged from your plan | | 1 h |
| Meal plan ready / didn't work | the app is opened | 1 h |
| Planning (progress) | the plan is ready, fails or is cancelled | with the plan |
| Eat timer notes | eating starts, a hypo treatment is logged, glucose up 1.5+ after eat time, the timer ends | the end of the timer (a plan's bolus: 15 min after eat time) |
| Heading home | Not yet, or the night ends | 3 h |
| Bolus backstop (phone note from the server) | the bolus is seen or the app reports it has it | 1 h (HA `timeout`) |
| Meal question (phone note from the server) | answered, logged elsewhere or "Nothing to log" | 24 h |
| Dinner heads-up / dinner bolus (server) | | 3 h / 45 min |

## Setup

1. Install or update FX Watcher 3.11.0+ **before** Meal Log (Android only grants FX Watcher's
   bolus permission to apps installed after it). Turn on FX Watcher's Settings > Connections >
   **Share boluses with other apps**.
2. Install Meal Log, allow **Display over other apps** (so it may open over CamAPS) and
   notifications.
3. Settings: your meal server's address and token, plus a Cloudflare Access service token if the
   server is behind Access.

## The meal server

Meal Log keeps no food data itself. It talks to a small HTTP server you run next to your food diary
(the author's is a Python service in front of a self-hosted SparkyFitness). Every request carries
`Authorization: Bearer <token>`; times are local, `YYYY-MM-DD HH:MM`.

| Call | Does |
|---|---|
| `GET /suggest?at=&carbs=` | `{meal_type, suggestions: [{id, label, carbs, times, items: [food]}], today: [{time, name, carbs}]}` |
| `GET /foods?q=&at=` | `{foods: [food]}`, past foods matching the typed words |
| `POST /log {at, items: [food]}` | logs those foods at `at`; `{logged: [text], entry_ids, problems}` |
| `POST /undo {entry_ids}` | deletes what `/log` just made |
| `POST /text {at, text}` | free text to estimate and log later; `{queued: true}` |
| `POST /skip {at}` | that bolus had no food |
| `POST /plan {text, image_b64?, eat_in_min?, session?}` | starts a plan; `{job}` |
| `GET /plan/<job>` | `{state: working/done/failed, text, session, extras: {eat_in_min, bolus_in_min, bolus_when, carbs, slow_carbs, reminders: [{in_min, text}], summary}}` |

| `GET /hypo`, `POST /hypo {grams, at}`, `GET /hypo/status` | what to take for a low, log it (returns the recheck reminder), how it's going |
| `GET /rebound?at=` | `{bands: [{min, p25, median, p75}], today: [{min, mmol}], low: {at, nadir, tier?}, line, warnings}` |
| `GET /hypo/view` | the Treat a low page in one call: readings, forecast, markers, verdict, plus `glance` and `lows` (below) |
| `GET /glance` | the shared glance status: `{label, key, level, trend, arrow, value, low_in_min, colour}` |
| `GET /lows?hours=48` | the shared low tiers: `{episodes: [{tier, words, label, lowest, lowest_at, minutes_under, ongoing, colour}]}` |
| `GET /care` | `{sensor: {start, end, grace_end, exact}, site: {start, end, change_at?, next?}}` for the two slim lines (asked on open, on resume and every 5 min) |
| `GET /out`, `POST /out/start {place?}`, `POST /out/course` (as `/plan`), `POST /out/drink`, `POST /out/leaving {walking, walk_min}`, `POST /out/close` | eating out |
| `GET /experiments`, `GET /experiments/<id>` | the experiments list and one's before/after |

`POST /plan` also takes `mode: "under10"`; the answer's `extras.under10` is `{verdict, record, separates, smallest_change}`.
Reminders (`extras.reminders`, `checks`) may carry `id` (same id replaces), `if_glucose.not_trend`,
`close_if: "rising"` and `action: {label, url}` (a button that opens that page).

`food` is `{food_id, name, quantity, unit, carbs}`.

**Glucose words and low names (9 Dec 2026).** Whatever Meal Log says about glucose *now* (the Treat a low page's
word and colour, the glucose chip on the plan card) is the shared glance status, the same as the watch and FX
Watcher's widget: a 15 min fit, labels like "Low in ~20 min", "Falling, may go low", "Significant low", coloured
by key (low and low_soon red, low_side amber, ok green, high orange, very_high purple; `Glance`, `BandColors`).
A past low is named by the shared tiers with its colour beside the word (`LowTier`): dip amber, low red,
significant and severe low deep red. Only the server works these out; the app shows them.

## Building

JDK 17+, Android SDK 35: `gradle :app:assembleRelease`. A local `secrets.properties`
(`MEAL_URL`, `MEAL_TOKEN`, `CF_ID`, `CF_SECRET`) bakes default settings into a private build; it
is git-ignored and the public build has none. Releases: bump `versionCode`/`versionName` in
`app/build.gradle.kts`, add a `**New in ...**` line to `RELEASE_NOTES.md`, push a `v*` tag; CI
signs it and publishes `meal-log.apk` + `version.json`, which the app's updater reads.
