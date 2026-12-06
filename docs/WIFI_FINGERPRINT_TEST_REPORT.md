# Wi-Fi fingerprinting field test: context for the report

Building: C block, FAST Islamabad (floor plans B1–F5 imported from the bundled mapper packages).
Floors surveyed: 3rd and 4th floor. Phone: the tester's Android phone, which has **no barometer**
(Diagnostics: "barometer unavailable"). That makes Wi-Fi the main way the app detects a floor change.

## 1. Method

### Building the radio map (offline survey)
- **Survey points**: reference spots placed on the walkable corridor graph of each floor.
  - First round: 5 spots per floor (the "quick floor survey").
  - After the first test, the suggestion was raised to **15 spots per floor**. New spots are only added to make
    up the total; spots already recorded are never moved or deleted. Suggested spots are centred in the
    corridor, at least 6 m apart, with spots near the stairs and the lift.
- **Scans per spot**: 4 Wi-Fi scans per spot. The phone is turned a quarter turn between scans so the body
  blocks different directions. 8 scans per spot were considered after Wi-Fi scan throttling was turned off in
  Developer options; the tester used 4 per spot on the 15-spot floors.
- **Scan pacing**: Android limits foreground apps to 4 scans per 2 minutes. The app uses that budget,
  scanning every ~6–8 s, and every ~5 s when throttling is off in Developer options.
- **What is stored per scan**: each access point's BSSID with its signal strength (RSSI, dBm), the spot's
  position (x, y in metres) and the floor. No router locations are used; the floor plans don't show them.

### Matching (online positioning)
- **Signal distance** between a live scan and a stored fingerprint: the root-mean-square difference in RSSI
  over the union of access points both have seen. An access point missing from one side counts as
  −100 dBm. So **signal strength is used, not just which access points are visible**. This matters
  because both floors hear mostly the same access points; the floors differ in how strong each one is.
- **Weighted k-nearest neighbours, k = 4**: the 4 closest fingerprints in signal space, keeping only
  matches within 3 dB or 50 % of the best one, weighted by 1/distance.
- **Floor**: the floor with the largest total neighbour weight wins. That share is the *floor agreement*.
- **Position**: weighted average of the winning floor's neighbour positions.
- **Spread**: weighted RMS distance (m) of those neighbours from the estimated position.
- **Confidence** = (0.55·e^(−d/18) + 0.20·e^(−spread/8) + 0.25·floorAgreement) × freshness, where d is the
  weighted signal distance (dB). It is capped at 0.35 when the result is ambiguous (spread > 6 m and no
  neighbour holds ≥ 60 % of the weight).
- **Uncertainty radius (m)** = (1 + 1.5·spread + d/5 + 8·(1 − floorAgreement)) / freshness. Freshness is
  1.0 for a fresh scan, 0.55 for a cached one and 0.25 for a stale one.
- These constants were tuned by hand, not fitted to data. That is a limitation worth stating.

### Fusion with motion (live navigation)
- Pedestrian dead reckoning (steps + heading) drives a particle filter. Wi-Fi fixes correct it.
- **Floor change without a barometer**:
  - 2 Wi-Fi scans in a row agreeing on the new floor; or
  - 1 strong scan (confidence ≥ 0.6–0.7) while the app is in a floor-change hold, near a stair/lift link,
    or on a route that changes floors; or
  - the stairs prompt ("Have you changed floors?") after dwelling at the stairs; or
  - manual "I'm on <floor>".
- While a floor change is likely, the blue dot pauses (floor-change hold) so it doesn't keep walking on the
  old floor's map.
- A purple dot shows where Wi-Fi alone places the user, so Wi-Fi and the fused position can be compared
  live.

## 2. Test runs and findings

### Run 1: 5 spots per floor, 3rd and 4th floor
All spots showed as recorded. Problems observed:
- Weak position accuracy, and Wi-Fi relocalisation was unreliable. Scans were ambiguous because both floors
  hear largely the same access points.
- No floor change was detected; the barometer route doesn't exist on this phone.
- The map was shown mirrored (laterally inverted).

Analysis and fixes:
- 5 spots per floor are enough to tell the floors apart only roughly. They are not enough for position within
  a floor (expect 5–10 m error). Raised to 15 spots per floor.
- Floor switch bug: when the estimate was already on the target floor, the Wi-Fi floor switch silently gave
  up. Fixed.
- Floor-change hold, stairs prompt and the 1-strong-scan rule were added for the no-barometer case.
- Mirroring: the mirror setting was reverted to off, because it swapped up and down with a sideways start.
  Compass map direction is now calibrated per building.
- A Wi-Fi self-test and the purple Wi-Fi dot were added for checking the matcher in the field.

### Run 2: 15 spots per floor, 4 scans per spot
- **Multi-floor change worked.**
- The purple Wi-Fi dot was in the correct place, but it did not pull the blue dot back. Fixed: Wi-Fi
  now corrects the fused position (heading self-correction and Wi-Fi pull).
- The blue dot's heading was sometimes wrong while walking, so the dot drifted the wrong way. Fixed with
  heading self-correction.
- Floor confirmation took ~16 s, limited by scan rate. Made faster.
- Presence: at home the app said "not in the building", but an override still let navigation start. Changed
  to a firm decision that blocks navigation when the user isn't in the building.
- The dot drifted while standing still. Fixed with a stationary hold (motion gate).

## 3. Limitations to state in the report
- One phone model, one building, two floors. No ground-truth position logging, so no quantitative error
  figures (mean/percentile error in metres) were measured. Results are the tester's observations.
- The fingerprints are a snapshot: if access points are moved or replaced, the affected areas must be
  surveyed again.
- No access-point locations or Wi-Fi RTT (round-trip time) ranging were used.
- Confidence and uncertainty constants are heuristic.
- 4 scans per spot is a working minimum. More scans per spot, and more spots, reduce noise.

## 4. Suggested next step for quantitative results
Walk a fixed route with markers at known positions, with raw recording on. Then compare the logged Wi-Fi /
fused positions with the marker positions to report mean and 90th-percentile error, and the floor-detection
delay.
