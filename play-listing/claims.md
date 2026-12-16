# Where each listing claim is in the code (Play build, Android)

Paths are under `android/app/src/main/java/com/ratchetwrench/app/` unless they start with `catalog/` or `android/`.

| Claim | Where |
|---|---|
| Kept on the phone, no account | `data/Backup.kt` (one database on the phone), D158 |
| VIN lookup and recalls need internet | `data/Nhtsa.kt` (vpic.nhtsa.dot.gov decode, api.nhtsa.gov recalls) |
| VIN scan: barcode or printed text | `ui/screens/VehicleScreens.kt` (barcode scanning), `camera/Camera.kt` + `domain/VinFinder.kt` (text recognition) |
| Door sticker fills tire sizes and pressures | `ui/screens/StickerScreen.kt`, `domain/StickerParser.kt` |
| Reminders by mileage, date or both (whichever comes first), own intervals | `ui/screens/ReminderScreen.kt` lines 113-114 |
| Service Board with recalls; Start job, timer, Done writes History and resets reminder | `ui/screens/BoardScreens.kt` (columns Coming up, Get parts, In progress, Done; header comment), `domain/JobTime.kt` |
| History: date, mileage, cost, parts used, notes, DIY or shop; photos and receipts | `ui/screens/EntryForm.kt` (sections Basic Details, Parts Used, Cost, DIY or Shop, Notes, Photos and Receipts) |
| Carfax import | `ui/screens/CarfaxScreen.kt`, `domain/CarfaxReader.kt` |
| Metrics: Records, Total spent, times done, average miles between, By category, By year, records behind the numbers | `ui/screens/MetricsTab.kt` (tiles lines 191-199, By category 209, By year 260, records 305) |
| Time on DIY jobs: hours, parts, shop would charge, you saved | `ui/screens/MetricsTab.kt` `DiyTimeCard` (366-383) |
| Advanced metrics sections | `ui/screens/alpha/AlphaTab.kt` line 257 (Overview, Spending, Workshop Time, Ownership Cost, Maintenance Intelligence, Knowledge Graph, Timeline, Components, Parts); cost per mile line 331; `AlphaMaint.kt` (recurring repairs), `AlphaParts.kt` (OEM vs aftermarket) |
| Manual specs with page, approved before saving | `domain/ManualSpecs.kt` (header), `ui/screens/ManualScreen.kt`; fields in `catalog/catalog.json` (oil_type, oil_capacity, coolant_type, oil/air/cabin filter parts, spark_plug_part, bulb_*, wiper_size_*, tire_size_*, battery_group, lug nut torque) |
| PDF reading needs Android 15; link or paste otherwise | `data/PdfText.kt` line 13, `ui/screens/ManualScreen.kt` line 3 |
| Service schedule by mileage and months, driving conditions | `domain/ScheduleReader.kt`, `domain/Schedule.kt` (CONDITIONS), `ui/screens/ScheduleUi.kt` |
| Schedule services added to Reminders and the Service Board | `data/Repository.kt` `addDueReminders` (line 335), D150 |
| Specs that are parts become parts | `data/Repository.kt` lines 71-80, `catalog/catalog.json` `spec_parts` |
| Basket shopping list | `ui/ShoppingUi.kt`, `ui/screens/ShoppingListScreen.kt` |
| Report PDF, four presets or custom sections, dates, photos, notes, documents | `ui/screens/ReportScreen.kt` (presets 162, range 85, documents 224-231), `report/LocalReport.kt`, presets in `android/app/src/main/assets/catalog.json` |
| Documents | `domain/Documents.kt` |
| Recalls | `data/Nhtsa.kt` line 158, `ui/screens/RecallsUi.kt` |
| Warranty with coverage bar | `ui/screens/WarrantyScreen.kt` (LinearProgressIndicator), `domain/Warranty.kt` |
| Back up and Restore | `data/Backup.kt`, `ui/screens/AccountScreens.kt` |
| Feedback & Support in Settings | `ui/screens/SuggestFeatureScreen.kt`, `ui/screens/BugReportScreen.kt` |
| Which features are Pro | D157 and the Pro marks in `domain/Walkthrough.kt`. **Not enforced in code yet:** `Pro.has` is only used for the walkthrough tags (`ui/ProUi.kt`, `ui/screens/WalkthroughScreens.kt`); the locks arrive with Play Billing. |
| Recalls shown on the Service Board | `ui/screens/BoardScreens.kt` line 118 |
| Hours worked per month on DIY jobs | `ui/screens/MetricsTab.kt` line 387 |
| Pro is $4.99, one time, no subscription, through Google Play | `domain/Walkthrough.kt` lines 33 and 43-45, D157 |
