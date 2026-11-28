# Remaining exercise tracker work

ET-0, ET-1 and ET-2 are merged. ET-3 delivers frozen previous-performance suggestions, progression and manual weight controls. The working gym flow remains the basis for later UI changes.

| Phase | Scope |
| --- | --- |
| ET-3 | Previous actual results, 3 × 12 progression, configurable future increase, manual/fractional weight controls |
| ET-3a | Cancel an active workout and discard an unwanted session from the app without editing Sheets |
| ET-4 | Upload outbox, retry/reconciliation, shared history, workbook ID refresh and review views |
| UI phase | Dedicated layout and interaction changes; detailed scope and placement to be agreed |
| ET-5 | Gym trial on both phones, offline recording and one-phone sessions |

## Cancel and discard

Requested on 28 November 2026 and deliberately reserved for ET-3a, before synchronisation. Cancel should release that participant's active-session slot without marking the workout completed. Discard should remove an unwanted session through the app, without manual sheet edits. The other participant's session must remain independent, and cancelled/discarded sessions must not drive progression.

ET-3a should distinguish cancelling from finishing, explain what is retained/removed, confirm destructive discard, and handle queued edits. ET-4 must extend discard to any already-uploaded data through its own deletion/reconciliation flow; editing the sheet manually is not the intended workflow.

## UI phase

A separate phase is reserved for the user's UI changes. Do not infer a redesign from the functional increments. Keep the data model, durable recording and progression independently tested so the presentation can be changed without changing recorded results.
