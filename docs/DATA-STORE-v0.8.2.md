# v0.8.2: Pulse keeps its own data (local health store + background sync)

Deb: "It should fetch the data, store it, and keep it … Health Connect is just a way to fetch the data." and
"Health Connect data is not appearing … It only appears after I connect my Fitbit Air in the Health app."

## 1. Why data only appeared after connecting the Fitbit Air (found in code, not reproduced on the phone)

The Fitbit side: Google Health (`com.fitbit.FitbitMobile`) writes to Health Connect only when it syncs the band, which
happens when its app is open (connecting / reconnecting the Fitbit Air forces one) or in its own background sync,
which HyperOS restricts. Health Connect has nothing new until then. That part is outside Pulse. The Pulse side made it
much worse:

1. **Pulse only read when it was opened, and only if its cache was > 30 min old** (`PulseViewModel.isStale`). Coming
   back from Google Health within 30 min of the last refresh read nothing; Deb had to pull to refresh.
2. **The only background read was a once-a-day 09:30 job that silently did nothing** without
   `READ_HEALTH_DATA_IN_BACKGROUND` (`DailyRefreshWorker`). That permission is only offered in the first-run
   permission sheet; once the core permissions are granted nothing ever asks again, and there was no setting for it. So
   on most installs Pulse never read in the background at all: whatever Google Health wrote overnight waited for the
   next app open.
3. **Days that were read before Google Health wrote them were never read again.** `Incremental.plan` marked a day
   "complete" when every kind *answered*, including an EMPTY answer, and re-read only the last 3 days. A day read while
   Google Health hadn't synced yet stayed empty forever; history Google Health back-filled later (exactly what happens
   when the band is reconnected) only showed up for the last 3 days.
4. **No durable copy.** Inputs lived in a 120-day rolling JSON file (thrown away whole on a time-zone or format change;
   a profile change forced a 120-day Health Connect re-read), scores in DataStore (90 days), day breakdowns for 8
   days, and the cloud cache was pruned after 100 days. Pulse behaved like a view on Health Connect, not an app with
   its own data.
5. **Today waited for Health Connect on a cold start.** The gate stayed on CHECKING (blank Today) until the
   permission check answered (8 s × 2 + the feature check), and a missing core permission put the onboarding screen
   over data Pulse already had.
6. Leaving Pulse mid-refresh (e.g. to open Google Health) without background access makes the remaining reads fail
   with SecurityException (the existing "Reading stopped when Pulse left the screen" banner).

Fixes: 1 → sync on every app open (at most every 5 min); 2 → WorkManager periodic sync, default every hour, with
background permission shown in Settings and Data check and an **Allow background sync** button; 3 → Health Connect
changes tokens: any day Google Health writes or rewrites, however old, is re-read on the next sync; 4 → the local
store below, kept forever; 5 → Today shows stored scores immediately, and with stored data the gate stays on Today
(the banner says what's missing).

## 2. The store (cloud.db schema 2)

`cloud.db` (Room) goes from version 1 to 2 by an **auto-migration that only creates tables**; `gh_days` (Google Health
cloud days) is untouched and is no longer pruned. Schema JSONs: `app/schemas/com.deb.pulse.gh.CloudDb/{1,2}.json`.

| table | key | holds |
|---|---|---|
| `hc_raw` | kind, day | Health Connect records per kind and day, converted (`data/store/RawCodec.kt`): sleep sessions + stages (by wake day), resting HR, HRV, breathing, SpO2, bodyweight (timestamped values), exercise sessions (start, end, title, exercise type, origin), steps / active / total kcal (daily aggregate), daily HR avg/min/max, **minute heart rate** (avg, max, min per minute, ~15 kB/day). Empty list = read, nothing there; no row = never read. |
| `hc_days` | date | daily inputs built from `hc_raw` (v0.8.1 inputs format, strain included) |
| `daily_scores` | date | computed scores (Health Connect merged with cloud per source mode) |
| `day_timelines` | date | day breakdowns (stages, 5-min HR, activities with strain, hourly steps) |
| `sync_state` | k | changes tokens per record group, backfill cursor, pending (dirty) days per type, last good sync, import flag |

Nothing is pruned. On the first v0.8.2 run the v0.8.1 files (`inputs_cache_v3.json`, DataStore scores,
`timeline_v1.json`) are imported once into the store and **left in place**; demo data is never imported.

The UI reads scores (newest 90 days) and timelines (newest 8) from the store through Room flows
(`Stores.cache`, `TimelineStore.flow`). Demo mode keeps the DataStore / JSON copies. The DataStore scores copy is still
written after every sync as a fallback and so a downgrade to 0.8.1 still has data.

## 3. Sync (`data/sync/SyncEngine.kt`, pure Kotlin, used by `Refresher`)

1. One **changes token** per record group (sleep, resting HR, heart rate, steps + calories, HRV, breathing, SpO2,
   exercise). `getChanges` gives the days with inserted/updated records → those days are dirty. Deletions carry no
   time → the last 7 days are dirty. Expired / failed token → re-read from the last good sync minus 2 days, and take a
   new token. Two timed-out change calls stop the token pass (no 16 s per group on a hung Health Connect).
2. Always the last 3 days (overlap), and every day in the 120-day window without a stored row (first sync, upgrade).
3. Once the window is complete, **one older 30-day chunk per sync** (as far back as Health Connect gives; stops after 2
   empty chunks or 10 years).
4. Dirty days are read in phases (newest 7 days first, then contiguous runs), sequential, with the existing 8 s
   timeout + retry, hang guard and quota stop; only types dirty in a phase are read. Minute HR is read per day: today
   and yesterday always, days whose HR changed (≤ 10 extra) and 5 older days per sync (v0.2 lesson).
5. A read that answered replaces that kind's rows for its days; a failed read leaves stored rows alone and keeps the
   days pending (`hc.dirty`) for the next sync.
6. Only days whose rows **changed** are rebuilt (plus the next day: its night and estimated resting HR use the previous
   day). Scores are recomputed from the oldest changed day to today (with 31 days of baseline loaded), or for everything
   when the profile / source mode / cloud account changed (`Rescore`). A profile change also recomputes strain from the
   stored minute HR without touching Health Connect.
7. The Google Health cloud sync is unchanged (30-day incremental fetch); the days whose cached content changed are
   added to the rescoring set.

## 4. Background sync

WorkManager unique periodic work `pulse-sync` (`data/sync/SyncScheduler.kt`): Every hour (default) / 4 h / 8 h /
Daily (Daily keeps the ~09:30 start), flex 15/30/60/120 min, battery-not-low, exponential backoff, `UPDATE` policy;
the old `daily-refresh` job is cancelled. Scheduled on app start and when the setting changes (Settings → Background
sync, persisted in DataStore `sync_interval_h`). The worker reads Health Connect only with background access; without
it, only the cloud syncs and the result is recorded ("skipped: background access not allowed"). Settings and Data check
show last sync, the last background run, the background-access state and (Data check) what the store holds. The
`READ_WEIGHT` permission is new and optional.

## 5. Not done / limits

- Not tested on Deb's phone; background reads depend on Health Connect offering the background feature (Data check
  shows UNSUPPORTED when it doesn't) and on HyperOS letting WorkManager run (Autostart / battery "No restrictions").
- Bodyweight is stored but not used by any score yet. Exercise average HR is not stored per session (it is derived from
  the stored minute HR in the day breakdown).
- In Google Health-only mode a profile change rescores but doesn't recompute strain of old Health Connect days.
- No size cap (by decision). Rough size: ~20 kB/day with minute HR → ~7 MB a year.
