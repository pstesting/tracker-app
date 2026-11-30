# ET-4: Sheets synchronisation and shared history

ET-3a was accepted and merged on 29 November 2026. ET-4 adds a durable upload queue, retry/reconciliation, history from the other phone, workbook ID assignment and review views. The wider UI phase remains separate.

## Using ET-4

1. Upgrade using the same local signing key. Refresh workouts from the version 1.0 test workbook on both phones, using Google accounts with edit access.
2. In Google Sheets connection, choose **Enable sync and share closed sessions** and confirm the workbook. This initial setup expects empty `Sessions`, `SessionExercises` and `Sets` bodies, or views already managed by ET-4. It refuses to overwrite unmanaged history. Existing ET-0 temporary probes do not populate those bodies.
3. Finish or cancel workouts as usual, including offline. The action and its upload snapshot are saved in one Room transaction. Closed sessions show `Queued`, then `Synced` after upload and read-back verification. Existing ET-1 through ET-3a completed/cancelled sessions are queued on the first sync, preserving their IDs and results.
4. Keep the app open and online to send pending work. Automatic sync checks run every ten seconds, with at least a minute between attempts. **Sync now and refresh shared history** sends queued work immediately and reads the other phone's closed sessions. **Pause automatic sync** leaves recording and manual sync available. Cancelled Google consent pauses automatic retries until resumed.
5. Sync before starting on the other phone so its next session can use the latest actual results. Imported sessions show `Shared` and are read-only. Completed history can drive progression; cancelled and discarded history cannot. Suggestions already frozen into an active visit remain unchanged.

Automatic delivery currently runs while the app is open; this is not an Android background worker. Force-stopping or closing the app leaves its queue durable for the next launch. A phone with no outgoing work must use Sync now to refresh incoming history. Consent is requested through the retained activity-safe flow; access tokens are held in memory only.

Sync opt-in belongs to the selected workbook. Changing the link requires enabling sync for that workbook; returning to the configured workbook restores its configuration. Uploads always retain their original workbook ID and cannot be redirected by changing the current plan. The waiting count includes all workbooks. Sync each original workbook to clear its own queue.

## Recording and removal rules

Each phone has a persistent writer identity. Active sessions remain local to their recording phone; ET-4 does not transfer or edit an active visit on the other phone. Continue using one recording phone for each participant's active workout. Two phones recording separate visits for the same person produce separate UUIDs; dates are never used to merge them. Offline operation cannot enforce a cross-phone active-session lock.

On the recording phone, Discard remains available for local, queued and synced sessions, with confirmation:

| Session state | Discard result |
| --- | --- |
| Active or closed, never attempted remotely | Removes local records and any unsent snapshot; no remote workout upload is needed |
| Upload attempted, response uncertain | Removes local records and queues a higher-revision deletion |
| Synced | Removes local records and queues a higher-revision deletion |
| Shared from the other phone | Read-only; discard on the recording phone |

The deletion removes the visit from the three current review views and from the other phone's history on its next sync. A delayed older request cannot restore it. Deleted results remain in the hidden immutable journal for reconciliation; this is logical removal from current history, not erasure of all underlying spreadsheet/version-history data. The app explains queued deletion after the local action. Cancelled visits upload with their saved results and cancellation timestamp and remain read-only.

Local future-increase overrides remain phone-specific. Shared plan defaults remain in `WorkoutPlan`. Training-pair identity, original plan snapshots, per-side sets, zeroes, notes, timestamps/timezone and frozen suggestion provenance are preserved in the shared snapshot. Deleting a source visit does not rewrite suggestions in sessions already started.

## Workbook IDs

**Assign missing workout IDs and refresh** fills only blank `Plan ID`, `Workout ID` and `Exercise ID` cells, then refreshes the local plan. Existing IDs are preserved. Missing identities are derived deterministically from the participant/workout/exercise and load convention; matching existing identities are reused. Ambiguous definitions require an explicit ID. The full candidate plan is validated before a write.

Pause editing, inserting, sorting or renaming `WorkoutPlan` rows/headings while assignment or verification is pending. The phone durably stores before/after identity fingerprints before writing and verifies afterwards. On a lost response, **Verify pending workout IDs** reconciles the same assignment. It refuses to overwrite a plan whose identity context changed, or to move a pending assignment to another workbook. Resolve it on the original workbook. Fixed-cell Sheets writes are not a conditional row lock, so concurrent manual editing during this operation is unsupported. Ordinary read-only Refresh workouts still does not assign IDs.

## Storage and retry design

Room schema 5 adds upload snapshots, per-writer range allocation and deletion receipts. Migrations from schemas 1–4 preserve sessions, cached plans, results, preferences and device identity. Finish/cancel, snapshot capture and range allocation commit together. A failed local write rolls back the action. Discard and any required tombstone commit together. Attempts are recorded before the network call so uncertain uploads remain reconcilable.

For each workbook and recording device, ET-4 creates three hidden writer-owned sheets:

