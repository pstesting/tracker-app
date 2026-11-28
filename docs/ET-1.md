# ET-1: offline session foundation

Accepted and merged by the user on 28 November 2026. Current gym-entry behaviour and upgrade checks are in [ET-2](ET-2.md).

## Delivered behaviour

- Refresh the structured version 1.0 workout plan using the existing Google authorisation flow. The validated rows supply both participant profiles; no personal seed data is embedded in the APK or source.
- Cache the complete plan, its source workbook, refresh time and revision in Room. The screen displays the last refresh time. Failed downloads/validation leave the last good cache intact; replacement of metadata, profiles and rows is transactional.
- Choose either participant independently of the Google account. Each phone remembers its last selected participant.
- Start a workout offline from the cache. Save its session ID, date/time/timezone, writer-device identity and a snapshot of every active exercise assignment in one transaction.
- Resolve the phone's current timezone for each new session, even after travelling while the app remains open. Earlier sessions retain their original local date and timezone; timestamps remain UTC instants.
- Resume from In progress after closing the app or restarting the phone. Save and close stores notes while retaining the active session. Finish stores the notes/completion time and moves the session into Finished sessions.
- Keep one active session per participant on this phone. Repeated/concurrent starts of the same workout return that active session; a different workout requires finishing or resuming the active one first.
- Use both profiles on the same phone, with separate session IDs, notes and exercise snapshots. ET-2 adds the fuller gym-entry/Train together interaction.
- Refresh definitions without rewriting active or completed session snapshots. Removing a participant from the current plan does not delete their local history or active session.

Session notes are committed with Save and close, Finish, or Back from an active session. Drafts survive screen switching and configuration changes, but use one of those save actions before force-stopping the app.

Session and exercise snapshots have stable IDs. Exercise status remains Planned until exercise logging is implemented; completing a session header does not claim that working sets were performed or qualify it for progression. Session history is visibly Local only and is not uploaded to Sheets in this slice. Local sessions are independent on each phone; cross-phone history/handoff follows in ET-4.

## Authorisation rotation fix

The pending `authorize()` task holds application context and returns to the retained ConnectionViewModel. It never captures a MainActivity or its launcher. The ViewModel retains a pending consent ticket. A STARTED activity observes that ticket and launches its own registered Activity Result launcher. A successfully launched ticket is consumed once; if an unregistered launcher throws during a configuration change, the ticket stays pending for the replacement activity.

Cancelling consent clears the pending operation. Results from an older authorisation request cannot overwrite a newer request. No access token or pending consent intent is written to the database or preferences. Process death may require starting authorisation again; saved workouts and sessions remain usable offline.

## Storage and identity

- Room database: `tracker.db`, schema version 1. Exported schema is committed in `app/schemas/`. No destructive migration fallback is configured.
- Tables: catalogue metadata, cached plan assignments, participant profiles, session headers, immutable session-exercise snapshots, per-person active-session slots and local device/preferences metadata.
- Original ET-0 workbook/account preferences and probe-recovery journal are preserved when installing an update with the same package/signing key.
- Use stable Person names in the version 1.0 sheet: they currently define participant identity, normalised for case and whitespace. Conflicting spellings that would collapse to one ID are rejected. Renaming a person to a completely different name creates a new identity; a dedicated sheet-managed Person ID/rename migration is future work.
- Workout/Plan/Exercise IDs remain sheet-managed. New rows must have IDs before refresh succeeds. App-side assignment of missing IDs remains ET-4 work.
- App storage is excluded from backup and device transfer. Install updates over the existing app; uninstalling or clearing storage removes this phone's local sessions.

## Build and install

From the project root, on Windows PowerShell:

```powershell
.\gradlew.bat :sheets-core:test :workout-core:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

The APK is `app\build\outputs\apk\debug\app-debug.apk`. Install it as an update using the same local debug key already registered with Google. The application ID remains `uk.co.pstesting.tracker`; version is `0.1.0-et1`, versionCode 2. The existing Android OAuth client is valid for the same package and signing certificate.

CI runs the same checks on Linux and Windows. Repository tests use isolated disk databases in short temporary directories, avoiding Windows native SQLite path limits while still checking close/reopen persistence. Their temporary files are removed after the database is closed.

## Acceptance on both phones

1. Install the update over ET-0. Confirm that the workbook link is retained, choose the Google account with Editor access to that workbook, and refresh workouts while online. Check the expected participant names, workout names, pairings and loads.
2. Disable internet. Select one person and start a workout. Check its exercise list and explicit combined/per-implement/per-side conventions.
3. Enter notes and choose Save and close. Force-stop/reopen the app or restart the phone, still offline. Resume and verify the same start time, notes and exercise list, with one active session for that person.
4. Select the other person on the same phone. Start their session and verify separate notes and starting loads. Finish one person's session and confirm the other's remains active.
5. While a session is active, change an existing starting load or exercise name in the test sheet. Restore internet and refresh. The active session must retain its original snapshot; a later new session should use the refreshed plan. Restore the test edit afterwards if needed.
6. Finish a session, restart offline and review it in Finished sessions. No session or set rows should have been uploaded to Sheets by these actions.
7. For consent rotation, use an account that needs to grant access (or revoke the app's grant first). Start an online operation and rotate while authorisation is pending. Consent should open on the current activity. Rotate again with consent already open; there must be one consent flow and one resulting operation. Cancelling must leave offline workouts and sessions available.
8. Try a refresh with an inaccessible workbook or no internet. Verify the previous cached plan and all local sessions remain available.

ET-1 was accepted by the user; per-device observations were not separately recorded. Automated tests use synthetic accounts/workouts and fake authorisation/Sheets responses; they do not authorise a real Google account.

## Next slices

ET-2 adds exercise selection/order, working sets, left/right results and one-phone gym entry. ET-3 adds previous-performance suggestions and progression. ET-4 adds the upload outbox, reconciliation, shared history and sheet ID assignment.
