# TURN maps: what to change and how to publish

For the mapping partner. This lists the changes we made to your maps so the TURN app could use them, the problems still in the maps, and the rules a map must follow. If the source maps follow this guide, we no longer need to edit your files by hand.

It is based on the 14 floors exported on 2026-10-24 by TURN-Mapper 0.3.0 (A-GF to A-F3, B-GF to B-F2, C-B1 to C-F5). We have not compared them with what is on Supabase now. If you have changed a floor since, check whether each point still applies.

Point names such as `n120` come from that export. If your exporter renumbers points, go by the coordinates. All coordinates are in metres, with x to the right and y up, from the bottom-left corner of the floor.

## 1. Order of work

1. Confirm the B block floor levels (section 3.1).
2. Correct the scale (section 3.2). This moves every coordinate, so do it before anything else that depends on position.
3. Apply our changes (section 2).
4. Fix stairs, lifts, names and missing rooms (sections 3.3 to 3.5).
5. Run the checks (section 5), then publish (section 6).

**Agree any scale change with the app team first.** Wi-Fi recordings are stored by map position, so they must be recorded again on any floor whose coordinates move.

## 2. Changes we already made

Please make these in the source maps. Otherwise your next export will bring the problems back.

| Floor | Change | Why |
|---|---|---|
| A-F2 | Remove point `n100` at (39.700, 3.779) | Outside the walkable area and on no path. The app rejected the whole floor. |
| A-GF | Remove point `n106` at (45.761, 6.623) | Same |
| B-F1 | Remove point `n148` at (19.328, 6.030) | Same |
| C-F2 | Remove points `n63` at (10.705, 7.926) and `n74` at (10.604, 7.953) | Same |
| A-GF | Move `n120` from (41.968, 6.442) to (41.910, 6.480) | The path cut a corner outside the walkable area |
| A-GF | Move `n121` from (41.908, 6.262) to (41.880, 6.260) | Same |
| A-GF | Update path lengths: `e115` to 1.400, `e116` to 0.222, `e117` to 1.571 | They must match the moved points |
| C-GF | Add path `e29` from `n29` (6.389, 7.495) to `n2` (11.285, 12.307): length 6.865, two-way, step-free | The lift was not connected to the corridor, so no route could use it |

B-F2 also failed to load, but that was a bug in our app. Your map was fine.

**The app also corrects these on import.** Five points sit about 11 mm outside the walkable area: `n46` on C-F3, and `n34`, `n38`, `n40` and `n46` on C-F4. The app moves points that are up to 2 cm outside and rejects the floor if any point is further out. Please move them inside.

**We added stair and lift positions separately.** Your files don't mark every staircase and lift, so we keep our own table for C block (`C-links.json`). Section 3.3 lists what would replace it.

## 3. Problems still in the maps

### 3.1 B-F1 and B-F2 look swapped

- `B-F1` is marked level 1, but every numbered room on it is B-2xx.
- `B-F2` is marked level 2, but its numbered rooms are nearly all B-1xx.

On A and C blocks, 1xx rooms are on level 1 and 2xx rooms on level 2. Please check in the building. If they are swapped, correct the floor ID, level, label and `venueId`, and every point, path and room ID that contains the floor name.

### 3.2 Scale differs between floors

Only B-GF, B-F1, C-F3 and C-F4 were scaled from a measured room. The others were estimated from door widths or from another floor's outline.

The two C block staircases should be the same distance apart on every floor, but they are not:

| Floor | Distance between staircases | Scale source |
|---|---|---|
| C-F1 | 38.8 m | Door width (estimate) |
| C-F3 | 46.9 m | Measured room |
| C-F4 | 45.7 m | Measured room |

If these are the same two staircases, C-F1 is drawn about 15 to 17% too small. That makes the app's position drift, because it measures real steps against the map.

