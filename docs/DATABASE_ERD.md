# TURN database ERD

Room (SQLite) database on the phone, schema version 9, 30 tables.
Generated from `app/schemas/com.turn.fieldtest.data.local.TurnDatabase/9.json`; field meanings are in `DATA_DICTIONARY.md`.
GitHub draws the Mermaid diagrams below. To export a picture, paste a diagram into https://mermaid.live.

## 1. Overview (for slides)

Only the tables and how they connect. Each line reads "one ... has many ...".

```mermaid
erDiagram
  venues ||--o{ floors : "has"
  floors ||--o{ wall_segments : "has"
  floors ||--o{ walkable_regions : "has"
  floors ||--o{ points_of_interest : "has rooms/places"
  floors ||--o{ reference_points : "has survey spots"
  floors ||--o{ qr_anchors : "has"
  floors ||--o{ navigation_nodes : "has"
  navigation_nodes ||--o{ navigation_edges : "joined by"
  floors ||--o{ vertical_transitions : "stair/lift link (from, to)"
  reference_points ||--o{ survey_sessions : "surveyed in"
  survey_sessions ||--o{ wifi_scan_snapshots : "takes"
  wifi_scan_snapshots ||--o{ wifi_observations : "contains"
  reference_points ||--o{ aggregated_wifi_fingerprints : "averaged into"
  venues ||--o{ beacon_definitions : "has"
  beacon_definitions ||--o{ ble_observations : "heard in"
  reference_points ||--o{ aggregated_ble_fingerprints : "averaged into"
  sensor_sessions ||--o{ pdr_events : "records steps"
  sensor_sessions ||--o{ positioning_sessions : "feeds"
  positioning_sessions ||--o{ position_estimates : "produces"
  positioning_sessions ||--o{ correction_events : "logs"
  positioning_sessions ||--o{ floor_transition_events : "logs"
  vertical_transitions ||--o{ floor_transition_events : "used in"
  positioning_sessions ||--o{ test_runs : "evaluated by"
  test_runs ||--o{ test_samples : "has"
  test_checkpoints ||--o{ test_samples : "ground truth for"
  floors ||--o{ magnetic_cells : "has"
  floors ||--o{ magnetic_walks : "has"
  floors ||--o{ walk_scan_drafts : "has"
  floors ||--o{ floor_plan_assets : "has"
```

## 2. Groups

- **Map:** venues, floors, wall_segments, walkable_regions, points_of_interest, reference_points, qr_anchors, navigation_nodes, navigation_edges, vertical_transitions, floor_plan_assets, walk_scan_drafts
- **Wi-Fi and BLE survey:** survey_sessions, wifi_scan_snapshots, wifi_observations, aggregated_wifi_fingerprints, beacon_definitions, ble_observations, aggregated_ble_fingerprints
- **Positioning:** sensor_sessions, pdr_events, positioning_sessions, position_estimates, correction_events, floor_transition_events
- **Testing:** test_runs, test_checkpoints, test_samples
- **Magnetic (optional):** magnetic_cells, magnetic_walks

## 3. Full ERD (every table and column)

PK = primary key, FK = foreign key. Relationship labels are the foreign-key column.

