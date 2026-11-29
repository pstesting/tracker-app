# ET-3: previous performance and weight progression

Accepted and merged by the user on 29 November 2026. Current cancellation/discard behaviour and upgrade checks are in [ET-3a](ET-3a.md).

## Delivered behaviour

Starting a new session now saves one suggestion for each exercise, alongside its frozen workout plan. Reopening, rotating, saving sets, refreshing Sheets or changing the future increase does not recalculate that suggestion. Existing ET-1/ET-2 sessions keep their original starting load during upgrade. Suggestions create no actual set results and never prefill repetitions.

The exercise screen shows the suggested load, its reason, the source visit time and expandable previous results. Untouched set inputs start at the suggestion. Existing saved sets, including explicit blank fields, keep their actual values. Use suggestion is an explicit override for the current set only.

## History and the progression rule

History comes from locally stored, finished sessions, including sessions awaiting future upload. It is scoped to the same workbook, participant, stable Exercise ID and load convention: weight basis, equipment, equipment count and repetition mode. Exercise renames or use in another workout do not break a matching stable ID. Different people, workbooks and conventions never share suggestions. Until ET-4, each phone only knows its own results.

The latest matching finished visit is used. A newer incomplete/skipped exercise is not bypassed to reuse an older qualifying visit. Results from an active/cancelled visit are excluded. The suggestion records source IDs/time, previous result text, reason and the applied increase so it remains auditable.

| Previous result | New session suggestion |
| --- | --- |
| No matching history | Workout plan starting load |
| Three confirmed working sets at 12+ reps at one load, automatic 3 × 12 mode | Actual load plus the configured increase |
| Per-side exercise | All six Left/Right rows must meet that rule at the same load |
| Consistent recorded load but partial, unfinished or lower-rep results | Repeat that actual load without increasing |
| Mixed confirmed working loads | Plan starting load, with a reason to review the previous results and choose manually |
| Skipped exercise or no confirmed working load | Plan starting load, with an explanatory reason |
| Manual progression | Repeat the consistent previous actual load; choose changes manually |
| Bodyweight | Zero external load, manual progression |

Automatic progression requires both the current and source exercise to use three sets, target 12 and 3 × 12 progression, with the source exercise completed in a finished session. Every required set/side must be confirmed, contain weight/reps and have at least 12 reps. Missing sides, duplicates, extra working sets, drafts, blank values and unequal loads cannot qualify. Warm-ups do not substitute for working sets or affect their common load. Completing a visit with other skipped exercises does not invent results for those exercises.

The calculation always uses actual set loads. If a suggestion of 11 kg was offered but three sets were actually completed at 8 kg, the following suggestion is 9 kg with a 1 kg increase. It does not become 12 kg by repeatedly increasing the old suggestion.

## Weight controls and future increase

- Each set/side has -1, +1, +2 and +5 kg controls and direct fractional input. A distinct custom positive increment also appears when configured. Decimal arithmetic avoids accumulated rounding drift. Controls cannot make a load negative, and bodyweight increment buttons are disabled.
- Controls use the current entered weight, keep that row's repetitions/notes and never copy to another side, set or participant. Edits save as unfinished; Save set confirms the result.
- Future increase (kg) accepts a finite positive fractional value. Save future increase stores a local override for this participant/exercise/workbook/convention. It applies when future sessions start and does not change current suggestions or actual results.
- Use plan default increase removes the local override. Future sessions follow the cached sheet-managed default again. An app override takes precedence over sheet default changes until removed. Preferences are local to the phone in ET-3.

## Upgrade, build and checks

Room schema version 3 adds frozen suggestion/source fields and local progression preferences. Explicit 1 → 2 → 3 and 2 → 3 migrations preserve cached plans, active/completed sessions, set IDs/values/statuses/revisions, exercise/session/set notes, training associations and device identity. Old active sessions are not retroactively progressed. Install over the existing app with the same signing key; uninstalling or clearing storage removes local records.

Before merge, use `feature/et-3-progression`; after merge, pull `main`. From the project root in Windows PowerShell:

```powershell
.\gradlew.bat :sheets-core:test :workout-core:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

The APK remains `app\build\outputs\apk\debug\app-debug.apk`. Version is `0.3.0-et3`, versionCode 4. The package and Google OAuth signing requirements are unchanged. Linux and Windows CI run the same checks.

## Phone acceptance

Use the test workbook and keep personal evidence private.

1. Upgrade over ET-2 with active and finished sessions. Check their actual sets, blanks/zeroes, notes and Train together associations. Resume an old session: the original starting load remains, with an upgrade explanation.
2. Offline, finish a test session with three confirmed sets of 12+ at one load. Start the next session: check actual load plus the configured increase and inspect previous results. For unilateral work, all six side rows must qualify.
3. Rotate, reopen, force-stop/restart and refresh the plan. Verify the current session's suggested weight/source/reason stay fixed and saved sets remain untouched.
4. Override the suggested load, finish three qualifying sets and start another session. The next suggestion must use the actual override rather than the old suggestion.
5. Repeat with one set at 11 reps, a missing side, a draft, unequal loads, a skipped exercise and an incomplete visit. Check the explanation and verify there is no automatic increase. Explicit 0 reps is a real failed attempt, not a missing value.
6. Try -1/+1/+2/+5 and a direct fractional load. Check that only that set/side changes, repetitions/notes stay intact, negative loads are blocked and Save set is required to reconfirm an edited result.
7. Save a fractional future increase such as 0.25 kg. The current suggestion must stay fixed. After actual qualifying work, the next session must use that increment. Restart to verify the preference persists. Use plan default increase to remove the override, then verify a later session follows the sheet's default again.
8. Train together with different histories/loads/increases. Switch participants and check their suggestions and actual results stay separate. A bodyweight/manual exercise must not receive an automatic increase.
9. No session results are uploaded by this slice. A different workbook or fresh second phone should fall back to its matching local history or plan, rather than borrowing unrelated results.

ET-3 tests were reported passed by the user; individual per-device observations were not separately recorded. Automated checks cover the rule and its exclusions, decimal controls, history scoping, frozen/restarted suggestions, actual-load overrides, preference reset/rollback, preserved legacy data and Compose interactions.

## Follow-on work

[ET-3a](ET-3a.md) delivers cancel/discard; [the roadmap](ROADMAP.md) retains ET-4 synchronisation. The dedicated UI phase is reserved separately; no wider redesign is included here.
