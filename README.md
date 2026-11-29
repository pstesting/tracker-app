# Tracker App

Android workout tracker for two participants, with offline session recording and Google Sheets as the shared review record.

## Current slice: ET-4 Sheets sync and shared history

ET-0 through ET-3a are accepted and merged. ET-4 queues finished/cancelled workouts for verified Sheets upload, reconciles interrupted requests, imports the other phone's history and extends discard to shared data. It also assigns missing workout IDs and creates current-history review views. See [ET-4 setup, build and phone checks](docs/ET-4.md).

Enable sync for the chosen workbook in Google Sheets connection. Pending uploads run while the app is open and online; use Sync now to refresh incoming history. Active workouts stay on their recording phone. Imported visits are read-only; discard shared visits on their recording phone. Cancelled/deleted sessions do not drive new progression suggestions, and existing suggestions remain frozen. Room upgrades preserve earlier data. The dedicated UI phase remains in [the roadmap](docs/ROADMAP.md).

## Google connection

This first increment establishes the Android project and the version 1.0 workbook contract. It provides:

- Explicit Google account selection, separate from the workout participant.
- Google Identity Services authorisation when a connection check is requested.
- A read check for the structured ET-0 workbook, including headers, stable IDs, numeric loads and per-side conventions.
- A temporary-tab write/read/delete check using synthetic results only.
- Durable recovery identifiers, ownership checks and verified cleanup after an interrupted request.

Refreshing the workout cache and running connection checks require internet. Starting, recording sets, saving, resuming and finishing cached sessions work offline. The temporary connection probe still does not write session-history tables.

## Build and run

Open this folder as a Gradle Android project in Android Studio, with JDK 17 or 21, Android SDK platform 36 and Build Tools 35.0.0. IntelliJ IDEA with compatible Android support can also open it.

```bash
./gradlew :sheets-core:test :workout-core:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
./gradlew :app:signingReport
./gradlew :app:installDebug
```

On Windows PowerShell, use `.\gradlew.bat` in place of `./gradlew`. The Gradle wrapper downloads Gradle 8.13 and verifies its pinned SHA-256. The app package is `uk.co.pstesting.tracker`, with minimum Android 9 (API 28).

Complete [Google setup](docs/GOOGLE_SETUP.md) before the phone's authorisation check. No OAuth secret or `google-services.json` is needed for this device-only authorisation flow.

Paste the ET-0 **test** workbook link into the app; workbook IDs and account details are runtime settings. Use the separately prepared ET-0 workbook containing the versioned `Guide`, `WorkoutPlan`, `Sessions`, `SessionExercises` and `Sets` tabs. The original wide-format tracker is not the connection-probe target.

## Structure

| Path | Purpose |
| --- | --- |
| `app/` | Compose workout/connection screens, Room storage, retained consent flow and private recovery storage |
| `workout-core/` | Workout definitions, progression/decimal controls, set-entry validation and resolution handoff state |
| `sheets-core/` | JVM-testable workbook validation, stable IDs, immutable sync journals and temporary-tab probe |
| `contract/sheets-schema.json` | Shared headers, field mappings and enum definitions; no personal records |
| `docs/ET-0.md` | Confirmed requirements, increment boundaries and verification status |
| `docs/DEVICE_CHECKLIST.md` | Both-phone checks, cancellation, interrupted uploads and recovery |

No workbook URLs, personal workout data, access tokens or signing keys are included. Keep local exports/configuration in ignored `private/` files. Do not attach personal workbook data to public issues or CI logs.

## Verification

Linux and Windows CI run the core JVM tests, Room/migration, two-phone sync, Compose entry, ViewModel save-ordering and authorisation regression tests under Robolectric, Android lint and debug assembly. Robolectric tests target API 28 and run on JDK 17. The first test run downloads its Android runtime. ET-4 phone acceptance remains a manual check; transport doubles cannot prove live Google consent or calculated Sheets views.

See [device checklist](docs/DEVICE_CHECKLIST.md) for remaining acceptance checks.