```mermaid
erDiagram
  floors ||--o{ walk_scan_drafts : "floorId"
  floors ||--o{ navigation_nodes : "floorId"
  points_of_interest ||--o{ navigation_nodes : "poiId"
  floors ||--o{ navigation_edges : "floorId"
  navigation_nodes ||--o{ navigation_edges : "fromNodeId"
  navigation_nodes ||--o{ navigation_edges : "toNodeId"
  venues ||--o{ floors : "venueId"
  floors ||--o{ floor_plan_assets : "floorId"
  floors ||--o{ walkable_regions : "floorId"
  floors ||--o{ wall_segments : "floorId"
  floors ||--o{ vertical_transitions : "fromFloorId"
  floors ||--o{ vertical_transitions : "toFloorId"
  floors ||--o{ points_of_interest : "floorId"
  floors ||--o{ reference_points : "floorId"
  floors ||--o{ qr_anchors : "floorId"
  venues ||--o{ survey_sessions : "venueId"
  floors ||--o{ survey_sessions : "floorId"
  reference_points ||--o{ survey_sessions : "referencePointId"
  survey_sessions ||--o{ wifi_scan_snapshots : "surveySessionId"
  wifi_scan_snapshots ||--o{ wifi_observations : "snapshotId"
  survey_sessions ||--o{ wifi_observations : "surveySessionId"
  reference_points ||--o{ wifi_observations : "referencePointId"
  reference_points ||--o{ aggregated_wifi_fingerprints : "referencePointId"
  survey_sessions ||--o{ aggregated_wifi_fingerprints : "surveySessionId"
  sensor_sessions ||--o{ pdr_events : "sensorSessionId"
  venues ||--o{ positioning_sessions : "venueId"
  floors ||--o{ positioning_sessions : "initialFloorId"
  sensor_sessions ||--o{ positioning_sessions : "sensorSessionId"
  positioning_sessions ||--o{ position_estimates : "positioningSessionId"
  floors ||--o{ position_estimates : "floorId"
  positioning_sessions ||--o{ correction_events : "positioningSessionId"
  floors ||--o{ correction_events : "floorId"
  venues ||--o{ test_runs : "venueId"
  positioning_sessions ||--o{ test_runs : "positioningSessionId"
  venues ||--o{ test_checkpoints : "venueId"
  floors ||--o{ test_checkpoints : "floorId"
  test_runs ||--o{ test_samples : "testRunId"
  test_checkpoints ||--o{ test_samples : "checkpointId"
  floors ||--o{ test_samples : "trueFloorId"
  venues ||--o{ beacon_definitions : "venueId"
  floors ||--o{ beacon_definitions : "floorId"
  beacon_definitions ||--o{ ble_observations : "beaconDefinitionId"
  survey_sessions ||--o{ ble_observations : "surveySessionId"
  reference_points ||--o{ aggregated_ble_fingerprints : "referencePointId"
  survey_sessions ||--o{ aggregated_ble_fingerprints : "surveySessionId"
  floors ||--o{ magnetic_cells : "floorId"
  floors ||--o{ magnetic_walks : "floorId"
  positioning_sessions ||--o{ floor_transition_events : "positioningSessionId"
  floors ||--o{ floor_transition_events : "fromFloorId"
  floors ||--o{ floor_transition_events : "toFloorId"
  vertical_transitions ||--o{ floor_transition_events : "linkId"
  walk_scan_drafts {
    text id PK
    text floorId FK
    text documentJson
    text status
    integer updatedAtEpochMillis
  }
  navigation_nodes {
    text id PK
    text floorId FK
    real xMetres
    real yMetres
    text poiId FK
  }
  navigation_edges {
    text id PK
    text floorId FK
    text fromNodeId FK
    text toNodeId FK
    real distanceMetres
    integer walkable
    integer bidirectional
    integer accessible
    text kind
  }
  venues {
    text id PK
    text name
    text notes
    integer createdAtEpochMillis
    integer updatedAtEpochMillis
    real latitude
    real longitude
    real locationRadiusMetres
  }
  floors {
    text id PK
    text venueId FK
    text name
    integer levelNumber
    real widthMetres
    real heightMetres
    real originXMetres
    real originYMetres
    integer imageYAxisPointsDown
    integer createdAtEpochMillis
    integer updatedAtEpochMillis
    text mapperSourceJson
    real elevationMetres
    text frameAlignmentJson
    real elevationSigmaMetres
  }
  floor_plan_assets {
    text id PK
    text floorId FK
    text contentUri
    text mimeType
    integer pixelWidth
    integer pixelHeight
    real calibrationImageX1
    real calibrationImageY1
    real calibrationImageX2
    real calibrationImageY2
    real calibrationDistanceMetres
    real metresPerPixel
    integer importedAtEpochMillis
  }
  walkable_regions {
    text id PK
    text floorId FK
    text name
    text polygonJson
    integer enabled
    integer updatedAtEpochMillis
  }
  wall_segments {
    text id PK
    text floorId FK
    real startXMetres
    real startYMetres
    real endXMetres
    real endYMetres
    text kind
    integer enabled
  }
  vertical_transitions {
    text id PK
    text fromFloorId FK
    text toFloorId FK
    text kind
    real fromXMetres
    real fromYMetres
    real toXMetres
    real toYMetres
    real activationRadiusMetres
    integer bidirectional
    integer enabled
    text label
    real travelTimeSeconds
    integer accessible
    integer verifiedOnSite
  }
  points_of_interest {
    text id PK
    text floorId FK
    text name
    text kind
    real xMetres
    real yMetres
    text notes
  }
  reference_points {
    text id PK
    text floorId FK
    text name
    real xMetres
    real yMetres
    integer isInsideWalkableSpace
    text notes
    integer updatedAtEpochMillis
  }
  qr_anchors {
    text id PK
    text floorId FK
    text anchorId
    real xMetres
    real yMetres
    real initialDirectionDegrees
    integer schemaVersion
    integer enabled
  }
  survey_sessions {
    text id PK
    text venueId FK
    text floorId FK
    text referencePointId FK
    real knownXMetres
    real knownYMetres
    text deviceManufacturer
    text deviceModel
    text androidVersion
    text appVersion
    text researcherNotes
    text orientationLabel
    text crowdConditionLabel
    text dataMode
    integer startedAtEpochMillis
    integer endedAtEpochMillis
    integer targetSnapshotCount
    text completionStatus
  }
  wifi_scan_snapshots {
    text id PK
    text surveySessionId FK
    integer scanSequence
    integer requestedAtEpochMillis
    integer resultsReceivedAtEpochMillis
    integer newestResultAgeMillis
    integer requestAccepted
    integer resultsUpdated
    integer isFresh
    integer isCached
    integer visibleAccessPointCount
    integer throttled
    integer nextPermittedRequestAtEpochMillis
    text failureCode
  }
  wifi_observations {
    text id PK
    text snapshotId FK
    text surveySessionId FK
    text referencePointId FK
    text bssid
    text ssid
    integer rssiDbm
    integer frequencyMhz
    integer channel
    integer scanTimestampMicros
    integer observedAtEpochMillis
    integer isFresh
  }
  aggregated_wifi_fingerprints {
    text id PK
    text referencePointId FK
    text surveySessionId FK
    text bssid
    real medianRssiDbm
    real meanRssiDbm
    real standardDeviationDb
    integer minimumRssiDbm
    integer maximumRssiDbm
    integer observationCount
    integer eligibleFreshSnapshotCount
    integer totalFreshSnapshotCount
    real detectionRate
    integer unstable
    integer excludedFromMatching
    text exclusionReason
    integer calculatedAtEpochMillis
  }
  sensor_sessions {
    text id PK
    text dataMode
    text selectedStepSource
    text selectedHeadingSource
    real initialStrideMetres
    real heightMetres
    real strideScale
    real headingOffsetDegrees
    integer startedAtEpochMillis
    integer endedAtEpochMillis
  }
  pdr_events {
    text id PK
    text sensorSessionId FK
    integer sequence
    text eventType
    text source
    integer timestampEpochMillis
    integer sensorTimestampNanos
    integer stepDelta
    real strideMetres
    real headingRadians
    real deltaHeadingRadians
    real pressureHpa
    text rawValuesJson
    integer accepted
    text rejectionReason
  }
  positioning_sessions {
    text id PK
    text venueId FK
    text initialFloorId FK
    text sensorSessionId FK
    text initializationType
    text dataMode
    integer wifiOnlyEnabled
    integer particleCount
    integer startedAtEpochMillis
    integer endedAtEpochMillis
    text failureReason
  }
  position_estimates {
    text id PK
    text positioningSessionId FK
    integer sequence
    text method
    text floorId FK
    real xMetres
    real yMetres
    real headingRadians
    real confidenceRadiusMetres
    real confidenceScore
    real floorConfidence
    real particleSpreadMetres
    text nearestFingerprintIdsJson
    integer wifiResultAgeMillis
    integer stepCount
    integer timestampEpochMillis
    integer latencyMillis
    text status
  }
  correction_events {
    text id PK
    text positioningSessionId FK
    text floorId FK
    text type
    text sourceId
    real priorXMetres
    real priorYMetres
    real correctedXMetres
    real correctedYMetres
    integer accepted
    integer globalRelocalization
    text reason
    integer timestampEpochMillis
  }
  test_runs {
    text id PK
    text venueId FK
    text positioningSessionId FK
    text anonymousDeviceId
    text deviceManufacturer
    text deviceModel
    text androidVersion
    text appVersion
    text notes
    integer startedAtEpochMillis
    integer endedAtEpochMillis
  }
  test_checkpoints {
    text id PK
    text venueId FK
    text floorId FK
    text checkpointCode
    real xMetres
    real yMetres
    text notes
    integer enabled
  }
  test_samples {
    text id PK
    text testRunId FK
    text checkpointId FK
    text trueFloorId FK
    real trueXMetres
    real trueYMetres
    text wifiOnlyEstimateJson
    text rawPdrEstimateJson
    text mapConstrainedEstimateJson
    text fusedEstimateJson
    real wifiOnlyHorizontalErrorMetres
    real rawPdrHorizontalErrorMetres
    real mapConstrainedHorizontalErrorMetres
    real fusedHorizontalErrorMetres
    integer wifiOnlyFloorCorrect
    integer rawPdrFloorCorrect
    integer mapConstrainedFloorCorrect
    integer fusedFloorCorrect
    real confidenceRadiusMetres
    integer actualErrorInsideConfidence
    integer timeSinceLastWifiCorrectionMillis
    integer positioningLatencyMillis
    integer stepCount
    integer wifiAccessPointCount
    text nearestFingerprintDetailsJson
    text mapConstraintEventsJson
    integer timestampEpochMillis
  }
  beacon_definitions {
    text id PK
    text venueId FK
    text floorId FK
    text stableIdentifier
    text protocol
    text displayName
    real xMetres
    real yMetres
    integer enabled
    text metadataJson
  }
  ble_observations {
    text id PK
    text beaconDefinitionId FK
    text surveySessionId FK
    text stableIdentifier
    text protocol
    integer rssiDbm
    integer txPowerDbm
    integer observedAtEpochMillis
    text rawPayloadHex
    integer simulated
  }
  aggregated_ble_fingerprints {
    text id PK
    text referencePointId FK
    text surveySessionId FK
    text stableIdentifier
    real medianRssiDbm
    real meanRssiDbm
    real standardDeviationDb
    integer minimumRssiDbm
    integer maximumRssiDbm
    integer observationCount
    real detectionRate
    integer excludedFromMatching
    integer calculatedAtEpochMillis
  }
  magnetic_cells {
    text floorId PK,FK
    integer cellX PK
    integer cellY PK
    real cellSizeMetres
    integer count
    real meanMagnitude
    real m2Magnitude
    real meanVertical
    real m2Vertical
    integer updatedAtEpochMillis
  }
  magnetic_walks {
    text id PK
    text floorId FK
    text fromReferencePointId
    text toReferencePointId
    integer startedAtEpochMillis
    integer endedAtEpochMillis
    integer stepCount
    real lengthMetres
    integer readingCount
    text status
    text rejectionReason
    text deviceModel
  }
  floor_transition_events {
    text id PK
    text positioningSessionId FK
    integer sequence
    text type
    text fromFloorId FK
    text toFloorId FK
    text linkId FK
    real movedShare
    real floorVoteAfter
    real heightDeltaMetres
    real pressureHpa
    text barometerHealth
    integer sensorTimestampNanos
    integer timestampEpochMillis
    text detail
  }
```
