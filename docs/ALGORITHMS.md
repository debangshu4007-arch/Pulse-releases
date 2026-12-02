# Pulse — score algorithms

These are **transparent approximations** of Whoop-style scores, built from published sports-science methods.
They are not Whoop's (or Bevel's) proprietary algorithms and are not medical devices. All code lives in
`app/src/main/java/com/deb/pulse/score/ScoreMath.kt` and is covered by `app/src/test/.../ScoreMathTest.kt`.

## Day definition
- A **day** is keyed by the local date you woke up.
- **Main sleep** for day D = the longest Health Connect `SleepSessionRecord` ending on D before 18:00 local
  (a session ending after 18:00 counts toward the next day).
- **Strain** for day D uses heart-rate samples from 00:00–24:00 local on D.
- v0.8.2: Pulse stores everything it reads and keeps it (see "Data store and sync"). The first sync reads 120 days
  (90 shown + 30 baseline), then backfills older history 30 days per sync. Minute heart rate is read per day, a few days
  per sync.

## Strain (0–21)
1. Max HR = **208 − 0.7 × age** (Tanaka 2001). Age is set in Settings (default 28 → 188 bpm).
2. Resting HR = that day's `RestingHeartRateRecord`, else the most recent known RHR, else 60 bpm.
3. For consecutive HR samples with gap Δt ≤ 5 min (bigger gaps = not worn / not synced, skipped):
   - HR reserve fraction `HRr = clamp((HR − RHR) / (HRmax − RHR), 0, 1)`
   - **Banister TRIMP** += `Δt(min) × HRr × 0.64 × e^(k × HRr)`, k = 1.92 (male), 1.67 (female) or 1.795 (other: the mean of the two; v1.3.3). Other also uses the mean for the VO2 norm (43) and the Mifflin-St Jeor offset (−78).
   - **Edwards TRIMP** (shown in detail) += `Δt × zone`, zones 1–5 = 50–60 … 90–100 % HRmax. Zone minutes feed the zone-ring tile.
4. Log mapping: `x = 5.3 × ln(1 + TRIMP / 8)`; above 18 it is soft-capped: `18 + 3 × (1 − e^(−(x−18)/3))`, max 21.
   Calibration: TRIMP 15 ≈ 5.6 (rest day), 80 ≈ 12.7, 200 ≈ 17, 500+ → 20+.
5. Strain is "no data" if under 30 min of HR coverage that day.

## Sleep (0–100 %)
- **Need** = base (7.5 h, or Settings override) + **strain adjustment** `max(0, prevStrain − 10) / 11 × 45 min`
  + **debt** = weighted shortfall vs base of the last 3 nights (0.5 / 0.3 / 0.2, newest first), capped at 2 h.
