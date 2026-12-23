# TURN — progress and handoff

Read this first in a new session. It says where the work stands, how to work in this repo, and what not to break.
Last updated: 2026-12-23. App code is at `ecd811b`; later commits are documentation only.

## 1. What TURN is

TURN is an offline-first Android indoor-navigation research prototype (Kotlin, Jetpack Compose, Room). It is used for a final-year project in a university building (blocks A, B and C).

The positioning pipeline is: known start, "Set my position" or a Wi-Fi fix → step-based dead reckoning (PDR) → particle filter with wall and walkable constraints → Wi-Fi fingerprint correction (weighted k-NN) → fused blue dot.

Other parts:
- **Multi-floor:** a floor-tracking coordinator uses the barometer, lift motion, a stairs dwell cue, Wi-Fi and manual "I'm on floor X".
- **Routing:** A* on each floor, plus a cross-floor router over stairs and lift links.
- **Research tools:** Wi-Fi surveys, magnetic walks, raw sensor recording and replay, true-position marks with error, session zips, JSON/CSV export and backup restore.
- **Walk Mapper:** builds floors with ARCore or measured drawing.

- **App ID:** `com.turn.fieldtest`. minSdk 26, targetSdk 35.
- **Room schema:** v10. Migrations are additive, 1→10, tested by `ChainedMigrationTest` (in `androidTest`).
- **Bundled floors:** `app/src/main/assets/mapper/`, 14 floors (A-GF…A-F3, B-GF…B-F2, C-B1…C-F5) plus `C-links.json`. All 14 pass `MapperPackage.parse` (test: `MapperPackageValidationTest.everyBundledFloorLoads`).

## 2. Current state (2026-12-22)

- `main` = `ecd811b`, pushed. Both CI workflows are green.
- **Unit tests:** 724 pass, 1 skipped. Lint is clean.
- **APK:** the rolling GitHub release `latest-debug` holds the APK built from `ecd811b` (2026-12-22 04:47 UTC). The QR code (`install-qr.png`, untracked) points at it. The repo is private, so the phone needs a GitHub sign-in to download.
- **In flight:** nothing.
- **Today:** the user is field testing in the university.

### Recent commits (newest first)

- **`ecd811b` — pre-field-test sweep, 13 fixes:**
  - TURN's own pickers, share sheets and settings pages no longer end a walk or recording. See `MainActivity.openOwnScreen` and `TurnRuntimeViewModel.onLeftForOwnScreen`: there is a 3-minute grace, then the normal `onBackground` stop.
  - "Set my position" and "I'm on floor" now start the raw step tracker (`startRawPdr`), so the dot moves.
  - Standing still keeps the estimate fresh (`keepStandingEstimateFresh`, using `MotionGate.stationary`), so there is no false "Signal lost" after 20 s.
  - The building-presence check judges by BSSIDs alone when the session floors have no fingerprints.
  - `FloorTracking.correctWithWifi` keeps floor weights on a Wi-Fi VETO, so the floor just left can't pull the floor back.
  - Refused true-position marks now say "Capture rejected: …".
  - A refused "Set my position" tap asks again and says why (`pickingHereNotice`).
  - Map taps mid-navigation no longer swap the destination.
  - Back on the Buildings tab during a walk returns to Explore.
  - The tracked-floor route is hidden while another floor is only being viewed.
  - The manual start is cleared when a walk ends.
  - A survey snapshot counts as fresh only if at least 50% of its APs were refreshed.
  - CSV export catches OutOfMemoryError.
- **`0f5b8a7` — routing near "loose" nodes** (map nodes no walkable edge touches):
  - `NavigationGraph.route` skips loose non-target nodes (`nodesOnWalkablePaths`).
  - `MultiFloorRouter.attach` returns `Joins(path, loose)`.
  - C-GF gained edge `e29`, linking the lift landing to the corridor.
- **`a1d6b41`:** all 14 bundled floors load. Three map files were fixed, plus a `MetricGeometry.intersection` bug where a zero-length segment touched a distant collinear wall.
- **`f71435e`, `3d1ecba`, `8588de4` — backup restore:** pick a file, check it, show a summary, then merge. It never deletes. It runs a clash pre-check over 13 secondary unique indexes, and export and restore lock each other out.
- **Sweep 2 (batches E–H):** runtime races, replay, arrival, the recorder, session metadata (v10), session zip, the tester tools switch, full-screen prompts, plain Wi-Fi cards and accessibility. The plan is in `C:/Users/sofia/.claude/plans/mutable-swimming-brooks.md`.

## 3. How to work in this repo

