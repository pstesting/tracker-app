# Remaining exercise tracker work

ET-0 through ET-3a are accepted and merged. ET-4 delivers synchronisation and shared history; phone acceptance is pending. The Android UI implements the reviewed dark-mode workout design.

| Phase | Scope |
| --- | --- |
| ET-3 | Previous actual results, 3 × 12 progression, configurable future increase, manual/fractional weight controls |
| ET-3a | Cancel an active workout and discard an unwanted session from the app without editing Sheets |
| ET-4 | Upload outbox, retry/reconciliation, shared history, workbook ID refresh and review views |
| UI phase | Dark workout and history screens, inline entry, shared finish and Google Sheets settings |
| ET-5 | Gym trial on both phones, offline recording and one-phone sessions |

## Cancel and discard

Requested on 28 November 2026 and delivered in [ET-3a](ET-3a.md), before synchronisation. Cancel releases that participant's active-session slot without marking the workout completed. Discard removes an unwanted session through the app, without manual sheet edits. The other participant's session remains independent. Cancelled/discarded records are excluded from new progression calculations.

ET-3a distinguishes cancellation from finishing, explains retention/removal, confirms destructive discard and handles queued edits. [ET-4](ET-4.md) extends discard to uploaded data through a durable deletion/reconciliation flow; no manual sheet edit is needed.

## UI phase

The workout screen uses one working weight per exercise and individual rep fields for each set and side. Shared visits can finish independently or together. Verify the layout, numeric keyboard and account picker during the ET-5 gym trial on both phones.
