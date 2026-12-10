# TURN Android: code notes for the presentation

A cheat sheet for answering "where is this in the code?" during the FYP-1 evaluation.

- All paths are under `app/src/main/java/com/turn/fieldtest/` unless they start with `app/`.
- Line numbers are as of commit 59e078e (10 Dec 2026). They move as the code changes, so search for the function name if one is off.

## The big picture (one sentence each)

1. **Steps (PDR):** every detected step moves you about 0.75 m in the direction the phone is facing.
2. **Particle filter:** 600 guesses of where you are. Steps move them, walls kill them and Wi-Fi reweights them.
3. **Wi-Fi fingerprinting:** a fresh scan is compared with surveyed spots using weighted k-nearest-neighbours (k = 4).
4. **Floors:** guesses only change floor through a stair or lift link. The floor shown switches when one floor holds at least 75% of the weight.
5. **Routing:** A* over the path graph on each floor, joined by stair and lift links.

## Folder map

| Folder | What lives there |
|---|---|
| `core/` | All the algorithms: pure Kotlin with no Android code, unit-tested on the JVM |
| `ui/` | Screens (Jetpack Compose) and `TurnRuntimeViewModel.kt`, which wires sensors, Wi-Fi and the filter together |
| `platform/` | Android sensors, Wi-Fi scanner, BLE, permissions, storage |
| `data/` | Room database, map import, export |
| `mapper/` | AR Walk Mapper (ARCore) |

## 1. Steps and heading (PDR)

| What | Where |
|---|---|
| Step detection and rejecting false steps | `core/Pdr.kt`: `StepProcessor.process` (line 77) |
| Stride length (0.75 m base, calibrated per session) | `core/Pdr.kt`: `StrideModel` (line 126) |
| Raw dead-reckoning track | `core/Pdr.kt`: `PdrTracker` (line 173) |
| Heading from the gyroscope ("game rotation vector", **no compass**) | `platform/sensors/SensorSource.kt`: `selectedHeadingSource` (line 231) |
| Heading turned into a map direction | `ui/TurnRuntimeViewModel.kt` (around line 3936), `core/MapHeading.kt` |
| Compass used **only** for the starting direction, and only when its field looks steady | `core/HeadingCorrection.kt`: `CompassFusionGate` (line 53); `ui/TurnRuntimeViewModel.kt` around line 1994 |
| Standing-still detection (stops drift) | `core/MotionGate.kt`: `MotionGate.stationary` (line 73) |
| "Heading paused" fix: only the newest heading reading is queued | `platform/sensors/SensorEventQueue.kt` |

**Answer:** "Heading comes from the gyroscope, so magnetic steel in the building doesn't affect it. The compass only sets the starting direction."

## 2. Particle filter

All in `core/ParticleFilter.kt`.

