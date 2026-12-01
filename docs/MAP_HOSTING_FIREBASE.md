# Hosting TURN maps on Firebase

This guide is for the **mapping module owner**. You publish map files to Firebase. The TURN app then checks Firebase, downloads newer maps and imports them automatically.

```
Your mapping model ──► map JSON ──► publish script ──► Firebase Storage
                                              │           (map files)
                                              └──────► manifest.json
                                                          │
TURN app (on open + every few hours) ──reads manifest─────┘
   └─ newer version? → download → verify checksum → import → "Map updated"
```

You only ever **upload files and update the manifest**. The app does the rest.

---

## 1. One-time Firebase setup (about 15 minutes)

1. Go to <https://console.firebase.google.com> → **Add project** (for example `turn-maps`). Google Analytics is optional; you can turn it off.
2. **Build → Storage → Get started.** Choose a region close to users (for example `europe-west2` for the UK) and start in **production mode**.
3. **Add the Android app.** Go to Project settings → *Your apps* → Android icon:
   - Package name: `com.turn.fieldtest`
   - Download `google-services.json` and **send it to the app developer**. Don't commit it to a public repo.
4. **Storage security rules.** Go to Storage → *Rules* and paste:

   ```
   rules_version = '2';
   service firebase.storage {
     match /b/{bucket}/o {
       // Anyone with the app can read maps; only the publisher can write.
       match /maps/{allPaths=**} {
         allow read: if true;
         allow write: if false;   // uploads go through the Admin SDK script below
       }
     }
   }
   ```

   The publish script uses a service account, which bypasses these rules. So nobody else can upload, and phones can only download.
5. **Service account key** (for the publish script only). Go to Project settings → *Service accounts* → **Generate new private key**. Save it as `serviceAccount.json` next to the script.
   **Keep it secret.** Never commit it or share it.

---

## 2. Folder layout in Storage

```
maps/
  manifest.json                    ← the app reads only this first
  my-home/
    ground-floor/v3.json
    first-floor/v2.json
  c-block/
    f4/v7.json
```

Never overwrite an old version file. Always upload a **new** `vN.json`. That gives you a full history and an easy rollback.

---

## 3. The map file

Each file is one floor in the **TURN VenuePackage v1 JSON** format. This is the same format the app's import already accepts (see `docs/MAPPER_IMPORT.md`), so your model's output must match it.

Check before publishing:
- Dimensions are in **metres**, using the same axis convention as the existing C-F4 package.
- The walkable graph (nodes and edges) stays inside the walkable area.
- Destinations or POIs have stable IDs and names.
- **Keep the coordinate frame stable between versions** of the same floor, with the same origin and orientation. The app's Wi-Fi recordings and floor links are tied to these coordinates. If the frame changes, set `"frameChanged": true` in the manifest entry (see below) so the app knows those recordings need redoing.

---

## 4. `manifest.json`

```json
{
  "schema": 1,
  "updatedAt": "2026-12-03T10:00:00Z",
  "buildings": [
    {
      "id": "my-home",
      "name": "My Home",
      "floors": [
        {
          "id": "ground-floor",
          "name": "Ground floor",
          "level": 0,
          "version": 3,
          "path": "maps/my-home/ground-floor/v3.json",
          "sha256": "9f2c…e41a",
          "sizeBytes": 48213,
          "frameChanged": false,
          "notes": "Kitchen walls corrected"
        }
      ]
    }
  ]
}
```

| Field | Meaning |
|---|---|
| `id` | Stable, lowercase identifier. Never change it once published. |
| `level` | Floor order (−1 basement, 0 ground, 1 first, …). |
| `version` | Whole number that increases for every new upload of that floor. |
| `path` | Location of the file in Storage. |
| `sha256` | Checksum of the file. The app rejects a download that doesn't match. |
| `frameChanged` | `true` if the coordinates moved compared with the previous version. |
| `notes` | Optional. Shown to the user ("What's new"). |

---

## 5. Publish script

The script needs **Node.js 18 or later**. Set it up once:

```bash
mkdir turn-map-publisher && cd turn-map-publisher
npm init -y
npm install firebase-admin
# put serviceAccount.json here
```

Save this as `publish.js`:

```js
// Usage: node publish.js <buildingId> "<Building name>" <floorId> "<Floor name>" <level> <map.json> [--frame-changed] [--notes "text"]
const admin = require('firebase-admin');
const fs = require('fs');
const crypto = require('crypto');

const BUCKET = 'YOUR-PROJECT-ID.appspot.com'; // Storage → bucket name shown at the top
admin.initializeApp({ credential: admin.credential.cert(require('./serviceAccount.json')), storageBucket: BUCKET });
const bucket = admin.storage().bucket();

(async () => {
  const [buildingId, buildingName, floorId, floorName, level, file, ...rest] = process.argv.slice(2);
  if (!file) throw new Error('Missing arguments, see usage at the top of publish.js');
  const frameChanged = rest.includes('--frame-changed');
  const notes = rest.includes('--notes') ? rest[rest.indexOf('--notes') + 1] : '';

  const data = fs.readFileSync(file);
  JSON.parse(data.toString()); // fails fast on invalid JSON
  const sha256 = crypto.createHash('sha256').update(data).digest('hex');

  // Load the current manifest (or start a new one)
  const mf = bucket.file('maps/manifest.json');
  let manifest = { schema: 1, buildings: [] };
  if ((await mf.exists())[0]) manifest = JSON.parse((await mf.download())[0].toString());

  let b = manifest.buildings.find(x => x.id === buildingId);
  if (!b) manifest.buildings.push(b = { id: buildingId, name: buildingName, floors: [] });
  b.name = buildingName;
  let f = b.floors.find(x => x.id === floorId);
  if (f && f.sha256 === sha256) return console.log('Unchanged, nothing published.');
  const version = f ? f.version + 1 : 1;
  const path = `maps/${buildingId}/${floorId}/v${version}.json`;

  await bucket.file(path).save(data, { contentType: 'application/json', resumable: false });
  const entry = { id: floorId, name: floorName, level: Number(level), version, path, sha256,
                  sizeBytes: data.length, frameChanged, notes };
  if (f) Object.assign(f, entry); else b.floors.push(entry);
  manifest.updatedAt = new Date().toISOString();

  // Manifest last, so phones never see a version whose file isn't uploaded yet
  await mf.save(JSON.stringify(manifest, null, 2), {
    contentType: 'application/json', resumable: false,
    metadata: { cacheControl: 'no-cache, max-age=0' } });
  console.log(`Published ${buildingId}/${floorId} v${version} (${data.length} bytes, sha256 ${sha256.slice(0, 12)}…)`);
})().catch(e => { console.error(e.message); process.exit(1); });
```

Publish a floor:

```bash
node publish.js my-home "My Home" ground-floor "Ground floor" 0 ./out/ground.json --notes "Kitchen walls corrected"
```

**Rollback:** publish the older file again. It gets a new, higher version number, so phones pick it up.

---

## 6. Checklist before each upload

- [ ] The map opens in the TURN app through **Buildings → Import** (a manual test on one phone).
- [ ] Same `buildingId` and `floorId` as before, for an update rather than a new floor.
- [ ] Coordinate frame unchanged, or `--frame-changed` passed.
- [ ] The script printed `Published … vN`.

---

## 7. What the app side will do

The app developer builds this part after receiving `google-services.json`:

- Read `maps/manifest.json` when the app opens and every few hours in the background (WorkManager).
- For each floor with a higher `version` than the one installed: download the file, verify `sha256`, then import it through the existing importer in one transaction. If anything fails, the current map is kept.
- Never swap a map during navigation; it applies at the next session.
- Keep the previous version for rollback, and show "Map updated: Ground floor v3 – Kitchen walls corrected".
- If `frameChanged` is true, flag Wi-Fi recordings and floor links on that floor as needing re-checking.
- Settings → **Map updates** has *Check now*, an auto-update toggle and the update history.

Optional later: a Firebase Cloud Messaging push from the publish script for instant updates, and sign-in if the maps must stay private.