- **Branching:** commit directly on `main` and push every commit (`git push origin main`). No feature branches or PRs unless asked. See `AGENTS.md`.
- **Commit trailer:** `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- **Never stage or commit:**
  - `.claude/`, `install-qr.png`, `previews/`, `screenshots-premium/`, `local.properties`, `build/`;
  - `docs/CODEX_FINAL_REPORT_BRIEF.md`, `docs/CODEX_REPORT_FIXES.md`, `docs/FYP1_REPORT_REVIEW_SF.md` (private report material).
- **Do not edit:** `mapper/ar/ArScanView.kt` and `CaptureGuard.kt` (the Codex-owned AR area).
- **Local build:** uses JDK 17 from the repo's `.tooling` folder. It takes about 10–30 minutes, so run it in the background and wait for the notification.
  ```bash
  export JAVA_HOME="$PWD/.tooling/jdk17/jdk-17.0.20.1+1"
  ./gradlew :app:testDebugUnitTest :app:lintDebug --console=plain
  ```
  Results are in `app/build/test-results/testDebugUnitTest/*.xml`. Python is not installed; use node or bash for scripts.
- **CI, on every push to main.** Always check BOTH workflows' conclusions:
  - "Android verification" (`android.yml`): unit tests, lint, debug APK, then the `latest-debug` release update.
  - "On-phone tests (emulator)" (`connected-tests.yml`): API 34 connected tests. These are blocking (red on failure).
  - To check:
    ```bash
    gh run list --commit <sha>
    gh release view latest-debug --json targetCommitish,assets
    ```
- **Local emulator:** AVD `HCI_LearnQuran`. Set `ANDROID_HOME` and `ANDROID_SDK_ROOT` to `C:/Users/sofia/AppData/Local/Android/Sdk`, because the `.tooling` SDK lacks the system image.
- **Credits:** the user wants minimal token and credit use.
  - Read only the line ranges you need.
  - Wait on background tasks through notifications; don't poll.
  - Keep agent fan-out lean (one builder plus 1–2 reviewers).
  - Use the Workflow tool only when the user opts in ("ultracode" or an explicit request).
- **Communication:** the user wants plain, simple explanations without jargon.

## 4. Code map

All paths are under `app/src/main/java/com/turn/fieldtest/`.

| Area | Where |
|---|---|
| Activity, pickers, lifecycle | `MainActivity.kt` (`onStart`/`onStop` → VM `onForeground`/`onBackground`/`onLeftForOwnScreen`) |
| Runtime brain (≈4900 lines) | `ui/TurnRuntimeViewModel.kt`: live sessions, Wi-Fi and sensor handling, routing glue, surveys, recording, export. Shared state is guarded by `eventMutex`. |
| UI state | `ui/TurnAppState.kt` |
| Screens | `ui/CanvasAppShell.kt` (tabs Explore · Buildings · Tools, Back handling), `ui/screens/CanvasNavigationScreen.kt`, `FullscreenNavigationScreen.kt`, `NavigationMap.kt`, `LiveBanners.kt`, `HealthCard.kt`, `RealDataExportScreen.kt` |
| Positioning | `core/ParticleFilter.kt`, `Pdr.kt`, `WifiPositioning.kt`, `MotionGate.kt`, `HeadingCorrection.kt`, `LiveTrackingPolicies.kt`, `BuildingPresence.kt` |
| Floors | `core/FloorTracking.kt` (coordinator, cross-floor Wi-Fi ALLOW/DEFER/VETO), `Barometer.kt`, `VerticalMotion.kt`, `LiftMotionDetector.kt`, `FloorDecision.kt`, `FloorChangeHold.kt`, `FloorTopology.kt`, `FloorDetectionConfig.kt` |
| Routing | `core/Navigation.kt` (NavigationGraph, A*), `core/MultiFloorRouting.kt`, `core/CBlockLinks.kt`, `core/Geometry.kt` |
| Arrival | `core/ArrivalDetector.kt`, `ui/Arrival.kt` |
| Platform | `platform/sensors/SensorSource.kt`, `RawSensorRecorder.kt`, `platform/wifi/WifiScanner.kt` (Android limits apps to 4 Wi-Fi scans per 2 minutes) |
| Data | `data/local/` (Entities, Daos, migrations, schema v10), `data/repository/`, `data/survey/WifiSurveyCapture.kt`, backup/restore (`data/export/BackupDao.kt` with `RoomBackupRepository`, `data/export/RestoreChecks.kt`, `RestorePlan.kt`, `platform/storage/SafTransferService.kt`) |
| Mapper | `mapper/` (Walk Mapper, guided AR; AR files are off-limits, see §3) |

## 5. Facts and invariants worth knowing

- **The user's test phone has NO barometer.** Floors change by Wi-Fi (2 agreeing scans), the stairs cue plus Wi-Fi, or manual "I'm on". The C-block floors are mirrored left/right; the mirror switch is in map options.
- **Imported floors never refresh.** A phone that imported a bundled floor earlier keeps the old copy, so after a map-data fix the floor must be re-imported. C-GF must be re-imported for the `e29` lift path.
- **Going home or locking the phone ends the walk and the recording, by design.** There is no foreground service. Only TURN's own pickers, share sheets and settings pages get the 3-minute grace.
- **Presence check:** tracking is blocked until Wi-Fi confirms you are in the building. Settings → Advanced has "track outside building" as a testing override.
- **Session zip:** it holds only the last walk (`lastLiveSessionId` is in memory). For a full day, use the JSON/CSV database export.
- **Room `@Upsert`** silently drops rows that clash on a *secondary* unique index. That is why restore pre-checks for clashes.
- **Routing design rule:** when changing attachment logic, keep the old exact winner and add the new path join. Three review rounds showed that approximate patches cause step-free and cross-floor regressions.

## 5a. Maps from Supabase (status 2026-12-23)

- **Partner guide:** `docs/MAP_GUIDE_FOR_MAPPER.md` lists our map changes, the open map problems, the file rules and the publishing layout. It replaces `docs/MAP_HOSTING_FIREBASE.md`.
- **Built (pilot, `6e07a5d`):** `data/repository/SupabaseMaps.kt` signs in with email and password, reads `maps/manifest.json` from the private `turn-maps` bucket, checks size and SHA-256, and installs C-block floors the phone lacks (`CBlockDownloadInstaller`).
- **Not built:** updating an installed floor, automatic checks, a remembered sign-in, A and B blocks. `frameChanged` is read but ignored.
- **Blocker:** on 2026-12-23 the project address in `SupabaseMaps.kt` did not resolve (non-existent domain). The project may be paused, deleted or replaced. Get the current URL and publishable key first.
- **Updating a floor must keep its floor ID,** or its Wi-Fi spots are lost: `MapperImporter` makes new IDs on every import. If the scale or origin changed, the Wi-Fi spots must be recorded again.
- **Links:** `linkDownloadedCBlock` only links floors identical to the bundled files, because `C-links.json` holds positions in those maps. Edited maps need links built from their own stair and lift anchors.
- **To confirm on site:** B-F1 holds B-2xx rooms and B-F2 holds B-1xx, so their levels look swapped. C-F1 looks 15 to 17% too small.

## 6. Gotchas learned the hard way

- `listFiles()` order differs on Linux CI, so never use `.first()` on a directory listing in tests.
- On the API 34 emulator, a uiAutomation Back press does not close a `ModalBottomSheet`; tap the scrim instead.
- In `NavigationMap`, don't capture `::localFun` in `rememberUpdatedState`; it goes stale.
- A green on-phone run alone is not enough: "Android verification" can still fail, and then no APK is published.

## 7. Known limitations (not fixed, tell testers)

- Backups don't include floor-plan images. Restoring on another phone shows "Floor-plan image unavailable"; walls, routing and fingerprints do restore.
- Phones without a barometer: walking past open stairs can pause the dot for about 8 s and ask "Did you change floors?".
- Keep the particle count at the default 600. The cluster summary is O(n²), so 5000 lags.
- A one-way edge whose end node has no way out can still be a dead-end attachment. No bundled floor has one-way edges.
- Floor tracking: a barometer event with two floor-count candidates and no particle in a link is rejected. Not changed, because it is risky.

## 8. Still needs a real phone

- Everything in `ecd811b`, in particular:
  - share or save mid-walk;
  - "Set my position" before a Wi-Fi fix, then walking;
  - standing still for over 20 s;
  - marking a true position right after the stairs.
- Back up, clear app data, restore, and check that floors and Wi-Fi spots come back.
- Burst scans and pacing, permission flows, stairs without a barometer, the off-map hold, and the marker strip at 360 dp with 1.5× font.

## 9. Possible next steps

- Fix whatever today's field test turns up. Recordings and session zips can be replayed via Diagnostics → Replay.
- Optional: include floor-plan images in backups, and give the session zip all walks of the day.
- Deferred on purpose (risky before field tests):
  - toolchain upgrade (AGP, Kotlin, Compose, Room);
  - a non-debug "field" build;
  - stronger Wi-Fi weighting, which should be tried on recorded walks with Replay first.
- **Final report:** it must NOT mention Supabase or AR. The brief is `docs/CODEX_FINAL_REPORT_BRIEF.md`, which is private and never committed.