| Sheet | Contents |
| --- | --- |
| `ET4S_<writer UUID>` | Immutable session revisions, full snapshot payload and checksum |
| `ET4E_<writer UUID>` | Typed exercise rows |
| `ET4T_<writer UUID>` | Typed set rows |
| `_TrackerDevices` | Writer registry; duplicate registrations are harmless |

Every operation owns fixed row locations allocated durably before upload. All three row groups are written in a single `spreadsheets.batchUpdate` and read back before acknowledgement. An unknown response replays the exact same cells. A discard uses a new immutable session row with a higher revision, so even an old write arriving after deletion cannot overwrite the deletion. Nonblank conflicting cells, altered headers, ownership conflicts, missing children or invalid checksums stop reconciliation and preserve local history. All downloaded snapshots are validated before a single import transaction. Payloads are capped at 512,000 UTF-8 bytes per session; an oversized upload stays queued and saved locally.

The public version 1.0 headers remain unchanged. `Sessions`, `SessionExercises` and `Sets` become dynamic review views over registered writer journals. Sessions select the highest revision by session ID and exclude Discarded rows; exercise and set views include only children of visible parents. Values are written with explicit numeric/string types; user notes beginning with `=` remain literal text. Extra fields absent from the original review columns travel in the checksummed snapshot. Imports read the source journals, rather than depending on calculated view timing. View capacity grows as journal rows accumulate.

Leave app-managed headings, formulas, journals and registry intact. Do not sort/delete/reuse journal rows or clone a phone's app data onto another writer. A fresh install receives a new identity. Back up the **whole workbook**, including hidden sheets, together with phone data if restoring writer ownership. Clearing phone storage loses unsent work; installing over the existing app preserves it.

Design references: [Sheets atomic batch updates](https://developers.google.com/workspace/sheets/api/reference/rest/v4/spreadsheets/batchUpdate), [typed cell writes](https://developers.google.com/workspace/sheets/api/reference/rest/v4/spreadsheets/cells#ExtendedValue), and [Google Sheets functions](https://support.google.com/docs/table/25273?hl=en-GB). Atomic requests are used within one operation; device-owned immutable locations provide retry identity across separate requests.

## Build and phone acceptance

Before merge use `feature/et-4-sheets-sync`; afterwards pull `main`. From the project root in Windows PowerShell:

```powershell
.\gradlew.bat :sheets-core:test :workout-core:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

Install `app\build\outputs\apk\debug\app-debug.apk` over ET-3a using the same local debug key. Version is `0.4.0-et4`, versionCode 6. OAuth package/signing requirements are unchanged. Use synthetic test visits and keep personal evidence private.

1. Upgrade with old completed, cancelled and active records. Check plans, notes, actual values, suggestions and train-together links. Enable sync: ended records should verify once; the active workout must remain local and resumable.
2. Offline, complete a unilateral exercise with different left/right values, including zero/fractional weights and notes. Finish the visit and restart the app. Confirm Queued and all values, reconnect and use Sync now. Check all three review tabs contain one visit and the exact results. Repeat Sync now twice; counts and IDs must not change.
3. On the other phone refresh the same workbook and enable sync. Confirm the visit appears as Shared with matching results, no editing/discard controls, and unchanged local active workouts. Start a new visit for that participant; inspect previous results and a qualifying 3 × 12 suggestion. Existing active suggestions must stay frozen.
4. Disconnect or force-stop during upload, including after the server may have received it. Reopen and retry. Confirm a single visit and no missing set sides. Repeat cancellation offline; it must sync as Cancelled and never drive progression.
5. Discard a never-sent test session while offline; reconnect and confirm it never appears remotely. Discard a synced visit on its recording phone while offline, restart, then sync. It must disappear from all current review views and from the other phone after its next sync, without affecting its partner or a newer active session.
6. Pause automatic sync and finish a visit. It stays queued until manual sync or resume. Cancel Google consent during sync; local records and the queue remain and automatic retries pause. Rotate during consent and retry using the current activity.
7. Switch the workbook link before syncing queued work. The app must request enablement for the new workbook and must not send old results there. Switch back and sync the original queue.
8. In a separate test workbook, blank the three IDs on a valid new plan row. Assign missing IDs, verify the existing IDs/settings are unchanged, then repeat without creating new IDs. Interrupt the response and use pending verification while keeping rows/headings fixed. Refresh the resulting plan on both phones and check matching identities.
9. In a disposable copy, add unmanaged data to an empty history tab before first setup. Sync must refuse to overwrite it. Test altered journal/checksum cells only in a disposable copy; the phone must retain its last good history and report the conflict.

Automated tests exercise both phones through independent Room databases and a synthetic Sheets transport: durable queue/range restart, typed values, read-only imports/progression, lost and delayed responses, deletion races, rollback, corrupt/conflicting data, workbook isolation, stable-ID recovery, consent/workbook safeguards and schema upgrades. They do not execute Google Sheets formulas or prove live OAuth/phone connectivity. The review formulas and real two-phone acceptance above require the test workbook; phone acceptance is pending.
