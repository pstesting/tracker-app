# ET-3a: cancel and discard sessions

## Behaviour

Cancel and discard act on one participant's selected session, including when training together. Open the session's exercise list (Back to exercises from set entry) to find the controls. Both actions show the participant, workout and start time and require confirmation. Keep session dismisses the dialog without making a change.

| Action | Available for | Result |
| --- | --- | --- |
| Cancel workout | An active, local-only session | Marks it Cancelled with a cancellation timestamp; keeps saved sets and session notes for read-only review; lets that participant start another workout |
| Discard session | A local-only active, finished or cancelled session | Permanently removes that session, its exercise records, sets and notes from this phone; releases its active slot if necessary |

Cancelled sessions appear under Cancelled sessions on the home screen. They can be reviewed or discarded, but cannot resume, become Completed or accept further set/note/progression edits. Repeating a cancellation keeps the original cancellation time, notes and revision. Repeating a successful discard does not recreate anything.

The workout plan, participant profiles, device identity and future-increase preferences are retained. Discarding an older completed/cancelled visit does not close that person's newer active session. The other participant's session, results, drafts and active state remain independent. After cancelling one participant, the other can continue the existing visit; the cancelled participant can start another solo workout. Existing Train together start/resume rules remain.

## Saving, failure and progression

- Actions wait behind valid edits already queued on this ViewModel. Cancel retains the last successfully saved results and saves the current session notes. Invalid unsaved set text does not block cancellation and is discarded after success.
- Discard does not flush invalid form text or manufacture result rows. It removes the selected session and its dependent records in one transaction.
- Once the action succeeds, the session's form drafts and saved navigation state are cleared. Late callbacks cannot write to the cancelled/deleted session or recreate it. A stale restored activity referring to missing data returns to workouts with an explanation.
- On a storage failure, the action rolls back. The session and its active state remain intact, and form state stays available for retry. Confirmation alone is not treated as success.
- Cancelled sessions are excluded from progression history. Deleted sessions no longer have results to query for new suggestions. Existing sessions retain their frozen suggestion/source/previous-result snapshots, as specified in ET-3; removing a source visit does not silently change another session's offered or actual loads.
- These are local-only actions and make no Sheets requests. No manual sheet edit is needed. ET-4 must add deletion/cancellation reconciliation for uploaded data. Local removal is blocked for records marked as potentially shared.

## Upgrade and build

ET-3 was accepted and merged on 29 November 2026. ET-3a uses Room schema version 4, with a 3 → 4 migration adding a nullable cancellation timestamp. Existing active/completed records, sets, notes, suggestions, preferences, pairings, cache and device identity remain unchanged. Upgrade paths from schema versions 1, 2 and 3 are tested. No destructive migration fallback is used.

Before merge, use `feature/et-3a-cancel-discard`; after merge, pull `main`. From the project root in Windows PowerShell:

```powershell
.\gradlew.bat :sheets-core:test :workout-core:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

Install `app\build\outputs\apk\debug\app-debug.apk` over ET-3 using the same local signing key. Version is `0.3.1-et3a`, versionCode 5. The package and Google OAuth registration requirements remain the same. Uninstalling or clearing storage removes this phone's records.

## Phone acceptance

Use test sessions and keep personal evidence private.

1. Upgrade over ET-3 with an active session and finished history. Verify cached workouts, notes, actual sets, suggestions, future increases and Train together associations.
2. Offline, enter valid unfinished sets and session notes. Open Cancel workout, check the target identity and choose Keep session. Nothing should change. Confirm cancellation on a second attempt; verify Cancelled history, saved values, cancellation time and read-only review.
3. Try a cancellation after leaving an invalid set field. It must keep the last valid saved value, discard invalid unsaved text and let that person start another workout. It must not mark the cancelled visit Completed.
4. Train together and cancel only one participant. The other must remain active with unchanged sets/notes. Switch to the cancelled participant to review, then back to continue the partner's session. Restart the phone and verify both states.
5. On a test session, open Discard session and dismiss it. Confirm that the record remains. Then choose Permanently discard: the session and its results/notes should disappear, while workouts remain available. Repeat with active, cancelled and completed visits.
6. Start a new workout after cancelling an older visit. Discard the older cancelled visit; the new active workout must remain resumable. Discard one member of an old training pair and verify the partner's records remain.
7. Finish a qualifying test visit and start another to see its suggestion. Discard the source visit: the already-started session must keep its frozen suggestion. Cancel that current test session and start a fresh one; the discarded source must no longer drive a new increase. Cancelled qualifying results must not drive it either.
8. Rotate while a confirmation dialog is open. It may restore the request but must not perform the action automatically. Confirm or dismiss once, then force-stop/reopen: a discarded record must not return or leave a loading screen.

Automated checks cover retained/restarted cancellation, idempotency, terminal-state guards, progression exclusion, cascade deletion, older/newer sessions, partner isolation, storage rollback, concurrent saves/finish, queued/invalid/stale form callbacks, stale activity restoration, confirmations and all three legacy schema upgrades. Linux and Windows CI run tests, lint and APK assembly. ET-3a was accepted and merged by the user on 29 November 2026.

## Next work

ET-4 adds synchronisation and shared-history reconciliation, including uploaded cancel/discard. The dedicated UI phase remains separately reserved in the [roadmap](ROADMAP.md).
