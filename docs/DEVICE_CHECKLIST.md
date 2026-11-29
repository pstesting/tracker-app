# ET-0 device acceptance

Accepted by the user on 28 November 2026 after correcting access to the work-owned test workbook from the selected personal Google account. Individual per-device observations were not separately recorded. The table below is retained as the original checklist; current ET-3a acceptance steps are in [ET-3a](ET-3a.md).

Use the separately prepared ET-0 test copy. Do not put personal workbook IDs, account emails or workout results in this public repository's test reports/issues.

| Check | Galaxy S23 Ultra | Pixel 8 Pro |
| --- | --- | --- |
| Locally signed debug APK installs and launches | Not separately recorded | Not separately recorded |
| Choose the intended personal/work Google account | Not separately recorded | Not separately recorded |
| Accept spreadsheet consent; read check validates the expected exercise count | Not separately recorded | Not separately recorded |
| Temporary write/read passes, including numeric weights and both sides | Not separately recorded | Not separately recorded |
| Temporary tab removed and deletion confirmed; no history rows created | Not separately recorded | Not separately recorded |
| Cancel account selection/consent; app remains usable and makes no write | Not separately recorded | Not separately recorded |
| Revoke access in Google account settings, then reconnect | Not separately recorded | Not separately recorded |
| Rotate/background during consent and check; no duplicate check starts | Not separately recorded | Not separately recorded |
| Interrupt connectivity during write; resolve owned tab through recovery | Not separately recorded | Not separately recorded |
| Restart/force-stop during an unresolved check; recovery record survives | Not separately recorded | Not separately recorded |

1. Build locally after registering the debug signing SHA-1. Use that same APK on both phones if sharing the signing identity.
2. Share the ET-0 test workbook with the accounts selected on those phones. Start with a read check and compare the exercise count with the workbook.
3. Run one temporary write check at a time initially. Confirm the success message includes verified cleanup. Inspect the workbook's empty session-history tables.
4. Cancel consent on an account that has not already granted access, or revoke access first in the account's third-party-app settings. Confirm the app reports cancellation without starting a Sheets check.
5. During a temporary write check, disable connectivity or force-stop the app. Reopen, choose the same authorised account and use Recover temporary tab. If the tab is not observed, inspect the recorded workbook/title before explicitly clearing the recovery record. A request whose response was lost may complete later.
6. Record pass/fail notes privately. ET-0 has been accepted by the user; retain future per-device results privately.

ET-1 was accepted and merged by the user on 28 November 2026. ET-2 adds local set capture, exercise selection/skips and one-phone Train together, with a versioned database migration. ET-2 was accepted and merged by the user. ET-3 tests passed and were merged on 29 November 2026. Current [ET-3a phone acceptance](ET-3a.md#phone-acceptance) remains pending. Synchronisation and the separate UI phase are tracked in the [roadmap](ROADMAP.md). Session uploads follow in ET-4.
