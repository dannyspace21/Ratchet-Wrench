# Quick Log and the sectioned Add Service form: usability findings (issue #81)

## What was tested, and what was not

The issue asks for validation against real receipts for several vehicles. No real receipts were available, and none were invented.
What was tested instead:

- The scenarios the issue lists, as automated cases on the web (`tools/ui_test.cjs`) and on the phone (`ScreensTest.kt`):
  a simple job (oil filter), two services in one visit (oil filter and tire rotation, DIY and Shop), a brake job with itemised
  parts, labor and an "other" fee, an ownership expense, a record with free-text parts from the old form, and a record with
  very little information (service, date and mileage only).
- The shared rules (`catalog/quick_log_tests.json`): the automatic total, the "lines disagree with the total" flag and the Quick Log
  row, checked by `web/tests/quick_log.test.mjs` and `QuickLogTest.kt`.
- Existing records: opening and editing old entries (with and without parts, with a breakdown, with free-text "Parts used") on both platforms.
- The test garage in the automated suites (a car and several records); no motorcycle or multi-vehicle receipts.

Still open: receipts from several real vehicles (cars, a motorcycle, a shop invoice with itemised lines). Send redacted copies and they
will be added as cases.

## Findings

- A routine job needs: a service, a date, a mileage (all prefilled except the service), a cost. Quick Log asks for exactly that and
  saves one ordinary record, the same as the full form does.
- Two services in one visit are two ordinary records. Costs are entered per service, so the visit total is never counted twice.
  Photos and receipts go to the service they belong to.
- A total typed over the breakdown is allowed; the form shows the lines' sum with a "Use $X" button instead of choosing silently.
- The Parts amount follows the listed parts' prices until it is typed by hand.
- Old records open with every section that holds data already expanded; the free-text parts line is kept and editable.
- Nothing in the database or the sync changed, so existing data needs no migration.
- A long list of types in the picker was slow to draw all at once on the phone; it now draws only the rows on screen.

## Known limits

- The Quick Log row is saved on the account and synced between the web app and the phone (D117).
- Photos and receipts of a record being edited are added to it as before; several services are added to an old record as new records.
