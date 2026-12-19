# Google Play store listing (Play build, `com.dsmlabs.ratchetwrench`)

Draft copy and graphics for Play Console > Grow users > Store presence > Main store listing. Nothing here is published by itself; paste and upload by hand.

| Play field | Limit | What to paste or upload |
|---|---|---|
| App name | 30 characters | `Ratchet Wrench` |
| Short description | 80 characters | contents of `short-description.txt` (76) |
| Full description | 4,000 characters | contents of `full-description.txt` (about 3,510) |
| App icon | 512 x 512 PNG, 32-bit, up to 1 MB | `icon-512.png` (from the launcher icon; Play rounds the corners itself) |
| Pro product icon (`pro_unlock`) | 512 to 1080 px square, 32-bit PNG, no text | `pro-icon-1080.png` |
| Feature graphic | 1024 x 500 PNG or JPEG, no transparency | `feature-graphic-1024x500.png` |
| Phone screenshots | 2 to 8, 16:9 or 9:16, 320 to 3840 px | the 8 rendered screenshots in the project's `play-screenshots/` folder (list below) |
| Category | | Auto & Vehicles |
| Contact email | | your support email (required) |
| Privacy policy | | URL required (the app uses the camera and optional crash reports) |

## Notes on the copy
- `claims.md` shows where each claim is in the code.
- It describes only what the Play build does today. Pulse, Sauron by name, and computer sync are left out (sync needs the computer app). Each Pro feature is marked "(Pro)" in the text.
- Pro is stated as $4.99, one time, matching the walkthrough. If the Play Billing price changes, change it here too.
- The free version holds one vehicle; "Two or more vehicles" is listed under Pro.
- "Carfax" names the report the app reads. If Play objects to the trademark, change it to "vehicle history report".
- No ranking words ("best", "#1"), prices or calls to action, which Play's metadata policy rejects.

## Phone screenshots (upload in this order)
Rendered from the app's real screens at 1080 x 1920 (sample 2019 Toyota 4Runner, Pro unlocked), in the project's `play-screenshots/` folder:
1. `1-garage.png`: Garage with a car and a motorcycle
2. `2-reminders.png`: Reminders
3. `3-service-board.png`: Service Board with a job timer running
4. `4-history.png`: History
5. `5-metrics.png`: Metrics
6. `6-sauron.png`: Sauron (advanced metrics, Pro)
7. `7-parts.png`: Parts with part numbers
8. `8-basket.png`: Basket

Extras, not uploaded by default: `extras/specs.png`, `extras/recalls.png`.

## Sources
- `src/icon.svg`: the launcher glyph (`brand/logo-mark.svg`) on the launcher orange `#EA580C`, glyph enlarged for the store.
- `src/feature.html`: the feature graphic, using the app's fonts (Geologica, IBM Plex Sans) and the dark window color `#0B1120`. Rendered with Playwright at 1024 x 500.
