# C block field test protocol (phase 4)

A short guide to collecting floor-tracking and routing data on C block, and to replaying it on a computer. The goal is
to measure the phase 2 and 3 work on real stairs and lifts (MULTI_FLOOR_NAVIGATION.md §2.7) before any threshold is
tuned.

## 0. C block test checklist (B1–F5)

The same list is on *Tools → Link floors* (C block test checklist card).

1. **Import all 7 floors.** *Buildings → Import all 7 C block floors* adds C-B1, C-GF, C-F1 … C-F5 to one building in
   one go (it never replaces a floor that is already there) and then links the block. *Add floor* one by one still works.
2. **Link C block automatically.** *Link floors → Link C block automatically* (safe to tap again: it never doubles a
   link). It adds east and west stairs between neighbouring floors (12) and the lift between every pair of floors (21),
   and fills in any missing floor heights with 3.81 m ± 0.15 m per storey (25 steps × 6 in); heights you set yourself
   are kept. Every link is saved **checked**, so tracking uses it straight away. Links at an **estimated** landing keep
   the name "… (estimated position — check on site)" and get a wider 4 m area (2 m otherwise): west stairs on B1, GF,
   F2, F5 and the lift on GF–F4. C links saved unchecked by an earlier version are switched on by this button and once
   when the app starts. On B1 and GF there are two east landings; the one at about 0.85 of the floor width (B1 (2), GF (2)) lines up
   with the east stairs on F1–F5 and is used. The other one (B1 (1), GF (1)) looks like a separate B1–GF stair and is
   not linked; if the east stairs you take start there, move the link end in *Edit*.