Please measure one long distance on each floor, such as the corridor length, and rescale to it. Ideally, use the same origin for every floor in a block, so a staircase has the same coordinates on each floor.

Please also confirm no floor is drawn as a mirror image. Stand facing the top of the map: rooms on the right of the map should be on your right.

### 3.3 Stairs and lifts

Each staircase and lift needs an entry in `anchors` on **every** floor it reaches, placed on a point that is joined to the corridor by a path.

- **Labels:** `Stairs landing, C-F3 (1)` or `Lift landing, C-F3 (3)`.
- **Numbers:** the same number must mean the same staircase on every floor. This is not true today: on C-F1, (1) is the west staircase and (2) the east, but on C-B1 both (1) and (2) are at the east end.

We estimated the C block positions below. Please replace them with the real ones:

| Floor | West stairs (our estimate) | Lift (our estimate) |
|---|---|---|
| C-B1 | (4.843, 4.036) | Already in your map |
| C-GF | (11.285, 12.307) | (6.389, 7.495) |
| C-F1 | Already in your map | (3.920, 7.142) |
| C-F2 | (10.769, 10.894) | (10.852, 5.260) |
| C-F3 | Already in your map | (5.413, 7.947) |
| C-F4 | Already in your map | (7.663, 8.349) |
| C-F5 | (3.486, 11.192) | Already in your map |

Most A and B floors have only one staircase marked. Please add the others, and any lifts.

### 3.4 Points that are on no path

These are inside the walkable area but not joined to anything. Join each one to the nearest path if it is a real place, or remove it.

| Floor | Points |
|---|---|
| A-GF | `n112` (45.641, 5.660) |
| A-F2 | `n102` (45.550, 4.275), `n104` (53.348, 6.382) |
| A-F3 | `n109` (51.476, 2.297) |
| C-F2 | `n72` (10.852, 5.260). This is our estimated lift position, so join it rather than remove it. |
| C-F5 | `n57` (10.773, 13.405), `n58` (10.808, 9.832), `n59` (9.134, 8.403) |

### 3.5 Room names and missing destinations

Room names appear in the app exactly as written. Many were misread from the plan images:

| Floor | Examples to correct |
|---|---|
| A-GF | `A-®`, `Po, Office` |
| A-F1 | `ee 115)`, `minar Hall`, `4-114E`, `\-114F` |
| A-F3 | `A-305 Fac ty Offices`, `SW.C`, `Male Pam.` |
| B-GF | `J`, `B-0?`, `3-03`, `B-11 <itcnen;` |
| B-F1 | `+201`, `3-212A`, `2 208` |
| B-F2 | `3-123+`, `i`, `3-108`, `B-11C` |
| C-GF | `vato` |
| C-F2 | `4a. 3 2 s+ 2 ad`, `F`, `€203 Faculty Offices 2` |
| C-F4 | `C-403 CliassRoom` |
| C-F5 | `a`, `WN 5`, `Q a0 B&O 5`, `$c 2. Oo Ome 3` |

These are examples, so please read through every floor. Also replace names like `Unlabelled room s17`. The app sees "lab" inside "Un**lab**elled" and shows the room as a laboratory.

**Rooms without an entry in `pois` can't be chosen as a destination.** Important ones missing today:

- **C-B1:** both cafes, Stationary, Badminton Court, Faculty Sitting Area
- **C-GF:** Ladies' Washroom, Media Room, Book Shelves
- **C-F1:** C106 faculty washrooms, C108 Faculty Offices
- **C-F2:** C201 to C204 offices
- **C-F5:** C501 to C505 offices
- **A-F3:** Karakoram Lab 1
- **A-F1, A-F2, B-GF, B-F1, B-F2:** many numbered rooms

Your QA report also says some destinations were left out because they weren't connected: A-GF 2, A-F2 2, A-F3 1, B-F1 1, C-GF 1, C-F2 2, C-F5 1.

## 4. Rules for every map file