- **Asleep** = sum of LIGHT + DEEP + REM + SLEEPING stages; if the session has no stages, the whole session (estimate).
- Components (weights renormalise over what's available):
  | component | weight | definition |
  |---|---|---|
  | Performance | 0.55 | `min(1, asleep / need)` |
  | Efficiency | 0.15 | `asleep / time in bed`, mapped 70 % → 0, 95 % → 1 (only when stages exist) |
  | Restorative | 0.15 | `(deep + REM) / asleep`, full marks at 40 % |
  | Consistency | 0.15 | mean |deviation| of bed & wake time vs the prior-7-night median (clock measured from noon so midnight wraps correctly); 0 min → 1, ≥ 120 min → 0; needs ≥ 3 prior nights |
- Bands: ≥ 85 OPTIMAL, 70–84 SUFFICIENT, < 70 POOR.

## Recovery (1–99 %)
- Baseline = up to 30 prior days (excluding today). **Minimum 4 days** of RHR (or HRV) or the score shows **CALIBRATING n/4**.
- z-scores (each clamped ±3):
  - `zHRV = (ln HRV − mean(ln HRV_baseline)) / max(sd, 0.05)` — RMSSD averaged over the sleep window
  - `zRHR = −(RHR − mean) / max(sd, 1.5 bpm)` (lower RHR = better)
  - `zSleep = (sleep performance − 0.85) / 0.10`, clamped −3 … +1.5
  - `zResp = −|resp − mean| / max(sd, 0.3)` — any deviation of breathing rate is a penalty (illness signal)
- Weighted composite:
  - With HRV: 0.50 HRV + 0.25 RHR + 0.15 sleep + 0.10 resp
  - **Without HRV (graceful degradation):** 0.55 RHR + 0.35 sleep + 0.10 resp
  - Missing items drop out and weights renormalise.
- `Recovery = 100 × Φ(z + 0.2)` (Φ = standard normal CDF), clamped 1–99. An average day lands ≈ 58 %.
- Bands: ≥ 67 green (OPTIMAL), 34–66 yellow (FAIR), ≤ 33 red (LOW). Display labels Optimal / Fair / Low (renamed from Primed / Moderate in 1.3.5-dev; thresholds unchanged, nothing persisted).

## Fallbacks / estimates
- **Resting HR estimate**: if no `RestingHeartRateRecord` exists for a day, RHR = lowest 5-sample rolling mean
  of HR during the main sleep (marked `BPM*` / "est.").
- HRV, respiratory rate, SpO2: averaged over the sleep window (+1 h after waking); if none, any reading that date.
- Steps / active calories: Health Connect daily aggregates (de-duplicated across apps by Health Connect).

## Training (v0.4)
- **Estimated 1RM (Epley):** e1RM = kg × (1 + reps / 30); one rep = the weight itself. Shown per set and charted as the best set per session.
- **Volume:** Σ kg × reps over completed non-warm-up sets. Assisted sets add 0 (no external load); bodyweight sets count only added kg.
- **PRs:** a completed non-warm-up set beats the best value in all workouts that *started earlier* (later or deleted workouts never count). Kinds: heaviest weight, best e1RM, best set volume, best session volume, rep PR (more reps than ever at that weight or heavier), longest duration, longest distance. An exercise needs one earlier session before it can earn a PR.
- **Workout strain:** raw Health Connect heart rate between start and end → Banister TRIMP with the same HRmax / resting HR / sex weighting as daily strain → strain = 5.3 · ln(1 + TRIMP / 8), soft-capped at 21. Needs ≥ 5 min of covered HR (gaps > 5 min are excluded). This is the workout's contribution; the day's strain still comes from the whole day's HR.

## Data store and sync (v0.8.2, `data/sync/SyncEngine.kt`, `data/store/`)
- **Store**: `cloud.db` schema 2. `hc_raw` = Health Connect records per kind × day (sleep by wake day, exercise by start
  day, the rest by civil day; minute HR as avg/max/min per minute); `hc_days` = daily inputs built from them;
  `daily_scores`; `day_timelines`; `sync_state`. Nothing is pruned. A row with an empty list means "read, nothing
  there"; a missing row means "never read".
- **What a sync reads** (Health Connect, sequential, per-call timeout + retry + hang guard): days reported by the
  changes token of each record group (upserts; a deletion → last 7 days; an expired/failed token → from the last good
  sync − 2 days), the last 3 days always, window days without a stored row, and one older 30-day backfill chunk (stops
  after 2 empty chunks). Minute HR: today, yesterday, days whose HR changed (≤ 10) and 5 older days per sync.
- **Merge into the store**: a read that answered replaces that kind's rows for its days; a failed read changes nothing
  and leaves the days pending. Days whose rows changed (and the next day) are rebuilt with `DayBuilder` from the stored
  rows; kinds without a row keep their previous value (`Incremental.mergeDay`). Strain is recomputed from the stored
  minute HR (resting HR = that day's, else the latest earlier one).
- **Rescoring**: from the oldest changed day (Health Connect or cloud) to today, with the 31 previous days loaded as
  baseline; everything when profile, sleep-need override, source mode or cloud account changed; the days after the last
  scored day when a new day began. Scores then pass `ScoreStability` against the stored ones.
- **Background**: WorkManager periodic sync (1 h default, 4 h, 8 h, daily), Health Connect only with
  READ_HEALTH_DATA_IN_BACKGROUND; also a sync on every app open (≥ 5 min apart).

## Score stability and source merge (v0.7)
- **No partial publishes** (`score/Stability.kt`). A refresh publishes several times. An *intermediate* publish only fills fields that had no value; a field that already had one keeps it until the refresh is complete. The *final* publish replaces a field only when its inputs are at least as complete: recovery needs as many drivers (HRV / RHR / sleep / breathing) and no more than 2 fewer baseline days; strain needs at least the same heart-rate coverage; sleep needs a night of the same quality (stages beat none). A field whose read failed (value → null) keeps the last good value. Changing the source mode or the profile recomputes from scratch.
- **Count-ups remember the last value** shown per metric for the whole process and roll from it, never from 0 (the first ever show rolls up from 82 % of the value). The card and the detail page read the same value through one key, so they always agree.
- **Auto source, per metric** (`gh/SourceMerge.kt`, independent of read order): recorded beats estimated; for overnight metrics (sleep, HRV, resting HR, SpO2, breathing) the wearable's cloud data beats the phone; **steps, total calories and exercise minutes take the larger daily total** (phone-only Health Connect steps undercount when the band's steps live in the cloud); strain uses the source with more heart-rate coverage.
- **Baselines for daily totals** (strain, steps, max HR) use only earlier days with ≥ 12 h of heart-rate coverage, ignore values ≤ 0, and a day in progress shows "so far today" with no better / worse verdict. HR baseline is never 0.

## Body scan (v0.7)
- **Load per set** (kg-equivalent): weight × reps = reps × kg; bodyweight × reps = reps × (profile weight + added kg); assisted = reps × (weight − assistance); timed = 0.5 × weight × minutes; distance = weight × km. Only completed, non-warm-up sets.
- **Muscles**: each exercise's primary muscle gets 1.0 × the load, each secondary 0.5 ×, mapped to 14 regions (neck, shoulders, chest, upper back, biceps, triceps, forearms, core, lower back, glutes, quads, hamstrings, calves; "full body" spreads over five).
- **Watch sessions** (Google Health / Health Connect, not logged in Pulse) map by type (run / walk → quads, calves, hamstrings, glutes; bike; row; swim; yoga; court sports) with load = minutes × HR intensity × 40, where intensity = (avg HR − rest) / (max − rest), 0.15–1 (0.45 without HR). These regions are marked "~" (lower confidence). Strength sessions from the watch are not guessed.
- **Status**: EWMA of daily load with span 7 (acute) and 28 (chronic), λ = 2 / (n + 1), over 42 days. Ratio acute / chronic: < 0.8 undertrained, 0.8–1.3 balanced, 1.3–1.5 high, > 1.5 overreached; a load with no history counts as high. Trained today or yesterday = "recovering". Days since each region was last trained are shown.
- **Brain** = 7-day sleep debt, sleep consistency and deep + REM share. **Heart** = resting HR and HRV vs baseline. **Lungs** = breathing rate and SpO2 vs baseline. Brain shows recovery high / ok / low with the debt in hours; heart relaxed / typical / elevated / strained; lungs steady / shifted / check SpO2 (SpO2 under 93 %), each with the numbers behind it.
- Window 7D (default) or 30D. Tapping a region shows a 30-day load chart, its top exercises by volume, and a coach line.

### Body scan v0.8.2: real data only, estimate until calibrated (`train/BodyLoad.kt`, `BodyInputs`, `Calibration`)
- **Inputs are real only.** Watch sessions come from the day timelines minus Pulse's own HC writes and minus any activity with source `demo` (leftovers the timeline merge keeps from an earlier Demo session) unless Demo mode is on; a score cache whose sources include `demo` is ignored when Demo mode is off. Nothing is seeded: no input = every region `NO DATA`, heat 0, no organs.
- **Steps feed the legs**: steps × 0.05 kg-eq (8,000 steps ≈ 400) × quads 1.0, calves 1.0, hamstrings 0.7, glutes 0.6. On-foot sessions (walk / run / hike / treadmill / stairs / elliptical) are part of the day's steps, so per region and day the on-foot load is **max(steps estimate, on-foot sessions)**, never the sum; other sessions (bike, row, swim, …) add on top. Steps and watch loads are marked `~`.
- **Data days** = distinct days in the 42-day window with any load signal (a counted Pulse set, a mapped watch session, or steps > 0). **Calibrating** while data days < 7: the card and page say "Estimate · calibrating, day N of 7" (seven segments), ratios are not shown (`ratio = null`), and each region's status is an absolute level from its average kg-eq per tracked day: < 300 light, 300–900 moderate, ≥ 900 heavy; heat = average / 1,500 (0.08–1). Regions with no signal stay "No data".
- **Calibrated** (≥ 7 data days): the acute / chronic model above, with two v0.8.2 corrections: the EWMAs start at the first data day and are bias-corrected (÷ (1 − (1 − λ)^k)) instead of assuming six weeks of zeros (that made a few real walks read as "overreached"), and today isn't over: today's steps count as at least the last 7 days' average until the day ends (a quiet morning isn't "undertrained"); logged workouts and sessions count as they are, so a rest day still decays the average.
- **Organs**: heart / lungs need ≥ 3 prior days of RHR / HRV / breathing for a baseline; with fewer they show their values with status **LEARNING** (no invented "typical"). Under 7 baseline days (or fewer than 7 of the last 7 nights for brain) the organ is marked "Estimate". SpO2 under 93 % always reads "check SpO2".
- Known limit: the day timelines (watch sessions) keep 8 days; older days fall back to steps for the legs.