3. **Quick Wi-Fi survey.** *Map setup → Wi-Fi spots → Apply to all C block floors* (or *Suggest 15 spots on this
   floor*, then *Add all*). It wants 15 spots per floor, at least 4 m apart, and only adds the missing ones: spots you
   already recorded are never moved, renamed or overwritten, and their scans stay (a floor with 5 recorded spots gets
   exactly 10 new ones). New spots sit on the corridor centreline (in spaces wider than 6 m, at least 1.5 m from the
   walls). It reports each floor ("C-F3 added 10 (had 5) · C-F2 added 12, only 12 fit on this floor · C-B1 skipped:
   …"); C-F2 and C-F5 hold fewer than 15. The automatic stair and lift landing spots and mapper anchors are optional:
   they stay and do not count towards the 15.
   Then *Record Wi-Fi*: 15 spots × 6 scans per floor, about 15 minutes per floor with scan throttling off. After each spot the next required spot
   is selected; walk there and tap *I'm at … · Start*. To place spots by hand, turn on *Add spot* first (and *Edit
   outline* before changing the walkable area), so a stray tap never changes the map.
   **After surveying, run the Wi-Fi self-test** (*Record Wi-Fi ⋮ → Wi-Fi self-test*, or *Diagnostics → Wi-Fi
   self-test*). It holds out each recorded scan in turn and matches it against the rest with the live matcher, then
   reports per floor the floor-ID accuracy, how often the scan's own spot came first, and the median and 90% position
   error, plus the spot pairs that look alike ("RP-03 ↔ RP-07 look alike") and a verdict ("Floor ID good (≥90%) ·
   Position ~4 m"). Floor ID below 90% on a floor: add or redo spots there before testing floor changes.
4. **Confirm the estimated landings on site.** Walk to each, adjust with *Edit* if needed, then *Confirm position*
   (this drops "estimated" from the name).
5. **Set map direction (once per building, before navigating).** *Explore → Map options → Map direction → Set map
   direction*. Stand in a corridor, face the TOP of the map (e.g. toward Stairs 1 on C-F3), hold the phone flat in
   front of you and tap Set; hold still for 2 s. The compass accuracy is shown; if it says low, move away from metal,
   wave the phone in a figure-8 and set it again. The C block floors share one value. Afterwards the direction sheet
   offers *Go · direction from the compass*: the start direction comes from the compass, so you do not declare one
   (*I'm facing this way · Go* still uses your declared direction, as an override). A small N/E/S/W rose shows on the
   map.
6. **Turn-on-the-spot check (every start).** For the first 10 s the live card says "Turn on the spot: the arrow should
   turn the same way. If not, use Mirror left/right." Turn left and right on the spot: the arrow must follow.
7. **Test each source alone** (matrix below), with raw recording and markers on.

The screen stays on while navigation or a recording runs, so the phone does not lock mid-course. If the start status
says "N links off: …" or a banner says a floor change was not followed, it names the link and why (switched off, not
checked on site, an end outside the walkable map, …): fix it in *Link floors*.

### Per-source test matrix

*Diagnostics → Floor detection sources* (*Map options* shows the current choice and links there). The default is
Barometer, Wi-Fi and Step cues on and **Lift motion off** (experimental and untuned: turn it on for runs D and E). The
switches are saved, read when Live locate starts and locked during the session; the session's CONFIG row lists them
(`sources=…`) when not the default, and raw recordings get a
"Session floor sources" marker. The floor banner says what changed the floor ("You're on C-F3 · detected by Barometer"),
and each CONFIRMED row has `source=…`.

| Run | Barometer | Wi-Fi | Step cues | Lift motion | Walk | Expect |
|---|---|---|---|---|---|---|
| A | on | off | off | off | stairs up 2, down 2; lift 3 floors | every change by Barometer; heights logged per storey |
| B | off | on | off | off | same | changes only after 3 strong scans on the new floor (slower) |
| C | off | off | on | off | same | stairs/lift dwell cues only seed particles on the far floor; they cannot switch the displayed floor by themselves, so expect Wi-Fi or Relocalise to confirm it |
| D | off | off | off | on | lift rides only | "lift motion UP/DOWN … s ≈ n floor(s)" rows; a weak hint |
| E | on | on | on | on | everything | the real configuration |
| F | off | off | off | off | one staircase | floor never changes until Relocalise |

With all sources off the floor changes only when you relocalise. With Wi-Fi off, Wi-Fi still corrects your position on
the current floor. Step cues (stairs and lift dwell) only seed: they put some particles on the floor the link leads to,
and the displayed floor changes only once the barometer or Wi-Fi agrees. On a phone without a barometer the stairs count
as active while most of the cloud is on a staircase and steps continue. A climb whose stairs cannot reach the floor
count the evidence says (e.g. two storeys up where only one flight exists) moves nobody and is logged as REJECTED.

**Barometer via the nearest link.** A confident barometric storey change (one floor count) that finds no particle in a
stairs or lift area no longer gets rejected: the dot usually drifted sideways off the stairs. The cloud is moved to the
far landing of the nearest link of the right kind (stairs when steps continued, the lift when there were none),
spread over that link's area, and the banner says "detected by Barometer (nearest link)". A climb no link from the
current floor can explain is still REJECTED. While steps continue (stairs), the detector starts a segment at 0.08 m/s
(was 0.12), so a slow storey of stairs (3.81 m in 40 s) is caught; with no steps (lift) it still needs 0.12 m/s, and it
settles below 0.05 m/s; settle 3 s, 4 s rate window unchanged. Checked on a 3.81 m storey: stairs 20–40 s and lift
8–15 s, up and down, with pressure noise at 5–25 Hz; a flat walk gives no event.

**No barometer (most phones in this test).** The status line says "No barometer: floors change by Wi-Fi (and
stairs/lift cues)". Wi-Fi is then the floor switch: two scans in a row that clearly point at another floor move you
through the nearest link to it ("detected by Wi-Fi (nearest link)"). It never switches more than once in about 15 s,
and not while the current floor won either of the last two scans, so alternating scans keep you where you are. A stairs
dwell cue or a lift ride plus one agreeing scan also switches ("Stairs/lift cue + Wi-Fi (nearest link)"); a cue alone
never does. *Map options → Floor sources → Wi-Fi* off turns this off. If the floor is wrong, tap the floor chip and pick
*I'm on C-F4*: the dot moves to that floor's nearest link landing (or, with none close, asks you to tap *I'm here*);
logged as "Manual". Expect the floor to change one or two scans (30–60 s) after you arrive.

- **Floor vote line.** The live card shows why the floor does or does not switch: "Wi-Fi floor vote: F4 62% · F3 38%
  (2 of 2 scans)" (shares of the latest fresh scan; how many of the last two scans clearly named that floor) and the
  cue, "stairs cue: up" / "none", plus "holding at the stairs 8 s" while the hold runs. When Wi-Fi's floor differs
  from the one shown, a line "Wi-Fi thinks you're on F4 · tap if right" switches you there.
- **Near the stairs one scan is enough.** While a stairs or lift cue is active, or the route's next step is the stairs
  or lift and the dot is within 8 m of it, one fresh scan with at least 60% for the next floor that way switches
  through that link ("Stairs/lift cue + Wi-Fi" or "Route + Wi-Fi (nearest link)"). The stairs cue counts stepping
  within the stairs area plus 3 m (4 steps in a row), because the dot often sits a few metres off; the shorter stair
  stride still needs the strict link area. Fixed: when a cue had already moved the dot onto the new floor while the
  screen waited on the old one ("Finding your position…"), Wi-Fi now confirms that floor instead of doing nothing.
- **Floor-change hold.** When a stairs/lift cue starts, or a scan leans to another floor (≥50%), while the dot is
  within the link area + 5 m, the dot stops at the stairs (steps and time still count) so it cannot wander off along
  the old floor; the card says "At the stairs · checking floor…" (or "Climbing stairs… confirming floor by Wi-Fi") with
  *I'm on …* picks. It ends when Wi-Fi switches the floor, you answer the prompt, two scans return strongly (≥80%) to
  the current floor with no cue, or after 60 s (then the prompt shows once more). Tapping *Stairs ↑/↓* or *Lift ↑/↓*
  (shown on the card near a link, also without recording; markers are written only while recording) starts the hold
  at the nearest such link within 15 m.
- **"Did you change floors?"** After 12 s held, or when you leave the stairs area after a cue, with a light buzz:
  *Up to C-F4*, *Down to C-F2* (only floors that link connects, the tapped direction first) and *Same floor*. Up/Down
  moves you through that link (logged "Manual (prompt)"); *Same floor* resumes and stays quiet until you leave the
  stairs area and come back. At most once per stairs visit, gone if Wi-Fi switches first, never within 15 s of a switch.
- **Viewing another floor.** The floor chip offers *View C-F4* (tracking is untouched) as well as *I'm on C-F4*. While
  viewing another floor the banner says "Viewing C-F4 · tracking says C-F3. Tap the map to set your position here"; a
  tap moves you there (floor and position, logged "Manual floor + position"). *I'm on …* also switches the map and
  invites a tap for the exact spot. After any floor switch the map follows the tracked floor unless you are viewing
  another one on purpose.
- **Wi-Fi estimate.** A hollow violet "Wi-Fi" marker shows where the latest fresh scan puts you, on the floor shown only,
  fading after 20 s (*Map options → Show Wi-Fi estimate*, on for this test).

**Mirror left/right.** *Map options → Mirror left/right* (per floor, locked while navigating, saved). It is now **off by
default** everywhere, including the C block floors (on by default last round, it swapped up and down for a start
facing sideways, e.g. at the C-307 door facing the corridor). Use the turn-on-the-spot check: only if the arrow turns
the opposite way to the phone, stop, flip the switch and start again.

### Wi-Fi survey notes

- **6 scans per spot** is the default (editable 1–20, saved; a target you set before, e.g. 8, is kept). Hold the phone
  normally and turn a quarter turn between scans: your body blocks signals. Half way (after 3 of 6, 4 of 8) the screen
  says "Turn around to face the other way", because people walk each corridor both ways. Each spot shows a quality
  line, "6 scans · 23 access points · 9 strong (≥ -75 dBm)"; a spot with few strong access points is worth redoing.
  Only scans taken while you stand at the spot are saved, with every access point heard (no band or name filter).
- **15 spots per floor** (the quick survey) tells the floor apart reliably and gives a rough position. Five spots only
  tell which floor you are on (expect 5–10 m error within it).
  When the scans match several spots equally, the app says "Wi-Fi: floor looks like C-F4 · position within the floor
  unknown (spots look alike)" and uses the scan as floor evidence only (the usual floor gates apply, and the Wi-Fi
  floor switch still turns it off); within the floor it only nudges the dot, never jumps it.
- Recording uses Android's whole foreground budget: a scan every ~6.5 s until 4 scans fall within 2 minutes, then it
  waits (the screen counts down). With scan throttling off in Developer options it scans every 5 s. At 6 scans a spot
  takes about 2 minutes with throttling on (scans 5 and 6 wait for the budget) and about 30 s with it off, so turn
  *Wi-Fi scan throttling* off in Developer options before surveying (15 spots: about 10–15 minutes per floor).
- Navigation scans every 30 s with throttling on, never more than Android's 4 scans in 2 minutes. Right after a floor
  change (or a rejected one) it takes the next scan early, at survey pacing, if the budget allows. **Turn scan
  throttling off** (*Developer options → Wi-Fi scan throttling*) for field tests: navigation then scans back to back
  (the next scan starts when the last one's results arrive, at least 3.5 s apart).
- During a floor hold or a floor-change cue, or within reach of stairs or a lift, it scans at the fastest pacing the
  budget allows, and **one** fresh scan in which ≥ 70 % of the matching spots are on the target floor confirms it.
  Expected confirm time: one scan cycle after the hold or cue starts, about 3.5–7 s with throttling off (it was ~16 s:
  hold targets needed two clear scans at 8 s pacing). With throttling on, burst pacing within Android's budget.

### Heading self-correction and standing still

- The arrow's direction is the phone's forward axis even when it is held upright (the old azimuth flipped 180° or
  went noisy as the phone tilted up). The compass anchor at start is refused indoors when the field is not Earth's
  (outside 35–59 µT, unsteady, or accuracy below medium); then choose your direction on screen.
- While you walk, each particle carries a slowly wandering heading bias. It is pulled toward the corridor or wall
  direction (within 20°) when you walk straight for 4 steps, toward the compass when the field passes the same gate,
  and toward the Wi-Fi track once Wi-Fi fixes have moved ≥ 10 m. Relocalisation keeps the learned bias.
- Wi-Fi pulls the cloud harder when confident (10–30 % of particles redrawn around the fix). Two confident scans in a
  row agreeing on a spot more than 6 m away re-centre the cloud even when it looks healthy; one odd scan never does.
- Standing still (steady phone, no step for 1.5 s): steps need a 0.3–1.2 s cadence and a real acceleration peak (a
  lone step is held until the next one confirms it), Wi-Fi corrects only when two confident scans agree, and the dot
  does not move for changes under 0.5 m. **Test it:** stand 60 s holding the phone: the dot should stay within 0.5 m.
- Routes are string-pulled after routing: the drawn line, the turn instructions and the distance left follow straight
  wall-free lines (0.5 m from walls) instead of zigzagging between door nodes on both corridor walls. Link ends, the
  start and the destination are kept, and step-free routes never cut across a path with steps.
- Arrival: on the destination floor, within 3 m of it (up to 5 m when the cloud is wide) or with ≤ 3 m of route left,
  for 2 fresh updates or 2 s, guidance stops, the pin turns mint and "You've arrived at …" offers Done or "Navigate
  somewhere else" (auto-ends after 30 s; logged as ARRIVED_DESTINATION). **Test it:** walk to a place and check it ends.
- A partly recorded spot resumes its own session (its scans are kept). A spot with only partial or failed recordings
  can be removed in Map setup.
- *Record Wi-Fi* shows "C-F3: 5/5 spots recorded (+2 optional)" and a building summary, so you can see when the whole
  block is done. Only required spots count; recorded landings and anchors show as optional.
- *Record Wi-Fi* saves new or moved spots on the way in, but not outline, wall or path edits: save those in Map setup
  first.

### Building presence (always on for real sessions)

Live locate tracks you only once it has decided you are in the building. A scan looks like the building when at least
3 networks stronger than -80 dBm are ones the building's Wi-Fi recordings know, they are ≥ 30 % of the strong networks
heard, and the best fingerprint match is within 35 dB. Snapshotted at session start (CONFIG row `presence=…`).

- **Start.** "Checking you're in C block · waiting for its Wi-Fi…" until 2 fresh scans look like the building; then
  tracking starts. 2 scans that do not: "You don't seem to be in C block. TURN can't track you here." with **Retry**
  (checks again from scratch). There is no "I'm here anyway" button.
- **No recordings.** With fewer than 3 recorded networks the banner says "Record Wi-Fi in this building first" and
  real tracking does not start.
- **During navigation.** 3 scans in a row that do not look like the building pause guidance (grey dot, the filter
  frozen); 2 that do resume it automatically and the next confident Wi-Fi match re-fixes the position. A scan that
  heard nothing is ignored. With throttling off this takes about 10–15 s.
- **GPS (optional).** A saved building location and a coarse fix more than 300 m + its accuracy away also switch to
  not-in-the-building; only the building's Wi-Fi brings it back.
- **Testing override.** *Settings → Advanced → Allow tracking outside the building (testing)* (off by default) lets a
  session track anyway; each use is logged ("Presence override (testing)…") in the status, log and recording.
- The floor-change log records PRESENCE_LOST and PRESENCE_RESTORED rows (multi-floor sessions).
- **Test it:** start Live locate at home with C block open: after 2 scans the not-in-C-block banner shows Retry and
  nothing is tracked.

## 1. Before you go (once per building)

1. **Link floors.** In *Tools → Link floors*, every stair and lift you will use should have a link between the floors it
   serves. A lift that serves several floors needs one link per pair of floors. Set the travel time and mark lifts and
   ramps as step-free.
2. **Check links on site.** Stand at each end and confirm the two points really connect, then tap *Mark checked on site*.
   Routes and tracking only use checked links unless *Use unchecked floor links* is on.
3. **Link radius.** About 2 m for stairs, and the size of the car or lobby for lifts. Too small and a real climb is
   rejected; too large and walking past the stairs can start a false change.
4. **Paths and places.** Each floor you will walk needs saved paths, and the destination places need to be connected to
   them, or routes will say why they cannot be found.
5. **Map options.** *Multi-floor tracking* on. *Step-free routes* off, except for the step-free course.
6. **Phones.** Check *Diagnostics* for a barometer. Bring one phone with a barometer and, if you can, one without. Charge
   both and turn on Wi-Fi.

## 2. Recording a course

Do this for every course, one recording per course:

1. Open the start floor and stand at a spot you can find on the map. Face along a corridor, so you know which way the
   phone points on the map.
2. *Diagnostics → Raw sensor recording → Start recording*.
3. Tap **Arrived on… <start floor>** right away. The replay needs this first marker.
4. Start navigation (*Explore → Start navigation*) from your known position, pick the destination and follow the route.
5. Tap the markers **as it happens**. While recording, the navigation card shows a marker strip (scroll it sideways),
   so you do not have to go back to Diagnostics; each tap buzzes and the line under it names what was marked
   ("Marked: Arrived on C-F3"):

   | When | Tap (navigation card / Diagnostics) |
   |---|---|
   | First foot on the stairs | *Stairs ↑* / *Stairs ↓* (*Start stairs up* / *down*) |
   | Lift doors close | *Lift ↑* / *Lift ↓* (*Enter lift up* / *down*) |
   | Off the stairs onto the landing, or lift doors open on the new floor | *Arrived on <that floor>* |
   | Standing and waiting (at a lift, at a checkpoint) | *Standing still* (optional) |

   Tap *Arrived on…* once for each floor you actually get off at. A lift ride with no stop in between needs one
   *Enter lift* and one *Arrived on…*.
6. At the destination, write down whether the route got you there (see §5) and tap *End navigation*.
7. *Stop recording*. Each recording is kept as its own timestamped file in *Diagnostics → Recordings*; *Save…* or
   *Share* it from there, named after the course and phone, e.g. `stairs-gf-f4-pixel.csv`.

If the dot leaves the map ("Off the map here") or you know it is wrong, tap *I'm here* on the navigation card, then tap
where you stand. Turn instructions show only from a fresh position on a confirmed floor; otherwise the banner says
"Finding your position…" and the destination stays selected. *Step-free routes* now also avoid steps on the same floor.

## 3. Courses

| Course | What it measures | Notes |
|---|---|---|
| **GF → F4 by stairs** | Four stair climbs in a row: latency, missed changes | Walk at a normal pace. Tap *Arrived on…* on each landing you pass (F1, F2, F3, F4) |
| **B1 → F3 by lift** | A lift ride of four floors with no stop in between | One *Enter lift up* and one *Arrived on… F3* |
| **Step-free B1 → F3** | Step-free routing | Turn on *Step-free routes*; the route must use the lift only |
| **Corridor, 20 minutes** | False changes | Walk up and down a corridor that passes the stairs at least 6 times, without using them. One *Arrived on…* at the start, nothing else |
| Return trips (optional) | Going down | F4 → GF by stairs, F3 → B1 by lift |

Run each course on both phones if you have them. A phone without a barometer has to rely on dwell cues and Wi-Fi, so
expect it to be slower to change floor.

## 4. After the walk: export

- **Recordings:** the CSV files from *Save recording…* (one per course).
- **Sessions:** *Export & backup → Save complete database JSON*. It holds the positioning sessions and the floor change
  log (`floorTransitionEvents`, export schema 4 and later). *Analysis CSV files → Floor change log* gives the same events as CSV.

Copy them to the computer.

## 5. Replay on the computer

Put the files in `app/src/test/resources/field/`. For each recording, add a JSON file next to it with the same name:

```
app/src/test/resources/field/
  c-block.json                 the complete database JSON (shared by all the walks)
  stairs-gf-f4-pixel.csv       a recording
  stairs-gf-f4-pixel.json      what the replay needs to know about it
  lift-b1-f3-pixel.csv
  lift-b1-f3-pixel.json
```

`stairs-gf-f4-pixel.json`:

```json
{
  "database": "c-block.json",
  "startFloorId": "<the id in the first ARRIVED row of the CSV>",
  "startX": 12.0,
  "startY": 5.0,
  "startHeadingRadians": 0.0
}
```

- `startX`, `startY`: your start in that floor's map metres (the *Live locate* start, also the session's first estimate
  in the database JSON).
- `startHeadingRadians`: the way the phone faced on the map when recording started: `0` = right, `1.5708` = up,
  `3.1416` = left, `-1.5708` = down. Turns after that come from the phone's gyro.
- The floor id is the text after `ARRIVED` in the CSV's first marker row.

Optional keys:

| Key | Default | Meaning |
|---|---|---|
| `trace` | the JSON's own name with `.csv` | Which recording to use. Two JSON files can share one recording |
| `dropBarometer` | `false` | Replay without the pressure rows, to compare a phone without a barometer on the same walk |
| `useUncheckedLinks` | `false` | Also use database links not checked on site, like the app option |
| `strideMetres` | `0.7` | Step length |
| `startStdMetres` | `1.0` | How sure you are of the start position |
| `seeds` | `[11, 23, 37]` | One replay per seed. The particle filter is random, so look at all of them |
| `wifiAnchors` | none | `[{"bssid": "aa:bb:…", "floorId": "…", "x": 0, "y": 0}]`. A strong access point stands for "here, on this floor" (BSSIDs are under *Diagnostics → Visible Wi-Fi access points*). Without anchors, Wi-Fi is ignored |
| `floors`, `links` | none | Write floors (`{"id", "level", "walkable": [[[x, y], …]]}`) and links by hand instead of using `database`, or add to it |
| `elevations` | from `database` | Floor heights in metres, `{"<floorId>": 2.7, …}`, on top of the database's floor heights. Used only when every linked floor has one |
| `thresholds` | none | Threshold overrides as the Diagnostics editor stores them, e.g. `{"vertical.floorHeightMetres": 2.8}`; copy them from the session's CONFIG event to replay with the same values |

Run the replay from the repository root:

```
./gradlew.bat testDebugUnitTest --tests "com.turn.fieldtest.core.replay.FieldReplayTest"
```

The report is written to `app/build/reports/field-replay/report.txt`, with one line per recording and seed. With no
recordings in the folder, the test is skipped. The folder is not ignored by git: commit recordings only if you want
them in the repository.

**Limits of the replay.** It reproduces floor tracking (barometer, dwell cues, links, floor decision), not the full
live position: heading comes from the gyro alone, the phone is assumed upright, and Wi-Fi is used only through
`wifiAnchors`, not the fingerprint database. Use the live session and its export for horizontal accuracy.

## 6. What to look at

| Metric | Where | Target |
|---|---|---|
| Floor accuracy | Report `accuracy`: share of time on the right floor, not counting time on the stairs or in the lift | ≥ 0.95 |
| Transition latency | Report `latencies s`: from *Arrived on…* to the app showing that floor | ≤ 6 s each (with a barometer) |
| False changes | Report `false changes (/h)`, and the corridor course in particular | 0 |
| Reverts and missed changes | Report `reverts`, `missed` | 0 |
| Route success | Your notes: did the route reach the destination, did the banner name the right link, did the next floor's leg take over after the ride | Every course |
| Barometer versus none | The same course on both phones, or `dropBarometer` on one recording | Without a barometer: the right floor within about 3 fresh Wi-Fi scans after arrival |

When a result misses a target, the database JSON's floor change log shows why. A VERTICAL_EVENT with no APPLIED
means the climb happened away from a link (check the link position and radius). REJECTED followed by PENDING_EXPIRED
means the height was never explained. WIFI_CROSS_FLOOR_VETOED means Wi-Fi pointed at another floor while the barometer
was flat.

## 7. Home testing (two-storey house)

A house is a good first test: storeys are low (about 2.6-2.8 m), each floor is mapped in its own Walk Mapper session,
and furniture hides many corners. Set it up in this order.

1. **Map each floor with the Walk Mapper** (WALK_MAPPER.md). Where a wardrobe, sofa or bed hides a corner, either aim
   at the wall or ceiling straight above the corner (it is projected down to the floor; corner tools only, wall and door endpoints keep the 2.5 m limit), or use **Hidden corner (two
   walls)**: tap two or more visible points along each of the two walls, then *Place corner*. Both kinds are flagged in
   the quality report; check them with a tape. Save each floor into the same building (level 0 and level 1).
2. **Set the storey height.** *Tools → Link floors → Floor heights*: measure floor to floor (e.g. count the steps and
   multiply by the riser height, or tape the stairwell), type it into *Storey height*, tap *Fill all floors* and *Save
   heights*. Stairs and lift rides are then judged against your real storey, so a 2.7 m climb is one floor (the standard
   3.5 m storey reads it as 0.77 of a floor and a barometer that under-reads can miss it). The live status line ends with
   "floor heights set" when a session uses them. *Clear heights* goes back to the standard storey.
3. **Align the floors at the stairs.** *Link floors → Align two floors*: on the ground floor tap two spots you can also
   find upstairs (the two corners of the stairwell opening, or the bottom and top newel posts in plan), then the same two
   spots, in the same order, on the upper floor. The screen shows the turn and shift between the two maps, the residual
   (aim for under 0.2 m) and a warning if the two distances differ by more than 5 % (one floor's scale is off, or the
   picks are not the same spots). *Save alignment*.
4. **Link the stairs.** *New link*, tap the foot of the stairs on the ground floor, then use *Place To directly
   above/below From* and move the point to the top landing if needed. Each link card then says how far apart its ends
   are in plan: under 1 m for a lift, a few metres for a straight flight. Mark the link checked on site.
5. **Thresholds (optional).** *Diagnostics → Floor detection thresholds* shows every floor-detection value with its
   default and allowed range. A change is used from the next *Live locate* start (a running session keeps its values) and
   is written into that session's CONFIG floor event, so a recording always says which thresholds it ran with. *Reset to
   defaults* removes every override. Change one value at a time and replay the same recording with `thresholds` to
   compare.
6. **Courses.** Record stairs up, stand 10 s, stairs down, and a 5 minute walk around the ground floor past the foot of
   the stairs (false changes), with the markers as in §2. Targets are those of §6.
