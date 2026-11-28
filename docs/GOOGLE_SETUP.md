# Google authorisation setup

## Cloud project

1. Create/select a Google Cloud project and enable the Google Sheets API.
2. Configure Google Auth Platform branding, audience and data access. For personal Google accounts, use External with Testing status and add both intended account emails as test users. A Workspace-only Internal audience excludes personal accounts.
3. Declare `https://www.googleapis.com/auth/spreadsheets` for this connection prototype. The app explains this broader spreadsheet access before consent. It requests no general Drive scope, server auth code or refresh token.
4. Build the debug APK once with `./gradlew :app:assembleDebug` (Windows PowerShell: `.\gradlew.bat :app:assembleDebug`). Wait for this build to succeed before continuing. This creates the default local debug keystore if it does not yet exist; Google OAuth registration and a connected phone are not required to build the APK.
5. Run `./gradlew :app:signingReport` (Windows PowerShell: `.\gradlew.bat :app:signingReport`). Copy the **SHA1** from the **debug** variant. Register an **Android** OAuth client with package `uk.co.pstesting.tracker` and that SHA-1 fingerprint.
6. Install the locally built APK on both phones using the same persistent local debug key, or register a separate Android OAuth client for each actual package/certificate combination. Rebuilding on another PC or using an ephemeral CI key changes the fingerprint. Do not commit or share the private key.
7. Share the chosen ET-0 test workbook as Editor with each Google account that will run a write check. Ownership may remain with a different personal/work account. The original tracker and ET-0 test copy have independent sharing.

Device-only `AuthorizationClient` access does not need a web client, backend secret, server OAuth exchange or Firebase configuration. The Android package and certificate registration identify the app. The Google account selected on the phone must have workbook access; it is separate from the participant being recorded.

## On the phones

Open Google connection in Tracker App, paste the structured workbook link and choose the intended account. Use Refresh workouts for offline use to cache the validated plan and both participant profiles. Check read access and the temporary write/cleanup check remain available for diagnostics; only run the temporary write check against the test copy. Google consent is requested when an online operation needs it.

The test copy and original tracker have independent sharing. A work-owned test workbook must be shared with the personal Google account selected on the phone if that is the account you authorise. Cloud project ownership and inclusion on the OAuth test-user list do not themselves grant workbook access.

The prototype intentionally uses the spreadsheets scope to prove access to an existing shared workbook selected by pasted link. A pasted ID alone does not grant `drive.file` access. Before finalising ET-4, assess a supported per-file picker/grant route with `drive.file` on both phones, or deliberately retain/document spreadsheets access for the personal app. This prototype does not claim a file-scoped grant.

Tokens live only in memory during a check. Every new check asks AuthorizationClient for current authorisation; denied, expired or revoked access requires reconnecting. Do not paste access tokens into the app, source, chat, issues or logs.

## Troubleshooting

| Symptom | Check |
| --- | --- |
| `signingReport` says `Missing keystore` | Run `:app:assembleDebug` successfully on this computer first, then rerun `:app:signingReport`. The report task can finish with `BUILD SUCCESSFUL` while still reporting that a keystore is absent. |
| Consent fails immediately | Exact application ID and SHA-1; correct Cloud project and Android client; Google Play services available |
| Account cannot authorise | External test audience, named test users and any Workspace admin restrictions |
| HTTP 403 | Sheets API enabled; requested scope granted; chosen account has Editor sharing |
| HTTP 404 | Correct workbook link and selected account's access |
| Unsupported schema | Use the structured ET-0 test workbook, not the original wide-format tracker |
| Temporary check unresolved | Use Recover temporary tab; inspect the recorded workbook/title if cleanup remains uncertain |

See [device checklist](DEVICE_CHECKLIST.md).

## Primary documentation

- [Android Google-data authorisation](https://developer.android.com/identity/authorization)
- [AuthorizationRequest account selection](https://developers.google.com/android/reference/com/google/android/gms/auth/api/identity/AuthorizationRequest.Builder)
- [Google API Android client identity](https://developers.google.com/android/guides/client-auth)
- [Google Sheets scopes](https://developers.google.com/workspace/sheets/api/scopes)
- [Sheets batch updates](https://developers.google.com/workspace/sheets/api/reference/rest/v4/spreadsheets/batchUpdate)