The app **rejects the whole floor** if one of these fails. The one exception is `stepFree`, which it can't check, so please take care with it.

**File**
- One floor per file, in the current VenuePackage format with `schemaVersion` 1. Maximum size 10 MB.
- `frame.units` is `metres` and `frame.axes` is `x-right-y-up`.
- `connectors` is present and empty.
- Everything lies between 0 and the floor's width and height.

**Walkable area and rooms**
- There is at least one walkable polygon.
- No walkable or room outline crosses or touches itself.

**Points and paths**
- Every point is inside the walkable area, and every ID is unique.
- Every path joins two different points in the file.
- No path touches a wall or leaves the walkable area. Leave a gap in the wall at each doorway.
- `distanceMetres` equals the straight-line distance between the two points, within 1 cm.
- `stepFree` is `false` on any path with steps.

**Destinations and anchors**
- Every destination has its own point. Two destinations can't share one.
- There is at least one anchor, in exactly the same position as its point.
- Every destination can be reached from every anchor.

**Categories the app recognises:** `classroom`, `lab`, `office`, `washroom`, `stairs`, `lift`, `store`, `kitchen`, `dining`, `lounge`, `hallway`. For anything else use `room`.

**Keep these the same between versions:** floor ID, level, origin, direction and scale. Keep point and room IDs the same where you can.

## 5. Check before you publish

- [ ] The floor opens in the TURN app: **Buildings → Import a TURN-Mapper file** (shown as **Import a map** on some screens). If it fails, the app says why.
- [ ] No points are left on no path (section 3.4). The app does not report these.
- [ ] Every room name is readable, and every room people need is a destination.
- [ ] Every staircase and lift has an anchor with the right number.
- [ ] One known distance on the map matches the real building.
- [ ] You tried a route from each staircase and lift to a room at the far end.

## 6. Publishing on Supabase

The app expects this layout in the private `turn-maps` bucket:

```text
maps/manifest.json
maps/c-block/c-b1/v1.json
maps/c-block/c-gf/v1.json
...
maps/c-block/c-f5/v1.json
```

`manifest.json` lists the current version of each floor. This shows one entry, but **C block must list all seven floors** or the app rejects the list:

```json
{
  "schema": 1,
  "buildings": [
    {
      "id": "c-block",
      "floors": [
        {
          "id": "c-f4",
          "level": 4,
          "version": 2,
          "path": "maps/c-block/c-f4/v2.json",
          "sha256": "64-character SHA-256 of the exact uploaded file",
          "sizeBytes": 57948,
          "frameChanged": false
        }
      ]
    }
  ]
}
```

- Floor IDs are lowercase in the manifest (`c-f4`) and uppercase inside the map file (`C-F4`).
- `sha256` and `sizeBytes` must match the uploaded file exactly. Work them out after your last edit.
- Set `frameChanged` to `true` if the origin, direction or scale changed.

**To publish an update:**
1. Upload the map as a new version, such as `v3.json`. Never overwrite an old one.
2. Update that floor's entry in `manifest.json`.
3. Upload `manifest.json` **last**, so no phone looks for a file that isn't there yet.

To undo a bad map, upload the old file again under a new, higher version number.

Keep the bucket private, because the floor plans are private. Never share the Supabase `service_role` key or put it in an app.

`MAP_HOSTING_FIREBASE.md` is an older plan. Follow this guide instead.

## 7. What works today

- The app has a first version of the Supabase download, for **C block only**. It adds floors a phone doesn't have yet.
- It does **not** yet replace a floor with a newer version, and it doesn't download A or B block. The app team still has to build both.
- Until then, send us the file or tell us when you publish, so we can test it.

## 8. Please send back

1. Are B-F1 and B-F2 swapped?
2. Which floors will change scale or origin?
3. The real stair and lift positions for C block.
4. The current Supabase project URL, and whether the folders and manifest match section 6.