## Pulse Age (v0.7, `score/PulseAge.kt`)
An **estimate** of how old your habits look, not medical advice and not any vendor's algorithm.
- Inputs: **90-day averages** (today excluded for daily totals). Each factor needs ≥ 7 days of data (strength: 14 active days); a factor without data is left out, never guessed. Until **21 days** have any data the tile shows "Calibrating x/21 days".
- Each factor → an all-cause mortality **hazard ratio** (HR) vs a typical adult, then **years = ln(HR) / ln(1.09)** (Gompertz: adult mortality risk rises about 9 % per year of age). Curves are piecewise-linear in log(HR):
  | Factor | Curve (HR) | Source | Cap |
  |---|---|---|---|
  | Sleep duration | 0.97 at 7–8 h; × 1.06 per hour under 7; × 1.13 per hour over 8 | Cappuccio 2010 (short 1.12, long 1.30) | ±2.5 y |
  | Sleep consistency | 0.4 → 1.30, 0.6 → 1.12, 0.75 → 1.0, 0.9 → 0.85 | Windred 2024 (sleep regularity quintiles) | ±2 y |
  | Steps / day | 2,500 → 1.85, 3,553 → 1.67, 5,801 → 1.0, 7,842 → 0.92, 10,901 → 0.78, 16,000 → 0.76 | Paluch 2022 (quartiles 1 / 0.60 / 0.55 / 0.47, rescaled to 5,800) | ±3 y |
  | Zone 1–3 min / week (zone 1 at half weight) | 0 → 1.25, 75 → 1.0, 150 → 0.86, 300 → 0.79, ≥ 450 → 0.76 | Arem 2015 | ±2 y |
  | Zone 4–5 min / week | 0 → 1.04, 20 → 1.0, 75 → 0.91, 150 → 0.88 | Arem 2015 (vigorous share) | ±2 y |
  | Strength min / week | 0 → 1.0, 40 → 0.83, 60 → 0.84, 140 → 1.0, 240 → 1.06 (J-shape) | Momma 2022 | ±1.5 y |
  | Resting HR | 1.09 per 10 bpm above 65 | Zhang 2016 | ±2.5 y |
  | HRV (RMSSD) | 1.05 per 10 ms below the age norm 52 − 0.55 × (age − 20) (18–55 ms) | low weight | ±1 y |
  | VO2max (when a source has it) | 0.87 per 3.5 ml/kg/min above the norm (47 men / 39 women − 0.32 × (age − 25)) | Kodama 2009, Mandsager 2018 | ±3 y |