| What | Where | Key numbers |
|---|---|---|
| Settings | `ParticleFilterConfig` (line 45); live settings in `ParticleFilterConfig.live` (line 136) | 600 particles (`ui/TurnAppState.kt` line 447) |
| Start the cloud | `initialize` (line 304) | spread 1.25 m |
| Move on each step, kill wall crossings | `predictStep` (line 318) | movement noise 0.08 m, heading noise 4° |
| Wi-Fi correction | `correctWithWifi` (line 409) | spatial sigma 3 m; 10–30% of particles re-drawn near a confident fix |
| Magnetic correction (optional) | `correctWithMagnetic` (line 553) | |
| **Effective sample size** = 1 / Σw² | `effectiveParticleCount` (line 729) | |
| **Resample when it falls below 55%** | lines 509, 542, 581 | `resampleEffectiveSizeRatio = 0.55` |
| Resample per floor (keeps each floor's share) | `floorStratifiedResample` (line 1125) | |
| **Floor vote** = sum of weights per floor | `floorVotes` (line 768) | |
| Move particles through a stair or lift link | `applyVerticalEvidence` (line 811), `moveThroughNearestLink` (line 990) | |
| Position and confidence shown on screen | `summary` (line 742) | |

**Answers:**
- "Why the squared sum? The weights always add up to 1, so a plain sum says nothing. 1/Σw² gives how many particles are really contributing."
- "Resampling copies strong guesses and drops weak ones. It is done per floor so a floor isn't lost by accident."

## 3. Wi-Fi fingerprinting

| What | Where | Key numbers |
|---|---|---|
| Scanning, freshness, throttling | `platform/wifi/WifiScanner.kt` | every 3.5 s while navigating with throttling off; scans older than 15 s ignored |
| Averaging the scans at a spot into a fingerprint | `core/WifiPositioning.kt`: `WifiFingerprintAggregator.aggregate` (line 62) | 4 scans per spot (C block) |
| **Weighted k-NN matcher** | `core/WifiPositioning.kt`: `WeightedKnnWifiMatcher.match` (line 316) | k = 4, missing AP = −100 dBm, "unlike the database" above 35 dB |
| Matcher settings | `WifiMatcherConfig` (line 184) | spots under 6 m apart count as ambiguous |
| What a scan does (full fix, reweight only, or skipped) | `ui/TurnRuntimeViewModel.kt` around lines 2850–2960 | |
| Purple "Wi-Fi" marker | `ui/screens/NavigationMap.kt` (around line 606) | fades over 20 s |
| Wi-Fi self-test (do the spots look alike?) | `core/WifiSelfTest.kt` | |
| Quick survey: 5 well-spread spots per floor | `core/QuickSurveyPlanner.kt` | |
| Inside or outside the building | `core/BuildingPresence.kt` | |

**Answer:** "Each spot stores the average signal strength per access point. A live scan is compared by distance in dB, the 4 closest spots are averaged with weights of 1/distance, and that pulls the particles."

## 4. Floor changes

| What | Where | Key numbers |
|---|---|---|
| Coordinator (barometer, step cues, lift motion, Wi-Fi) | `core/FloorTracking.kt`: `FloorTrackingCoordinator` (line 71) | |
| **Shown floor switches (hysteresis)** | `core/FloorDecision.kt`: `update` (line 91) | **≥ 0.75 vote, 3 updates in a row, ≥ 2 s**; hard switch below 0.02; "uncertain" below 0.6 |
| Those settings | `core/FloorDetectionConfig.kt`: `DecisionConfig` (line 244) | |
| Wi-Fi floor switch (no barometer) | `core/FloorTracking.kt`: `onWifiFloorEvidence` (line 575), logic at lines 590–640 | 2 agreeing scans, **or** 1 scan ≥ 60% after a cue, **or** ≥ 70% during a hold; at least 15 s apart |
| Wi-Fi constants | `core/FloorTracking.kt` lines 838–852 | `WIFI_SWITCH_SCANS = 2`, `WIFI_HINT_SHARE = 0.6`, `WIFI_HOLD_SHARE = 0.7`, `WIFI_LEAN_SHARE = 0.5` |
| Barometer | `core/Barometer.kt`, `core/VerticalMotion.kt` | C block storey 3.81 m ± 0.15 m (25 steps × 6 in) |
| Floor heights with uncertainty (Gaussian) | `core/FloorElevations.kt`: `gaussianCandidates` (line 103) | |
| Lift ride from the accelerometer | `core/LiftMotionDetector.kt` (line 54) | |
| "Changing floor" hold and prompt | `core/FloorChangeHold.kt` (line 29) | |
| Switch each source on or off | `core/FloorSources.kt`; the "Floor detection sources" card | |
| Where the shown floor is updated (every step, every Wi-Fi scan, barometer or lift events, every 1 s) | `ui/TurnRuntimeViewModel.kt`: `coordinator.decide` (line 3408) | |

**Answer:** "Particles only change floor through a stair or lift link. The floor shown switches once at least 75% of the weight is on the new floor for 3 updates and 2 seconds. Without a barometer, Wi-Fi confirms it."

## 5. Buildings, floors and links

| What | Where |
|---|---|
| Floor levels and links (portals) | `core/FloorTopology.kt`: `FloorTopology` (line 36) |
| C block auto-links: 12 stair and 21 lift links | `core/CBlockLinks.kt`: `CBlockLinks.plan` (line 101); landings in `app/src/main/assets/mapper/C-links.json` |
| Link rules and checks | `core/FloorConnectors.kt`; `data/repository/ConnectorRepository.kt` |
| Importing TURN-Mapper maps (VenuePackage v1) | `data/repository/MapperImporter.kt`; `ui/TurnRuntimeViewModel.kt`: `importMapperPackage` (line 934) |
| Map checks | `core/MapValidation.kt` |
| Local database (Room) | `data/local/TurnDatabase.kt`, `data/local/Entities.kt` |

## 6. Routing and guidance

| What | Where |
|---|---|
| A* on one floor (no snapping the dot to the path) | `core/Navigation.kt`: `NavigationGraph.route` (line 29) |
| Multi-floor route (walk, then stairs or lift, then walk) | `core/MultiFloorRouting.kt`: `route` (line 76) |
| Smoothing the drawn route | `core/RouteSmoothing.kt` |
| Turn banner ("In 12 m turn left") | `ui/NavigationUx.kt` |
| Arrival (inside the destination room, or within 3 m along the route, on a fix under 5 s old; ends by itself after 30 s) | `core/ArrivalDetector.kt` (line 17); `ui/Arrival.kt` |

## 7. AR Walk Mapper

| What | Where |
|---|---|
| Screen and flow | `mapper/WalkMapperActivity.kt`, `mapper/ui/GuidedMapperScreen.kt` |
| ARCore camera and surface hits | `mapper/ar/ArScanView.kt`, `mapper/ar/ArSurfaceHits.kt` |
| Room outlines, corners, joining rooms | `mapper/core/ScanGeometry.kt`, `mapper/core/PlanTidy.kt`, `mapper/core/HiddenCorners.kt` |

## 8. Testing and evaluation

| What | Where |
|---|---|
| Unit tests (594, JVM) | `app/src/test/` (for example `core/ParticleFilterTest.kt`, `core/FloorDecisionTest.kt`) |
| On-device tests (144) | `app/src/androidTest/` |
| Raw sensor recording, for replaying walks | `platform/sensors/RawSensorRecorder.kt` |
| Floor-change evaluation from logs | `core/FloorTrackEvaluator.kt`, `core/FieldEvaluation.kt` |
| CI build and APK | GitHub Actions "Android verification"; the APK goes to the `latest-debug` release |
| Field test protocol | `docs/FIELD_TEST_PROTOCOL.md` |

## Fixes from the C block walk (10 Dec)

- **"Heading paused":** heading readings queued faster than the busy main thread could handle them on the large C block plans, so the heading being handled fell more than 2 s behind. The queue now keeps only the newest heading reading (`platform/sensors/SensorEventQueue.kt`).
- **Purple Wi-Fi marker missing:** it had been made debug-only. It now follows the "Wi-Fi estimate" setting again (`ui/screens/NavigationMap.kt`). Wi-Fi corrections were running all along.
