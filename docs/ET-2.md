# ET-2: gym entry and training together

Accepted and merged on 28 November 2026. Current progression behaviour and upgrade checks are in [ET-3](ET-3.md).

## What is included

- Open any exercise in a session, independently of its planned position or pairing. Planned order stays frozen. Recorded order is assigned when the first set is explicitly confirmed, so opening a screen or editing an unfinished set does not count as performing the exercise.
- Record each planned working set with fractional kg, whole-number repetitions and optional set notes. A decimal point or comma is accepted for weights. Dumbbell/per-implement, combined-load, bar-included and bodyweight conventions come from the session's frozen plan.
- For unilateral exercises, record Left and Right independently. Three logical working sets have six side records. Saving one side never copies weight or repetitions to the other.
- Valid field edits are saved immediately on this phone as **Draft** (unfinished). Wait for Saving edits to disappear before force-stopping. **Save set** explicitly confirms a result as **Completed**. Editing a confirmed result makes it unfinished until confirmed again.
- Empty weight/reps remain blank, while zero is an explicit recorded value. Starting weight is offered in the input, but no row is created until you edit or save. Repetitions are never prefilled. Negative/non-finite loads, fractional/negative repetitions, wrong sides and out-of-plan set numbers are rejected.
- A Completed exercise has a confirmed result in every planned working-set/side slot. This means its results are recorded, not that the target repetitions or progression rule have been met. Lower and zero repetitions remain genuine results. No progression is calculated in ET-2.
- Skip an exercise and undo the skip while the session is active. Saved results remain intact. An untouched skipped exercise gets no fabricated zero-rep set. Exercise notes have their own Save exercise notes action; session notes retain Save and close/Finish.
- Finish with an explicit summary of completed, skipped and unfinished exercises. Partial results remain partial. Finished sessions and results are read-only.
- **Train together** chooses a second participant and their workout, starts/resumes both sessions atomically, and pins participant switches above the exercise list and entry form. Participants keep separate session IDs, exercise IDs, loads, set results and completion. The association survives app/phone restart. Finish each participant separately.

Invalid field text remains a form draft while the app is open and is never converted to zero or silently written over the last valid result. Save and close/Finish wait for pending valid edits, then reject invalid drafts until corrected or explicitly discarded by skipping that exercise. Switching participants and rotating preserve their separate form drafts and last-open exercise. After process restart, entry fields reload the last durable results. Invalid unsaved text is not replayed over those results, even if Android restores an older activity-state bundle.

If the chosen participant already has a different active workout or belongs to another training pair, the whole Train together request fails without leaving a half-created session. Once one member finishes, the other can continue or finish the existing pair; starting a new pair requires finishing those active sessions first.

## Upgrade and storage

ET-1 was accepted and merged by the user on 28 November 2026. ET-2 uses Room schema version 2 and an explicit, tested migration from version 1. It keeps cached plans, active/completed sessions, original notes, IDs, source workbooks, timestamps and device identity. ET-1 never recorded sets; its old exercise positions were planned positions, so migration resets recorded order to unstarted while preserving planned order. No completed results are fabricated.

Schema changes add set results, exercise notes/revisions and a local training-pair identifier. A unique exercise/set-number/side key prevents duplicate rows. Editing keeps the set ID and increments revision only for real changes. Saving a result, deriving exercise status/order and updating session revision occur in one transaction. Skips and session completion are transactional too.

This is local recording. Sheets uploads, cross-phone handoff and reconciliation remain ET-4. Both phones can record independently; use one phone to own each active participant session. Additional/warm-up sets outside the planned working-set slots are not included in ET-2. ET-3 provides previous-result suggestions, progression and increment controls.

## Build and install

Check out `feature/et-2-set-entry` before merge, or pull `main` after merge. In Windows PowerShell, from the project root:

```powershell
.\gradlew.bat :sheets-core:test :workout-core:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

Install `app\build\outputs\apk\debug\app-debug.apk` as an update using the same local debug signing key. Version is `0.2.0-et2`, versionCode 3. Keep the same package/key for the existing Google OAuth registration and local database. Uninstalling or clearing storage removes local sessions.

## Phone acceptance

Use the test workbook and keep personal results outside this public repository. Test on both phones; the one-phone flow can be tested on either.

1. Before updating, keep an ET-1 active session with notes and a completed session. Install ET-2 over it. Check the cache, session IDs/times, notes and active-session resume; existing exercises should have no invented results.
2. Disable internet. Start/resume a session and open an exercise later in the planned list first. Confirm one set, then confirm a set on an earlier planned exercise. Check that recorded order follows the first confirmed results while planned positions and pairings remain unchanged.
3. Enter fractional load and 8–12 reps; wait for unfinished edits to save, then use Save set. Reopen the exercise, rotate and force-stop/reopen. Verify the stored values and statuses.
4. For a unilateral exercise, save all three Left results. It must remain In progress. Save all three Right results with different values; check six distinct side records and Completed status.
5. Clear a field and verify Draft with a blank. Record explicit 0 kg / 0 reps and confirm it; verify those zeroes survive restart. Try negative load, non-numeric/fractional reps and blank completion: previous saved results must remain intact and errors must be visible.
6. Skip an untouched exercise: no zero results should appear. Skip a partly recorded exercise: saved results remain. Undo skip: resume its previous state. Save and reopen exercise notes.
7. Choose Train together, select the other participant and their workout. Switch using the pinned chips and enter different loads/reps for each person. Rotate/restart, resume a session and check both participant switches and isolated results.
8. Finish only one participant with a mixture of completed/skipped/unfinished exercises. Confirm the summary, read-only history and genuine partial records. The partner's session must remain active and editable.
9. With one participant already in a different active workout, try starting a conflicting pair. Confirm the error and that no new first-participant session was left behind.
10. Restore connectivity and refresh changed plan definitions. Existing session snapshots and recorded results must stay intact. No real session/set rows should have been uploaded to Sheets by ET-2.

Automated checks cover parsing, persistence, duplicate saves, side completeness, transaction rollback, actual order, pairing, queued saves, restored form state, Compose input/switch actions and the real version-1-to-2 schema migration. Linux and Windows CI run tests, lint and APK assembly. ET-2 was accepted by the user; individual per-device observations were not separately recorded.