- Zone minutes come from days with ≥ 12 h of heart rate; strength minutes from Pulse workouts plus watch sessions named strength / weights / gym.
- **Total** = sum of capped factors, capped at **±10 years**; Pulse Age = chronological age (Settings → Account) + total. Needs ≥ 2 factors.
- **Pace of aging** (≥ 45 days of data): the estimate over the last 30 days minus the one over the 30 days before (factors present in both windows), as pace = 1 + change in years, clamped −1 … 3 (1.0 = ageing with the calendar, under 1 = habits improving).
- Shown per factor as ± years with a tip; the three largest positive factors are the "biggest wins". Included in the coach and Ask Pulse context as numbers only.

## Personal baselines and variability (v1.0, `score/insights/Baselines.kt`)
Educational, not diagnostic. Only recorded values are used: a day without a reading is skipped, never filled; values
≤ 0 (unworn days) and non-finite values are ignored.
- **Metrics**: resting HR, HRV (RMSSD), sleep duration (asleep minutes), sleep performance, breathing rate, SpO2 (when a
  source has it), steps, strain, recovery, weight (from logs; the last reading of each day).
- **Window**: the 30 days before today (weight: 90 days, it is logged a few times a week). **Today is never part of its
  own baseline.** Daily totals (steps, strain) only use earlier days with ≥ 12 h of heart-rate coverage when any HR
  coverage exists (same rule as the v0.7 baselines).
