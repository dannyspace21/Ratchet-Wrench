# Google Play store listing (Play build, `com.dsmlabs.ratchetwrench`)

Draft copy and graphics for Play Console > Grow users > Store presence > Main store listing. Nothing here is published by itself; paste and upload by hand.

| Play field | Limit | What to paste or upload |
|---|---|---|
| App name | 30 characters | `Ratchet Wrench` |
| Short description | 80 characters | contents of `short-description.txt` (78) |
| Full description | 4,000 characters | contents of `full-description.txt` (about 3,510) |
| App icon | 512 x 512 PNG, 32-bit, up to 1 MB | `icon-512.png` (from the launcher icon; Play rounds the corners itself) |
| Feature graphic | 1024 x 500 PNG or JPEG, no transparency | `feature-graphic-1024x500.png` |
| Phone screenshots | 2 to 8, 16:9 or 9:16, 320 to 3840 px | take them on a phone with the Play build (list below) |
| Category | | Auto & Vehicles |
| Contact email | | your support email (required) |
| Privacy policy | | URL required (the app uses the camera and optional crash reports) |

## Notes on the copy
- `claims.md` shows where each claim is in the code.
- It describes only what the Play build does today. Pulse, Sauron by name, and computer sync are left out (sync needs the computer app). Each Pro feature is marked "(Pro)" in the text.
- Pro is described as a one-time purchase in the present tense, without a price, since Play shows "In-app purchases" and the price comes from Play Billing.
- The free version holds one vehicle; "Two or more vehicles" is listed under Pro.
- "Carfax" names the report the app reads. If Play objects to the trademark, change it to "vehicle history report".
- No ranking words ("best", "#1"), prices or calls to action, which Play's metadata policy rejects.

## Phone screenshots to take (in this order)
Use a vehicle with real-looking data, light or dark theme throughout (pick one).
1. Garage with a vehicle in it
2. Vehicle home page (mileage, what's due)
3. Reminders list with items due by miles and by date
4. Service Board with a job running (timer showing)
5. History with several service records
6. Metrics (cost per mile, spending by category)
7. VIN scanner reading a VIN
8. Parts or Basket with part numbers

## Sources
- `src/icon.svg`: the launcher glyph (`brand/logo-mark.svg`) on the launcher orange `#EA580C`, glyph enlarged for the store.
- `src/feature.html`: the feature graphic, using the app's fonts (Geologica, IBM Plex Sans) and the dark window color `#0B1120`. Rendered with Playwright at 1024 x 500.
