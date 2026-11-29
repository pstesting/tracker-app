# Remaining exercise tracker work

ET-0 through ET-3a are accepted and merged. ET-4 delivers synchronisation and shared history; phone acceptance is pending. The working gym flow remains the basis for later UI changes.

| Phase | Scope |
| --- | --- |
| ET-3 | Previous actual results, 3 × 12 progression, configurable future increase, manual/fractional weight controls |
| ET-3a | Cancel an active workout and discard an unwanted session from the app without editing Sheets |
| ET-4 | Upload outbox, retry/reconciliation, shared history, workbook ID refresh and review views |
| UI phase | Dedicated layout and interaction changes; detailed scope and placement to be agreed |
| ET-5 | Gym trial on both phones, offline recording and one-phone sessions |

## Cancel and discard

Requested on 28 November 2026 and delivered in [ET-3a](ET-3a.md), before synchronisation. Cancel releases that participant's active-session slot without marking the workout completed. Discard removes an unwanted session through the app, without manual sheet edits. The other participant's session remains independent. Cancelled/discarded records are excluded from new progression calculations.

ET-3a distinguishes cancellation from finishing, explains retention/removal, confirms destructive discard and handles queued edits. [ET-4](ET-4.md) extends discard to uploaded data through a durable deletion/reconciliation flow; no manual sheet edit is needed.

## UI phase

A separate phase is reserved for the user's UI changes. Do not infer a redesign from the functional increments. Keep the data model, durable recording and progression independently tested so the presentation can be changed without changing recorded results.