- **Calibration**: < 7 baseline days → "Calibrating, day N of 14" (no range, no verdict); 7–13 → provisional range
  (dimmed band, dashed median, "Day N of 14"); ≥ 14 → ready.
- **Centre and spread**: median; robust SD = 1.4826 × MAD (median absolute deviation), floored per metric (RHR 1 bpm,
  HRV 1 ms, sleep 10 min, performance / recovery 2 pts, breathing 0.2 /min, SpO2 0.3 %, steps 200, strain 0.3,
  weight 0.2 kg) so a very stable metric can't turn a tiny change into a big deviation. HRV is skewed, so its median,
  MAD and z are computed on ln(RMSSD) (the reported SD in ms = median × (e^sd − 1)).
- **Normal range** = 10th–90th percentile of the window (linear interpolation). **EWMA** (span 30, bias-corrected) is
  exposed for smoothing. **Variation** = coefficient of variation (sample SD / mean, %).
- **Today's deviation** z = (today − median) / robust SD. |z| < 1 typical; otherwise better / worse for metrics with a
  good direction (RHR lower, HRV / sleep / SpO2 / steps / recovery higher) and higher / lower for the rest (breathing,
  strain, weight). A day in progress (steps / strain before the evening) is "so far" with no z.
- **Trend (7 vs 30)**: median of the valid days among the last 7 (today included when usable; needs ≥ 4) minus the
  baseline median. Flat when the gap is < 0.5 robust SD.
- **Sustained shift**: consecutive most-recent days beyond ±1 robust SD on the same side; 3+ is called out ("above your
  range 3 days running"). One noisy reading never is.

## Schedule regularity (v1.0, `score/insights/Regularity.kt`)
Pulse has no timestamped skin-temperature series (Fitbit / Health Connect give at most nightly summaries), so the
research-grade activity–temperature circadian alignment is **not** implemented. This metric only measures sleep timing
and is labelled "Schedule regularity", never "circadian". Algorithm id `schedule-regularity-1`.
- **Input**: one main sleep per wake day (the longest; same day rule as Sleep), from `hc_days` sleep sessions (awake
  stages used) or, when only `daily_scores` are at hand, the bed and wake times (whole session = asleep).
- **Sleep Regularity Index** (Phillips et al. 2017): each wake day D is a 1-minute grid over [D−1 12:00, D 12:00)
  local; a minute is asleep inside the session and outside AWAKE / OUT_OF_BED stages. For every pair of recorded
  consecutive days, count minutes in the same state. SRI = 200 × matching / compared − 100 (−100 … 100); the score shows
  it clamped to 0 … 100. Missing nights break pairs and are never guessed. Sleep outside the noon-to-noon window and
  naps are not seen (daytime = awake).
- **Ready** with ≥ 7 nights and ≥ 5 consecutive pairs in the last 14 days; else "Learning · n of 7 nights".
- **Bands** (anchored on the UK Biobank SRI distribution, Windred et al., SLEEP 2021, ~61,000 adults: median 81.0, IQR
  73.8–86.3, one in five above 87.3 and one in five below 71.6): ≥ 87 very regular, 81–86 regular, 72–80 variable, < 72
  irregular. Pulse sees main sleep only (no naps or actigraphy fragmentation), so its SRI tends to read a little higher.
  These are labels, not clinical cut-offs.
- **Shown alongside** (circular statistics so 23:30 and 00:30 average to 00:00): bedtime, wake and mid-sleep SD
  (minutes), mean bed / wake clock, weekend-vs-weekday mid-sleep gap (wake days Sat/Sun vs Mon–Fri, 2+ of each;
  "social jetlag" approximation without knowing work days), and this week's SRI vs the week before (3+ pairs each;
  ±3 = "about as regular").
- Known limits: DST days are treated as 1,440 minutes; the window is clock-based, so a nap or split sleep isn't merged.
