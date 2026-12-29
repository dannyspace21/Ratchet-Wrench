# Ratchet Wrench — Decisions

Every significant choice made while building Ratchet Wrench, and why. Written for a non-programmer: each entry says what was picked, what the alternatives were, and the reason.

---

## Architecture

### D1. Server language and framework: Python + FastAPI
- **Chosen:** Python 3.15 with FastAPI.
- **Why:** FastAPI is one of the most widely used, actively maintained Python web frameworks. It validates every request automatically and generates the browsable API documentation the brief asks for. Python lets the server reuse mature libraries for images (Pillow), PDFs (pypdf, fpdf2) and password hashing (argon2-cffi).
- **Alternatives:** Node.js/Express (more dependencies for the same features), Go (fewer ready-made PDF/image libraries).

### D2. Database: SQLite (one file)
- **Chosen:** SQLite, stored in the Docker volume at `/data/ratchet-wrench.db`.
- **Why:** For one household's vehicles, SQLite is fast and reliable, needs no separate database server, and backing up means copying one file. WAL mode, foreign keys and a busy timeout are turned on.
- **Alternative:** PostgreSQL. It's more to run, update and secure, and has no benefit at this scale. The code uses SQLAlchemy, so switching later is a small change.
- **Schema changes:** tables are created automatically on start. If a future version changes tables, add Alembic migrations then (not needed for v1).

### D3. Web app: plain HTML/CSS/JavaScript with **zero** third-party JS libraries
- **Why:** This removes the largest supply-chain risk in web development (hundreds of npm packages). There's no build step, and the strict Content-Security-Policy (`script-src 'self'`) can be kept. The UI is a small single-page app using hash routes (`#/vehicles/…`).
- **Only exception:** Swagger UI (`swagger-ui-dist`, Apache-2.0), used for the login-protected API docs page. It is pinned, lock-filed, audited and copied into the server, so it never loads from a CDN.

### D4. Login tokens: random opaque tokens stored as SHA-256 hashes (not JWT)
- **Why:** Tokens can be revoked instantly (logout, password change), no signing secret has to be managed, and a stolen database can't be used to log in. Tokens expire after `RW_TOKEN_TTL_HOURS` (default 30 days).
- **Web:** token in an `HttpOnly; Secure; SameSite=Strict` cookie, plus a double-submit CSRF token header on every change.
- **Android:** the token comes back in the login response and is stored encrypted with an Android Keystore key.

### D5. Password hashing: Argon2id (argon2-cffi defaults, RFC 9106 profile)
- **Why:** Argon2id is the algorithm OWASP recommends first. Old hashes are re-hashed automatically if the parameters change.

### D6. Login protection
- Per-account lockout: 5 wrong passwords lock the account for 15 minutes.
- Per-IP rate limit: 10 login attempts per minute.
- The same error appears for "unknown user" and "wrong password", and the server spends the same time on both, so attackers can't discover usernames.
- All limits can be changed in `.env`.

### D7. Users and access control
- Multiple accounts are supported. The first admin is created from `.env`, and admins can create more users.
- Every record has an `owner_id`. Every query is filtered by it, and someone else's record answers "404 Not found", never "403 Forbidden", so IDs can't even be confirmed.

### D8. Sync design (offline phone)
- UUIDs for all IDs. `created_at`/`updated_at`/`deleted_at` on every record. Soft deletes.
- `updated_at` = when the user edited it, used for "newest edit wins". `server_modified_at` = when the server stored it, used by `GET /api/sync?since=`. Keeping these separate means a phone with a wrong clock can't hide changes from other devices. Future timestamps are clamped to "now + 1 minute".
- `next_since` overlaps by 5 seconds, so writes that commit during a sync are never missed. Records are idempotent, so repeats are harmless.
- Photos upload separately in the background (`POST /api/attachments` with a phone-chosen UUID, which makes retries safe).

### D9. Money stored as whole cents (integers)
- **Why:** This avoids rounding errors (e.g. $0.10 + $0.20 ≠ $0.30 in floating point).

### D10. Maintenance vs. repair
- A single `entries` table with `kind = maintenance | repair`. They are shown with different colors and badges, can be filtered separately, and are totaled separately in the report.

## Features

### D11. VIN decoding through the server (not directly from the phone)
- The NHTSA vPIC API is called by the server, so the documented list of outbound connections stays in one place.
- A VIN is checked with the official check-digit formula first. European vehicles (including many motorcycles) don't always use the check digit, so a mismatch is a warning, not an error.
- Only fields NHTSA actually returns are offered, labelled "From VIN". Nothing is guessed. For example, NHTSA does not provide oil type, so it stays blank.
- **Paid spec API:** there's a plug-in interface (`SpecProvider` in `server/app/vin.py`) switched on by `RW_VIN_SPEC_PROVIDER`/`RW_VIN_SPEC_API_KEY`. None is bundled, because no specific provider was chosen.

### D12. Door-sticker text recognition
- **Android:** Google ML Kit on-device text recognition, *bundled* model (works offline, nothing leaves the phone).
- **Web uploads:** Tesseract OCR from Debian's official package, running inside the server container. Tesseract only ever receives a grayscale PNG that Pillow freshly regenerated, never the uploaded file, and it runs with memory/CPU limits (see SECURITY.md for the unfixed Debian CVEs).
- **Parsing:** one set of conservative rules, written in Python (`sticker_parser.py`) and mirrored in Kotlin (`StickerParser.kt`), tested against the same sample text. VINs must pass the check digit. Separate words are never glued together to "find" a VIN (a test caught this producing a fake VIN).
- Every field goes to a review screen (confirm, edit or reject) before it is saved as "From door sticker".
- Sticker photos are saved to the vehicle (category `sticker`).

### D13. Optional AI vision for stickers: Anthropic Claude API, off by default
- **Model:** `claude-opus-5-5` (the current default Claude model; changeable with `RW_AI_VISION_MODEL`).
- **Library:** Anthropic's official Python SDK (`anthropic`). It is used instead of hand-written HTTP because the official SDK is the supported, maintained way to call the API. It is imported only when the mode is used.
- **Requirements to turn it on:** `RW_AI_VISION_ENABLED=true` AND an API key. The app shows a clear warning that the photo is sent to a third party.
- **How it's called:** structured JSON output (a schema with only the sticker field names), low effort (simple transcription), and server-side refusal fallback (`fallbacks: "default"`) so a rare false-positive refusal is retried on a fallback model automatically.
- The answer is validated (known keys only, short strings) and still goes through the human review screen.

### D14. Carfax import
- The PDF text is extracted by pypdf in a separate, sandboxed process with memory, CPU and time limits and a page limit (60 pages for Carfax).
- Records are split at dates and typed by keyword. "Title issued / offered for sale"-style rows are proposed as *not suggested*.
- Costs are never invented (Carfax has none).
- The user reviews every row before saving. The original PDF is kept on the vehicle.

### D15. Manufacturer links (parts store and owner portal)
- These are a fixed list of links per make in `catalog/build_catalog.py`. There is no scraping.
- Where we couldn't confirm a parts store run by the manufacturer itself (Acura, Honda, Kia, Hyundai), the parts link falls back to the owner portal, never to a dealer site.
- Every vehicle can override both links.
- **Caveat:** the links could not be checked live from the build environment (no general web access). Verify them once and adjust the catalog if any have moved.

### D16. Reminder logic
- "Whichever comes first": due at `last mileage + N` miles OR `last date + M months`.
- "Due soon" means within 500 miles or 30 days.
- Logging a maintenance entry of the same type moves matching reminders forward automatically (only if that entry is newer).
- Month arithmetic is calendar-correct (Jan 31 + 1 month = Feb 28/29).

### D17. Alerts: no email
- **Android:** local notifications computed on the phone (WorkManager), which work offline.
- **Server:** optional ntfy push. A background task runs every `RW_REMINDER_CHECK_MINUTES`, and only if `RW_NTFY_URL` is set. Re-notifications are limited to once every 3 days per reminder and status.
- An optional ntfy container is included in `docker-compose.yml` (profile `ntfy`).

### D18. History report PDF: fpdf2
- fpdf2 is maintained, pure Python, and can draw our SVG icons directly.
- Built-in fonts are Latin-1 only, so other characters are replaced (e.g. "—" → "-"). This avoids bundling a font file.

### D19. Uploads
- **Allowed types:** JPEG, PNG, HEIC and PDF, detected by magic bytes. Pillow's decoder must agree with the detected type.
- **Images** are re-encoded from pixels only. This removes EXIF/GPS/comments and anything appended after the image. HEIC is converted to JPEG for browser compatibility, and PNG stays PNG.
- **Limit on image size:** 60 megapixels (decompression-bomb protection). Size limits come from `.env`.
- **PDFs** are opened only in the sandboxed helper. They are served as downloads (`Content-Disposition: attachment`) so a browser PDF viewer never runs embedded content.
- Files get random names (`<32 hex>.jpg`), are stored under `/data/uploads` (outside the web root) with 0600 permissions, and are never executed.
- Deleting an attachment erases the file immediately.

### D20. Seed data
- Your five vehicles. The model years for the Lexus cars and the Ducati weren't given, so they're left blank. Only the 2014 Kia Forte has a year.
- Specs were added only where certain for every model year (e.g. RC F = 5.0 L V8, Monster 696 = 696 cc twin), and even those are labelled "Unverified".
- One sample part number, marked "Sample data — verify fitment".
- The photos are simple drawn illustrations, not real photos.

## Supply chain & tooling

### D21. Exact pins and hash-locked installs
- `server/requirements.in` lists the direct dependencies. `server/requirements.txt` is the full lock with SHA-256 hashes, generated by `uv pip compile --generate-hashes`.
- Docker installs with `--require-hashes --only-binary=:all:`, so only those exact pre-built files are accepted and no build scripts run.
- **Why requirements.txt rather than .lock:** it is the standard pip-tools name, which OSV-Scanner, pip-audit and Dependabot all recognize. An earlier `requirements.lock` name was silently skipped by OSV-Scanner.

### D22. Docker base image: `python:3.15.2-slim-trixie`, pinned by digest
- This is the official Python image, the latest stable Python, and the minimal "slim" variant. `apt-get upgrade` runs at build time to pull in Debian security fixes released after the image.
- The container runs as uid 10001 with a read-only root filesystem, all Linux capabilities dropped, `no-new-privileges`, and memory and process limits (docker-compose.yml).

### D23. npm install scripts disabled
- `swagger-ui-dist` depends on `@scarf/scarf`, an install-time download-analytics package. `tools/vendor/.npmrc` sets `ignore-scripts=true`, so it never runs. The copied browser files contain no Scarf code (verified with grep).
- Swagger UI's online validator badge is switched off (`validatorUrl: null`). The page's CSP would block it anyway.

### D24. Security scanners and how they ran in the build sandbox
- **Scanners:** pip-audit, npm audit, OSV-Scanner (offline database mode), Trivy (image and config), Semgrep (security rule folders from the official `semgrep/semgrep-rules` repository) and Gitleaks.
- The build environment blocked semgrep.dev and api.osv.dev, so Semgrep used a local clone of the official rules and OSV-Scanner used its downloadable offline database. On your machine the script uses the online registries by default.
- Semgrep runs with `--metrics=off` (no telemetry).

### D25. GitHub Actions pinned to commit SHAs
- CodeQL (`security-extended` queries; Python, JavaScript, GitHub Actions and Kotlin) and Dependabot (pip, npm, Gradle, Docker, docker-compose, GitHub Actions).

## Phase 2 — logo, icons, web app

### D26. Icon set: original drawings in a Lucide-compatible style
- **78 type icons** (every catalog type, cars and motorcycles, plus "Custom / other") and **46 interface icons**, all generated by `icons/build_icons.py`.
- **Style:** 24 × 24 grid, 2 px round strokes, radius-2 corners, `currentColor`. These are the conventions of the open-source **Lucide** icon set (ISC license, https://lucide.dev). Every drawing here is original, made for this project, and no Lucide files were copied. The ISC license is permissive (use, modify and redistribute with the notice), so even a coincidentally similar simple shape (e.g. a check mark) raises no license issue.
- **Why paths only:** every shape is an SVG `<path>`, so the identical geometry converts 1:1 into Android VectorDrawables (Android vectors only support paths). The web app, the PDF report and the Android app all show the same icons.
- **One sprite file** (`icons/sprite.svg`) serves the web app, so any icon is one `<use href>` with no JavaScript.
- **Tests:** every type has a well-formed, unique icon. One test caught a real bug: titles containing "&" weren't escaped.

### D27. Logo
- An original flat design: a **ratchet and an open-end wrench crossed like an "X"**, in white on an orange (#EA580C) rounded tile.
  - The **ratchet** runs bottom-left to top-right: a round head with a toothed ratchet gear, a square drive, a direction switch, and a hang hole in the handle.
  - The **wrench** runs top-left to bottom-right: an open jaw at the top and a hexagonal box end at the bottom.
- The ratchet sits on top, with a thin orange "gap" outline where the tools overlap, so both shapes stay distinct even at 16 px (favicon size).
- The tile carries its own background, so the same mark works on light and dark pages, in browser tabs and as an Android adaptive icon. The monochrome themed icon keeps only the white shapes.
- The geometry is computed in `brand/build_brand.py` as an ordered list of layers and written as plain paths, so browsers, fpdf2 (PDF report) and Android all render it identically.

### D28. Web app structure
- `web/index.html` holds only the shell. `web/theme.js` applies the saved theme before first paint. `web/js/app.js` is a hash router, and `web/js/views/*` contain one file per area.
- **No `innerHTML` anywhere.** Every element is built with `createElement`/`textContent` through one helper (`h()`), which also refuses `javascript:` links. A test enforces no `innerHTML`, `eval` or `new Function` and no inline scripts or styles.
- **Theme:** Light / Dark / System, saved in the user's server settings (so it follows you to the phone) and mirrored in `localStorage` so the next page load paints correctly.
- **Review screens:** the door sticker, Carfax and VIN flows never save until you press Save. Every field can be kept, edited or rejected.
- **Spec fields** that can't apply to the vehicle type are hidden (e.g. chain size on a car), unless they already hold a value.
- **Photos:** a single picker handles camera, gallery and computer upload. Files are previewed locally and uploaded only after the entry is saved, so they can be linked to it.

## Phase 3 — Android app

### D29. Android stack
- **Language and UI:** Kotlin with Jetpack Compose (Material 3).
- **Data:** Room (on-phone SQLite) for offline storage, WorkManager for background sync and reminder checks, CameraX for the camera, and ML Kit for barcodes and text. Networking uses OkHttp, and JSON uses kotlinx.serialization.
- **No other libraries.** There's no image-loading library (thumbnails use OkHttp + `BitmapFactory` with an in-memory cache), no dependency-injection framework, and no analytics or crash reporting.
- **Versions:** SDK 29+ (Android 10). The app targets and compiles against API 37 (Android 17, `compileSdkMinor = 2`, required by the newest Compose libraries). Versions are pinned exactly. `app/gradle.lockfile` records every resolved library across all configurations, including build tools.
- **Repositories:** limited to `google()` (only `com.android.*`, `com.google.*` and `androidx.*` groups) and `mavenCentral()`. The Gradle Plugin Portal is not used.
- The Gradle wrapper (9.9.2) checks the distribution's SHA-256.

### D30. Offline-first sync
- Every screen reads from Room. Every change is written to Room first, marked `dirty`, and a sync is queued.
- A sync run does three things in order:
  1. **Push** dirty records (`POST /api/sync`). Only the fields the server accepts are sent; it rejects unknown fields.
  2. **Upload** queued photos with phone-made UUIDs, so retries are idempotent.
  3. **Pull** changes since the last bookmark. A newer unsent local edit is never overwritten.
- The phone mirrors two server rules offline: logging maintenance advances matching reminders, and higher mileage updates the vehicle.
- When the server merges a record into an existing one (e.g. a spec for the same field), the phone replaces its copy with the server's ID.

### D31. Login token in encrypted storage
- The token is encrypted with an AES-256-GCM key generated inside the Android Keystore and never exported.
- The `androidx.security:security-crypto` library was *not* used: it is deprecated, and a 30-line Keystore wrapper is simpler to audit.
- App data is excluded from cloud backup and device transfer (`allowBackup=false`, `dataExtractionRules`).

### D32. Cleartext HTTP policy
- The platform network security config trusts **system CAs only** and permits cleartext *at the platform level*. That is the only way to let a user opt in for a home server whose IP isn't known at build time, because Android's config can't express IP ranges.
- The app then enforces the real rule on **every request** (`UrlPolicy` + an OkHttp interceptor). `http://` is refused unless the user ticked "Allow plain HTTP on my home network" **and** the host is private (RFC 1918, loopback, Tailscale 100.64/10, link-local, `*.local`, `*.lan`, `*.home.arpa`).
- Requests can only go to the configured server, and redirects are never followed.
- Lint's `InsecureBaseConfiguration` warning is suppressed with this explanation. Unit tests cover the policy.

### D33. Permissions and exported components
- **Requested:** INTERNET, CAMERA, POST_NOTIFICATIONS.
- **Kept from WorkManager:** ACCESS_NETWORK_STATE, WAKE_LOCK and RECEIVE_BOOT_COMPLETED, needed for "sync when online" and to survive reboots.
- **Removed:** FOREGROUND_SERVICE.
- **Exported:** only `MainActivity` (the launcher) and WorkManager's `SystemJobService`, which is guarded by `BIND_JOB_SERVICE` so only Android can call it.
- **Also removed:** unused library components — the foreground service, WorkManager's diagnostics receiver and the profile-installer receiver.
- **No storage permission:** gallery access uses Android's photo picker, and the report is saved through MediaStore Downloads.

### D34. ML Kit telemetry blocked
- ML Kit bundles Google's `datatransport` logger, which would upload anonymous usage statistics.
- Excluding the upload library made R8 report that ML Kit references it directly, so removing it would risk a crash.
- Instead, the app manifest removes the `cct` backend's registration from `TransportBackendDiscovery`. The library then has nowhere to send events. The final APK manifest was checked: `CctBackendFactory` is absent.
- Bundled (offline) models are used for both barcode and text recognition, so no model downloads happen.

### D35. Vulnerable transitive libraries forced to patched versions
- OSV-Scanner found older Guava in the app's runtime classpath (GHSA-xxph-c9ww-hj94), plus commons-lang3, httpclient and Bouncy Castle in Android's lint tool.
- A `resolutionStrategy` forces patched versions: Guava 33.8.0, commons-lang3 3.22.0, httpclient 4.5.14 and Bouncy Castle 1.87.
- The rescan is clean.

### D36. Release signing
- To make side-loading possible out of the box, the release build is signed with the debug key unless you configure your own. The README explains how to create your own key; do that before sharing the APK with anyone.

### D37. Testing limits in the build environment
- The build sandbox has no hardware virtualization (no `/dev/kvm`), so an Android emulator could not run.
- What was verified: the app compiles (debug and release, with R8 shrinking), lint passes with zero errors, and unit tests pass. These cover the sticker parser — which is checked against the same sample as the server's parser — VIN rules, reminder logic and the HTTP policy.
- What was *not* verified: the app was not run on a device or emulator, so there are no Android screenshots. Please try it on your phone; see the README.
- **APK download:** the GitHub workflow `.github/workflows/android.yml` builds the APK on GitHub and offers it as a download.

## Phase 4 — final review and documentation

### D38. Final security review additions
- **Cross-site form posts:** a test now proves that `text/plain` and form-encoded posts are rejected. A malicious website can send those without a CORS preflight; FastAPI only accepts real JSON.
- **Deleted attachments:** a re-upload can no longer give a deleted attachment its file back. Found during review, fixed and tested.

### D39. Carfax kind guessing
- "Replaced" no longer marks normal wear items (tires, alignment, fluids, belts, bulbs, inspections…) as repairs. You can still change the kind of every row on the review screen.

### D40. Screenshots
- Screenshots are captured automatically by Playwright from the real web app with seed data, in light and dark mode (`tools/screenshots/run.sh`).
- The sticker and Carfax inputs are synthetic sample files generated by `make_samples.py`, so no real vehicle's documents are in the repository.

### D41. Docker Compose project name fixed to `ratchet-wrench`
- This keeps the data volume name (`ratchet-wrench_ratchet-data`) the same whatever folder you cloned into, so the backup command in the README always works.

## Automatic Android updates

### D42. Permanent signing key + GitHub Releases + Obtainium
- **Goal:** users shouldn't have to download each APK by hand.
- **Why a permanent key:** Android only installs an update signed with the same key as the installed app, and CI's debug keys change on every run.
- **How the key is handled:**
  - It's created once by `scripts/create-android-signing-key.sh` on the owner's own machine, using the official `keytool` inside a digest-pinned `eclipse-temurin` image with no network access: RSA-4096, valid 30 years, PKCS12, random 32-character password.
  - It's **not** generated in this build session, so the private key never passed through it.
  - GitHub holds it as four encrypted repository secrets.
- **The release workflow:**
  - **Runs only for `main`**, so Dependabot pull requests and other proposed changes never get access to the secrets.
  - **Uses the key safely:** it restores the key to a temporary file and deletes it right after the build.
  - **Checks before publishing:** it verifies the signature, refuses to publish a debug-signed APK, and fails clearly if the secrets are missing.
  - **Versions every release:** version code = run number × 1000, so it always increases, and the name is `1.0.<run>`.
  - **Publishes** a GitHub Release with the APK, `SHA256SUMS.txt` and the certificate fingerprint in the notes.
- *(Superseded by D48: the app now updates itself; Obtainium is no longer used.)* **Why Obtainium and not an in-app update checker:**
  - **Obtainium** is a widely used open-source app that installs and updates apps straight from GitHub Releases.
  - An **in-app checker** would add a new outbound connection from Ratchet Wrench itself, against the "documented outbound connections only" rule, and duplicate what Obtainium already does well.
- **Local builds** without the key still fall back to the debug key, so they install for testing, but they can't update a release-signed install.

## Phone-only, computer-only and phone ⇄ computer sync

### D43. Three ways to use it, one codebase
- **Phone only:** the Android app with no server.
- **Computer only:** a desktop app.
- **Phone + computer:** the phone syncs with the desktop app.
- **Home server (Docker):** still supported, unchanged.

The desktop app *is* the existing server plus web app, packaged to run on a PC. The phone therefore syncs with the computer through exactly the same, already-tested sync API it uses with a home server. There's no second sync system to maintain or secure.

### D44. Desktop app = server + web app packaged with PyInstaller
- **Why PyInstaller:** it's the most widely used tool to bundle a Python program with its own Python. The user installs nothing, needs no Docker, and double-clicks one app. Its license (GPL with a bootloader exception) allows distributing the apps it builds.
- **The launcher** (`desktop/launcher.py`, standard library only, using tkinter for the window):
  - stores data in the OS's normal app-data folder
  - runs the server on **127.0.0.1** by default, and opens the browser
  - shows a small window with **Open**, **Allow my phone to sync** and **Quit**
  - when phone sync is ticked, restarts the server on `0.0.0.0` and shows the computer's LAN addresses to type into the phone
  - starting the app a second time just opens the browser
- **Why a browser UI rather than a native window:** it reuses the existing web app unchanged, including its strict CSP. A native wrapper (Electron/Tauri) would add a large new dependency tree.
- **Cookies:** `RW_COOKIE_SECURE=false`, because the desktop app is plain HTTP on the computer and LAN. Use Tailscale for encryption over the network.
- **Platform fixes:**
  - Windows has no `resource` module, so CPU/memory caps apply only where available and the wall-clock timeout always applies.
  - Windows helper processes get `SYSTEMROOT`, which Windows programs can't start without.
  - In the packaged app, the PDF helper runs as `RatchetWrench --pdf-worker`, because there's no separate Python.
  - Shared files are found through `RW_ASSET_DIR`.
- **Builds:** CI builds Windows, macOS (Apple silicon) and Linux. It smoke-tests each build on its own OS, then publishes a GitHub Release `desktop-v1.0.N` with checksums. Desktop releases are **not** marked "Latest", so Obtainium keeps tracking the Android releases.
- **Python 3.14 for desktop builds (the Docker server uses 3.15):** on Windows, the Python 3.15 wheel of argon2-cffi-bindings uses the new "abi3t" stable ABI and needs `python3t.dll`. Standard Windows Python 3.15 doesn't ship that file, so the packaged app couldn't start. On 3.14 the long-established abi3 wheel is used. The same hash-locked requirements cover both versions.
- **Not code-signed:** Apple/Microsoft certificates cost money, so users see a one-time warning; DESKTOP.md explains it.
- **Intel Macs:** GitHub's macOS runners are Apple silicon. An Intel build can be added with a `macos-13` runner if needed.
- **Tesseract** isn't bundled: it's large and platform-specific. Sticker OCR on the desktop is optional (install Tesseract), and the phone reads stickers on-device anyway.

### D45. First-run setup page with a one-time code
- Docker users still set the first admin password in `.env`. Desktop users shouldn't have to edit files.
- The launcher creates a random 32-character code on every start (`RW_SETUP_TOKEN`) and opens `/#/setup?code=…`.
- `POST /api/auth/setup` creates the first account **only** if no account exists **and** the code matches (constant-time comparison). It's rate-limited.
- A server without a setup code (Docker) never offers the page.

### D46. Android phone-only mode
- **First launch:** the app asks "Use on this phone only" or "Connect to my computer or home server", and stores the choice in `mode`.
- **Phone-only:**
  - the sync engine does nothing
  - VIN decoding calls NHTSA directly from the phone (the same documented outbound host, sending only the VIN, never following redirects)
  - the history report is built on the phone with Android's built-in `PdfDocument`, with the same layout as the server's
  - AI sticker vision (a server feature) is hidden
- **Connecting later:** every local record is marked "needs upload" before the first sync, and photos taken on the phone are already queued, so nothing is lost.
- **Disconnecting:** you can keep the data on the phone (switching back to phone-only) or sign out and wipe it.
- Older installs that already have a login are treated as "connected", so nothing changes for them.
- **Tests:** a unit test checks the phone's NHTSA parsing against the server's test sample.

### D47. Lock files now cover every platform
- `server/requirements.txt` is now compiled with `--universal`, so the same hash-locked file works on Linux (Docker), Windows and macOS (desktop builds).
- The only new entry, `httpx2-jsfetch`, is marked for browser-Python (emscripten) only and is never installed on these platforms.

### D48. The Android app updates itself (Obtainium dropped)
- **What you asked for:** install once, then the app just updates itself. A third-party updater (Obtainium) was an extra step you didn't want.
- **How it works:** on opening (at most every 6 hours), the app reads GitHub's "latest release". The tag `v1.0.N` means version code N × 1000, which matches the release workflow.
  - **On Wi-Fi:** it downloads straight away.
  - **On mobile data:** it shows an "Update available" banner and waits for a tap, because each update is about 70 MB.
- **Checks before installing:** the SHA-256 must match `SHA256SUMS.txt`, the package name must match, the version must be newer, and the signing certificate must be identical. The app then installs through Android's `PackageInstaller` session API (no FileProvider needed).
- **Why Android still asks to confirm:** Android always asks the user to confirm installs from outside an app store. `setRequireUserAction(USER_ACTION_NOT_REQUIRED)` (Android 12+) lets later updates go through without the prompt once the app is its own installer.
- **Security:**
  - **Outbound connection #4 (GitHub):** documented, and can be switched off in Settings. Only HTTPS and GitHub hosts are allowed, checked on every redirect. Debug builds never self-update.
  - **The install-result receiver** isn't exported, so the confirm screen it opens can only come from Android's installer.
  - **Permission:** `REQUEST_INSTALL_PACKAGES` is required for this.
- **Desktop app:** it doesn't update itself yet. You download new versions from Releases (see docs/DESKTOP.md).

### D49. Crash fix: keep ML Kit intact in release builds, and a check
- **The crash:** on a real phone, tapping **Scan barcode** crashed v1.0.9. Inspecting the APK showed that R8's full mode (the AGP 9 default) had removed the no-argument constructors of ML Kit's four `ComponentRegistrar` classes. ML Kit creates those by name when the scanner starts, so the app crashed. The door-sticker reader had the same defect.
- **Ruled out first:** code shrinking removing manifest classes, the removed telemetry backend (it fails gracefully), missing native libraries, and 16 KB page alignment.
- **Fix:** keep rules in `app/proguard-rules.pro` that keep ML Kit, including the classes its native code calls by name. This adds about 1 MB.
- **Regression guard:** `android/check_apk.py` runs in the release workflow and fails if any component that Android or ML Kit creates by name lacks its constructor. It was verified to flag the published v1.0.9 APK and to pass the fixed build.
- **Local crash details:** the app saves the stack trace of any crash *on the phone only* (`last_crash.txt` in its private storage). On the next launch it offers **Copy details**. Nothing is sent anywhere, so problems can be reported precisely without adding telemetry.

### D50. Crash fix: the release build had deleted every icon; screen tests added
- **The crash (v1.0.10):** opening the app with a vehicle saved, and opening **Add entry**, crashed. The release build's resource shrinker had removed 123 of the 125 icon drawables. The app looked icons up *by name* at run time (`getIdentifier`), which the shrinker can't see, so it treated them as unused. Drawing a missing icon (`painterResource(0)`) crashes. It also explains why the Settings gear was invisible.
- **Fix:**
  - `icons/build_icons.py` now also generates `IconResources.kt`, which maps each type and UI icon key to a direct `R.drawable` reference. The compiler checks every icon exists, and the shrinker can see they are used. No by-name lookups remain in the app.
  - A `res/raw/keep_icons.xml` (`tools:keep`) is a second safety net.
  - An unknown type falls back to the "Custom" icon, and an unknown UI icon draws nothing — neither can crash.
- **Regression guards:**
  - `check_apk.py` now also fails the release if any icon from `icons/types` or `icons/ui` is missing from the APK. It flags v1.0.10 (2 of 125 present).
  - New Robolectric screen tests (`ScreensTest.kt`) run the real app on the build machine and tap through it like a user:
    - add, view, edit and delete an entry;
    - every vehicle tab drawn with real data (odometer, specs, reminders, parts) and the history filters;
    - the door-sticker screen and edit vehicle;
    - Settings, theme switching and About;
    - reopening the app with saved data;
    - every catalog type has an icon.
  - Camera screens need real hardware, so they rely on the APK check.
  - The four small dialogs with a text box (Mileage, spec value, reminder, part) can't be opened under Robolectric: a bare Material dialog with one text field and none of our code never "settles" there. Their save code was reviewed by hand, and the data they save is inserted directly so the tabs are tested with it.
  - Robolectric needs `nativeruntime-dist-compat`, a large file that Maven Central rate-limited from the build container. CI downloads it normally; locally it was taken from Google's official Maven Central mirror and its SHA-1 checked against Central's.
- **Other fixes found in the review:**
  - **Delete entry** left the screen before the delete ran, which could cancel it. The screen now deletes first, then leaves.
  - The app's first screen is now decided once per launch instead of on every redraw.
  - Going back or opening a screen after a save or delete now always runs on the main thread (`onMain`). The navigation library throws when used off it, and the tests caught a save resuming on another thread.
  - The **Add vehicle** button now has an explicit screen-reader label: Material 3 1.5 doesn't pass its text on.
- **Settings & About:** the Garage top bar now shows a labelled **Settings** button (not just a gear). Settings ends with an **About** card: version, what the app is, exactly what it connects to, and links to the project page, issue tracker and security notes. The links open in the browser; the app fetches nothing itself.

### D51. Photos: keep them when the phone turns, and always the right way up
- **Bug 1 — photo disappeared on rotation:** turning the phone made Android rebuild the screen, and the list of photos just taken (also on the entry form and the door-sticker screen) lived only in short-lived memory.
  - **Fix:** `MainActivity` now handles orientation and screen-size changes itself (`configChanges`). Compose simply re-lays the screen out, so the camera stays connected and a photo being saved at that moment isn't lost.
  - As a second safety net, the photo lists use `rememberSaveable`, so they also survive other rebuilds (dark mode switch, language change, Android reclaiming memory).
- **Bug 2 — photos came out sideways or mirrored:** cameras save the pixels sideways plus an EXIF "rotate when showing" note. Android's basic decoder ignores the note, so thumbnails and the phone-made PDF were sideways. The server already handled it (`ImageOps.exif_transpose`).
  - **Upright at save time:** `camera/Photos.kt` turns new photos upright right after they are taken (and gallery picks when imported) and re-saves them without EXIF. Everything downstream then sees an upright image, and hidden details such as GPS location are dropped from the phone's copy.
  - **Upright at display time:** thumbnails and the PDF also honour the EXIF note, so photos taken with older versions show correctly too.
  - **No new dependency:** this uses Android's built-in `android.media.ExifInterface`.
- **Holding the phone with auto-rotate off:** an `OrientationEventListener` tells the camera how the phone is physically held, so landscape shots are saved landscape.
- **Camera screen:** now shows small previews of the photos taken so far.
- **Tests:** `PhotosTest` builds a two-colour JPEG stored sideways (and one mirrored) with an EXIF note, then checks:
  - the pixels end up upright, with the colours in the right places;
  - the note is removed;
  - upright photos are left untouched;
  - older photos display upright.

### D52. Better VIN scanning: higher resolution, printed-text reading, flashlight, zoom
- **Why scanning was poor:** the analysis stream was left at CameraX's default 640×480, which is meant for fast, simple codes. A VIN barcode (Code 39, 17 characters) is long with very thin bars, which blur together at that size. Now 1920×1080 is requested (closest available otherwise).
- **Reads printed VINs too:** every frame is checked as a barcode and then as text, using the ML Kit text recognizer already bundled for the door-sticker reader (no new dependency).
  - **Look-alike repair:** `VinFinder.fromText` drops spaces, dashes and a "VIN" label, checks every 17-character stretch against the check digit, and repairs a single look-alike misread (S/5, B/8, Z/2, G/6, D/0, T/7, A/4). A repair is used only if there is one clear winner. Ties are broken by the rule that a major manufacturer's last 5 characters are digits.
  - **Safeguards:** a check digit can't catch everything (two misreads can still pass about 1 time in 11). So a VIN read from text must be read identically in two frames *and* confirmed by the user ("Is this the VIN?") before it's used. Barcode reads with a valid check digit are still used immediately.
- **Controls:** flashlight toggle (if the phone has one), zoom slider, and tap-to-focus.
- **Tests:** `VinFinderTest` covers the barcode variants, labelled, spaced and multi-line text, O/0 and lowercase, look-alike repair, and that ordinary sticker text is not mistaken for a VIN.

### D53. Release notes in the app and on every release
- **What you asked for:** every Android update comes with high-level release notes, shown as the first pop-up after updating and also in Settings.
- **One source:** `android/app/src/main/assets/release_notes.json` (newest first, with `new` / `improved` / `fixed` lists).
  - It's bundled in the app, so it works offline and nothing extra is downloaded.
  - The release workflow puts the same notes at the top of the GitHub release page.
- **Can't be forgotten:** the first step of the release workflow (`android/release_notes.py check`) fails unless the top entry is exactly the version being built and isn't empty. The version is `1.0.<workflow run number>`, so the entry is written for the next run number.
- **In the app:**
  - **"What's new" pop-up:** appears once per version on the Garage screen.
    - A brand-new install doesn't see it, because there's nothing "new" yet.
    - Signing out doesn't make it reappear.
    - It never covers the crash-details notice.
  - **Settings → Release notes:** shows the installed version's notes, with earlier versions behind **Show earlier versions**.
- **Backfilled:** notes for 1.0.9–1.0.13 were written from the release history.
- **Tests:** `ReleaseNotesTest` checks the file loads, versions are unique and newest first, and every entry has content. It also checks the pop-up shows after an update and is remembered once dismissed. The Settings screen test checks the section is there.

### D54. Connecting the phone to the desktop app or Docker: fixes for what went wrong
- **What you hit:**
  1. **"Unable to parse TLS packet header":** the connect screen started pre-filled with `https://`, but the desktop app (8077) and the Docker server (8000) speak plain HTTP at home.
  2. **"failed to connect to 192.168.157.1:8077":** the desktop window showed a **virtual** adapter's address (VMware / VirtualBox / Hyper-V / WSL), on a different network from the phone (192.168.1.x).
  3. **"Not found" at sign-in:** the likely causes were addressed — a copied browser link with a path, a different server on that port, or the first sync stopping on one photo the server refused.
- **Phone fixes:**
  - **Address box:** starts empty. A bare home-network address gets `http://`, anything else `https://`. Anything after the port (a pasted browser link) is dropped.
  - **Plain HTTP only with consent:** for a home address, the app asks "Connect with plain HTTP?" instead of failing. The same question appears when an `https://` home address fails the TLS handshake. Plain HTTP is still used only after the user says yes, and only for private addresses, as the security rules require.
  - **Checks it's our server:** before signing in, the phone calls `GET /api/health`. A wrong port then gets a clear message.
  - **Plain-English errors:**
    - TLS mismatch.
    - Can't reach: checklist covering the app running, phone sync ticked, same Wi-Fi, Windows Firewall on Private networks, and the right port.
    - Unknown host.
    - Wrong password: notes that the desktop app and Docker keep separate accounts.
    - Not our server.
  - **Sign-in survives a first-sync problem:** if the login works, you're signed in and the sync retries in the background.
  - **One rejected photo doesn't stop the sync:** a 4xx for one photo skips it, and it stays queued for the next sync. Photos also wait until their vehicle has reached the server.
- **Desktop fix:** `lan_addresses()` finds the network card used for the internet route, using a UDP "connect" to the TEST-NET address 203.0.113.1, which picks the route without sending any packet. It lists that address first and separates out addresses that look virtual (x.x.x.1, 172.16–31.x, 192.168.56.x, 169.254.x), so they aren't mistaken for the right one. The phone section of the window explains that both devices' addresses should start the same way and mentions the Private-networks firewall prompt.
- **Docs:** `docs/DESKTOP.md` has an "If the phone can't connect" table.
- **Tests:**
  - LogicTest covers address completion and cleanup, offering `http://` only for home addresses, and the error explanations.
  - A screen test checks that a bare home address brings up the plain-HTTP question.

### D55. Carfax import rebuilt: reads the "Service History" page, one entry per piece of work, updates odometer and reminders
- **What went wrong:** the importer only understood the classic *Vehicle History Report* (rows of Date | Mileage | Source | comments). The carfax.com **Service History** page printed to PDF (Car Care) is laid out in two columns: a summary list on the left and a detailed card per visit on the right. Plain text extraction interleaves the columns, so every left-hand date started a bogus record with stray text. Mileage was hit and miss, services were lost, the type fell back to "Custom / other", the odometer wasn't updated, and DIY work was saved as a shop visit.
- **How it reads the page now:**
  - **Text with positions:** the sandboxed PDF helper has a new `layout` mode that returns each piece of text with its position (pypdf's own `visitor_text`; no new library). The importer keeps only the right-hand cards: everything right of the "Services Performed" headings, which only appear in cards.
  - **Card by card:** it reads each card's shop (the Carfax review link removed), Date, Odometer and every Services Performed line. "Self-Service (DIY)" becomes DIY with no shop name.
  - **Checked on a real report:** a real 16-page report gives all 46 visits with correct dates and mileage. The visits with no odometer reading in Carfax come through without a mileage rather than with a wrong one.
- **One entry per kind of work**, so each gets its own icon and can drive reminders. A rules table maps Carfax wording to catalog types (e.g. "Oil and filter changed" → Oil change, "Control arm bushing(s) replaced" → Suspension, repair).
  - **Merged within a visit:** lines meaning the same thing, e.g. front and rear brake pads.
  - **Routine checks:** become one Inspection entry per visit.
  - **"Vehicle serviced":** dropped when the visit lists the real work.
  - **Mileage services:** "N,000 mile service" and "Recommended maintenance" become **Scheduled service** (new type).
  - **Unknown lines:** keep Carfax's words as the title, never "Custom / other".
  - **Paperwork** (title issued, new owner): shown but not pre-selected.
  - **Same rules for both formats:** the classic report now goes through this grouping too.
- **New catalog types, with icons:** `scheduled_service` ("Scheduled service (e.g. 30,000-mile)") and `wheel_repair` ("Wheel repair / refinish").
- **Saving can also (options on the review screen):**
  - **Update the odometer:** one reading per visit, and the vehicle's mileage rises to the newest record. km vehicles get converted values.
  - **Update reminders:** for routine maintenance, existing reminders take "last done" from the newest record. Missing reminders are created with typical, editable intervals (oil 5,000 mi/6 mo, tire rotation 5,000/6, filters 15,000/12, brake fluid 24 mo, alignment 12 mo, …), with a note saying so. Repairs never get reminders, and an Inspection reminder is only created from a real safety/state inspection.
  - **Replace an earlier Carfax import** (pre-ticked when one exists): soft-deletes only `source = carfax` entries, then re-imports. Records you entered yourself are never touched. Re-importing without this skips anything already there, and the review screen marks those items "Already in your history".
- **Web review screen:** grouped by visit, with editable date, odometer and done-by/shop per visit. Each item shows its icon, type, kind and description. The summary after saving lists records, odometer and reminders.
- **History titles:** a "Custom / other" record is titled by its description on the web and Android.
- **Tests:**
  - A synthetic two-column Car Care PDF covers DIY detection, shop-name cleanup, each mapping above, the left column being ignored, reminders with the newest "last done", odometer, duplicate skipping and replacing.
  - The classic-format test is updated to the per-service grouping.
  - All 60 server tests pass.

### D56. Sync problems are shown and fixable; a tighter Carfax review screen
- **What you reported:** after the first connection, the phone and the computer "no longer see each other".
- **What testing showed:**
  - **The sync logic is sound.** A new opt-in `LiveSyncTest` runs the phone's real sync code against a real server, with your actual Carfax import loaded (110 entries on one vehicle). It covers pull, push of phone changes, a change made on the computer, an idle sync and a phone edit, and all of them work. Every server record reaches the phone. Logins also survive a server restart.
  - **So the failures are about the connection.** The likely causes: the computer's address changed (a new IP after a restart), the desktop app was closed, or the phone was signed in to the *other* server (desktop app and Docker are separate). Before 1.0.15, one photo the server rejected also made every sync fail.
  - **The phone hid all of this.** Errors showed as small grey text with a raw exception, and a missing login made sync silently do nothing.
- **Android 1.0.17:**
  - **Garage:** when a sync fails, a clear card says so, explains why in plain English (`UrlPolicy.explainSync`, which also covers an ended login, 401), shows the last good sync time, and offers **Try again** and **Fix in Settings**.
  - **Settings → Sync:** shows the last successful sync with time and the last problem. **Sync now**, **Change address** and **Sign in again** buttons.
  - **Change address:** checks the new address is a Ratchet Wrench server and that the login still works there, without signing out. A plain-HTTP home address needs the same explicit "allow" tick.
  - **No more silent sync:** sync never silently does nothing; a missing login is reported.
  - **Switching servers:** signing in to a different server marks everything on the phone for upload, so both sides match. Re-sending to the same server is harmless, because the newest copy wins.
  - **Test hook:** `SecureStore.tokenForTests` lets tests run without the Android Keystore. The app never sets it.
- **Web Carfax review:** each item is now one line (tick, icon, type, kind) with the description underneath. The separate title is gone because the type drop-down already names it, and the visit fields sit two per line on a phone.
- **Docs:** `docs/DESKTOP.md` covers "connected once but won't sync" and explains that the desktop app and Docker are separate servers.

### D57. One release with every download
- **What you asked for:** every release must contain **all** downloads — the Android APK and the desktop app for Windows, macOS and Linux — even when only one part changed. Separate releases aren't acceptable.
- **Before:** two workflows published two kinds of release. Android went out as `v1.0.N` (marked Latest), and the desktop app as `desktop-v1.0.N`, deliberately *not* Latest (an Obtainium-era choice, see D44). On the Releases page the desktop builds were buried and looked out of date, and desktop releases only happened when desktop-related files changed.
- **Now:** one workflow, "Release (Android + desktop)", in `.github/workflows/android.yml`.
  - **Steps:** check release notes → build and test Android and build and smoke-test the desktop app on all three systems, in parallel → publish one `v1.0.N` release.
  - **Contents:** `ratchet-wrench-1.0.N.apk`, `RatchetWrench-Windows.zip`, `RatchetWrench-macOS-AppleSilicon.zip`, `RatchetWrench-Linux.tar.gz` and one `SHA256SUMS.txt`, with a downloads table in the notes.
  - **Trigger:** any change to Android, server, web, desktop, catalog, icons or branding.
  - **All or nothing:** the publish step runs only if every build passed, and it refuses to publish if any file is missing.
- **Why the file keeps its name:** GitHub numbers runs per workflow file, and the version (`1.0.<run number>`) must keep rising for Android to accept updates. A new file would restart at 1.
- **Desktop workflow removed:** `desktop.yml` is deleted.
- **Phone updater unchanged:** it already picks the APK by name and its own line in `SHA256SUMS.txt`.

### D58. QR pairing, make/model lists, simpler phone Garage, Report a bug, motorcycle fixes
- **Connect a phone by QR code:**
  - **Server:** `POST /api/auth/pair` (signed-in users only) creates a one-time code. The code is random (192 bits), only its SHA-256 hash is stored in the new `pairing_codes` table, it expires in 10 minutes and works once. The QR code holds `ratchetwrench://pair?server=…&code=…`. `POST /api/auth/pair/claim` exchanges the code for an Android login, rate-limited like password logins.
  - **Where the QR code appears:** the web app's Settings (with an editable address, needed for Docker) and the desktop window. The desktop window acts in-process as the computer's account and turns on phone sync if it's off.
  - **Phone:** a QR-only scanner on the Connect screen and in Settings → Sync. Plain HTTP at home still asks first.
  - **New dependency: segno 1.6.6**, a pure-Python QR library with no dependencies. It's the latest release, OSV.dev lists no vulnerabilities, and it's hash-locked in `requirements.txt` (only that line changed).
- **Make / model lists:**
  - **Makes:** `catalog.make_names` lists 57 car makes and 28 motorcycle makes.
  - **Models:** they come from **NHTSA vPIC** (`GetModelsForMakeYear`) for the chosen make, model year and kind. Cars cover passenger car, MPV and truck types; motorcycles their own type. Results are cached.
  - **Who calls NHTSA:** the web form asks the server (`GET /api/vehicle-models`); the phone calls NHTSA directly. Only the make and year are sent. NHTSA was already a documented outbound connection (#1); its description was widened.
  - **Typing:** any make or model can still be typed. Checked live: a 2005 Acura gives MDX, NSX, RL, RSX, TL, TSX.
- **Vehicle photo on Android, and a real bug fixed:**
  - **Photo:** camera or gallery on the Add/Edit vehicle screen. It uploads as `vehicle_photo`, and the server links it to the vehicle.
  - **Bug fixed:** the edit screen kept "loaded" and the VIN-decoded specs in non-saveable state. Going to the barcode scanner (or camera) and back made the screen reload the saved vehicle *over what you'd typed*, and dropped the decoded specs. Both are now saveable, and saving starts from the stored vehicle.
  - **Web form:** keeps a draft in `sessionStorage` (this tab only, cleared on save), so a phone browser reloading after the camera loses nothing.
  - **Tests:** a screen test rebuilds the form and checks the typed values survive.
- **Simpler phone Garage:** only vehicles (photo or car/motorcycle badge, mileage, an Overdue / Due soon marker) and Add vehicle. The vehicle screen has a compact header (photo, mileage, Add entry on one line; small scrollable action chips) and a **Coming up** card with up to 3 overdue or due-soon items. The web and desktop dashboard are unchanged.
- **$0.00 instead of "—"** for entries without a cost (web, phone, both PDF reports).
- **Report a bug:**
  - **What it does:** a Settings section on the phone and the web opens a pre-filled GitHub issue (`.github/ISSUE_TEMPLATE/bug_report.yml`) in the browser. On the phone it includes the app version, Android version, device, mode, last sync problem and, if the app crashed, the first lines of the error.
  - **Privacy:** nothing is sent by the app. The person reviews and submits, so no GitHub credentials are ever built into the app.
- **Motorcycle links:** checked each manufacturer page directly.
  - **Fixed:** Ducati parts (was 404) and manuals, Kawasaki parts, Yamaha parts and manuals (yamaha-motor.com / yamahapubs.com), Harley-Davidson owners (serviceinfo.harley-davidson.com), and KTM added (parts finder and manuals). Suzuki parts falls back to the owners page.
  - **Separate motorcycle links:** makes that build cars and motorcycles get `moto_parts` / `moto_owners` (Honda → powersports.honda.com).
  - **Not verified:** powersports.honda.com blocks automated checks; BMW Motorrad's site didn't answer from the build environment, so it keeps the existing BMW link.
- **Motorcycle icon:** redrawn as a motorbike (engine block, seat and tank, raked fork). The old one looked like a bicycle.

### D59. Smart Shopping (Amazon, Walmart, Advance Auto Parts)
- **What it does:**
  - An optional **Find supplies** action on maintenance reminders, and a **Shop** action on saved parts.
  - Both build a search from the vehicle's specs and part numbers and open it in the retailer's own app or website.
  - Nothing is embedded, nothing is sent by Ratchet Wrench, and no record or expense changes.
- **One configuration:** `catalog/build_catalog.py` → `catalog.json`.
  - **`retailers`:** each has a key, name, icon and colour (no third-party logos are bundled, because they're trademarks), a `search_url` with a `{q}` placeholder, an `enabled` flag, and an `affiliate` `{param, value}` pair for future use. The affiliate is appended only when a value is set, and none is set.
  - **`shopping`:** maps a maintenance type to items, each with search templates in order of preference: `{part:TYPE}` (the saved part number), `{spec:KEY}` (optionally `|inches`), and `{ymm}`. The first template whose information is all known wins, so exact part numbers beat descriptions and nothing is invented. `needs` names the spec behind the tip shown when a general search was used. Types with no entry (inspection, rotation, alignment…) get no shopping action.
  - **Retailer addresses appear nowhere else in the code.**
- **Search builders:** `web/js/shopping.js` (web, desktop, Docker) and `android/.../domain/Shopping.kt` follow identical rules. They're tested against the **same** cases (`catalog/shopping_tests.json`), and link encoding matches `encodeURIComponent`, so web and Android produce identical links.
- **Where the buttons appear:**
  - **Reminders:** a cart button on reminder rows, a "Find supplies" button in the reminder form, and on the phone's Coming up card.
  - **Parts:** a shop button on each part.
  - **Specs:** the screen is unchanged; it only supplies the information.
- **Settings (this device only, not synced):** turn Smart Shopping off, turn individual retailers off, and pick a preferred retailer (listed first; the last one used becomes the preferred one). Kept in browser storage on the web and in the phone's preferences.
- **Unchanged:** no new database table or column, no API change, no sync change.
- **Tests:**
  - **Web:** `node --test` covers the shared cases, links, affiliate handling, preferences and catalog references. It runs in the release workflow's check job and from pytest when Node is present.
  - **Android:** `ShoppingTest` checks the shared cases; screen tests tap Shop on a part and Find supplies on an oil-change reminder.
  - **Server:** the catalog served by `/api/catalog` includes valid retailers and shopping rules.
- **Docs:** SECURITY.md lists the retailer links among the user-opened links.

### D60. Reminders: tap to mark as done
- **Problem:** tapping a reminder opened the schedule editor. Changing only the last-done *date* left the old last-done *mileage*, so a "whichever comes first" reminder stayed Overdue on the mileage side. Records saved as repairs didn't move reminders at all.
- **Now:** tapping a reminder opens it (Android: its own screen; web: a dialog) with **Mark as done** first: date = today, mileage = the vehicle's current mileage, "Also add it to the vehicle's history" on. It sets both last-done date and mileage and (by default) adds a maintenance record. **Edit schedule**, Find supplies and Delete are secondary.
- **Any new record** (maintenance or repair) with a reminder's type moves that reminder forward — server (`records.upsert`) and phone (`Repository.saveEntry`) alike, only if the record is newer than what the reminder knew.

### D61. Shopping list (synced)
- **What:** one consolidated list of supplies/parts to buy before doing maintenance. Lines come from a reminder ("Add to shopping list"), a saved part, or are typed in. Each line: description, quantity (1–999), OEM part number, specification, notes, optional vehicle, optional reminder (and the part it came from). Tick off when bought; remove one, or "Remove bought items".
- **Why a new table** (`shopping_items`, record kind `shopping`): the list must sync between devices, and nothing existing can hold it — parts are "what fits", not "what to buy", and entries are expenses. It uses the same synced-record rules as every other kind (owner scoping, newest edit wins, soft delete, removed with its vehicle). `vehicle_id` may be null (general items); `reminder_id`/`part_id` links that aren't the user's are dropped rather than rejecting the item.
- **What a reminder adds:** `listItemsFor` reuses the Smart Shopping recipes and records only what is KNOWN: a `{part:…}` or `*_part` spec becomes the OEM part number, other specs become the specification ("26 in / 18\""), nothing is guessed. Lines already waiting for the same reminder/part aren't added twice.
- **Searching a line:** part number + description, else spec + description, else year/make/model + description (`listItemQuery`) — opens the retailer's site exactly like Smart Shopping; no cart, no payment.
- **Not expenses, not completions:** ticking off never touches reminders or history; the cost is recorded as an entry when the job is logged. Tested on server, web and phone.
- **Phone database version 2:** Room auto-migration (new table only; nothing existing changes), verified by a test that opens a real version-1 database with data.
- **Older computers:** the phone sends shopping lines in a separate sync request; a computer still on an older version refuses it (422) and the lines just wait on the phone while everything else keeps syncing.
- **Shared rules:** `catalog/shopping_tests.json` gained `list_items` and `list_queries` cases checked by both the web (node) and Android tests.

### D62. Vehicle page order; specs that are parts
- **Sections** in the order they're used: Reminders, Parts, History, Specs (+ Documents on the web); a vehicle opens on Reminders. The Odometer section was removed — "Update mileage" / "Mileage" records a reading, and readings still sync and update the vehicle.
- **Reminders** are listed overdue → due soon → everything else (stable within each group), on web and phone.
- **One parts-site button**: the header chip on the phone was removed; the Parts tab keeps it.
- **Specs that are parts** (`spec_parts` in the catalog: oil type, oil filter / spark plug numbers, fluids, tire sizes, battery group, wiper sizes, chain): saving one adds or updates a part ("Added from Specs"); clearing/deleting it removes the part. The part's ID is a name-based UUID of the vehicle + spec key (MD5, identical to Java's `UUID.nameUUIDFromBytes`, checked against real Java), so the phone and the server create the SAME record and sync never duplicates it. A part already saved by hand with the same type and number isn't added again; one the user deleted stays deleted unless the spec changes. Existing specs are back-filled once at server start (and on the phone in phone-only mode).

### D63. Metrics tab (drill-down everywhere)
- **What:** a per-vehicle Metrics tab (web + phone, between History and Specs) built only from the vehicle's history records: tiles (records, total spent, a service's count, its average interval), a donut by category, bars by service, columns by year (maintenance / repairs), and "the records behind these numbers" (Records / Costs / Intervals views).
- **One source of truth:** every number is computed from ONE filtered list (`web/js/metrics.js`, `domain/Metrics.kt`); each chart uses every filter except its own (cross-filtering). The list at the bottom is always that same list, with a total row equal to the tile — so every number can be traced to its records. Rules are checked on both platforms against hand-worked cases in `catalog/metrics_tests.json` (filters, time ranges, totals, groups, years, intervals).
- **Filters:** time range (all / 5y / 2y / 12 months, counted back from today), maintenance/repairs, DIY/shop, category, service, year — each shown as a removable chip. Tapping a tile, slice, legend row, bar, year or a year's maintenance/repair part sets the matching filter; tapping a record opens it.
- **Categories (revised for bug #2):** a group can name service types outright (`types`), which wins over `categories` — oil change + oil filter are their own "Oil changes" group so they're never mixed with air filters. The catalog's 18 categories are folded into the remaining groups (max 8) (a chart can't show more than 8 colours clearly); colours are a fixed, colour-blind-checked palette per group, separate steps for light and dark.
- **Intervals:** average miles = sum of gaps ÷ number of gaps (only consecutive records that both have a mileage); average months = time from first to last ÷ gaps. A negative gap (mileage typo) is shown with a warning and left out of the miles average.
- No new libraries, endpoints or data: charts are hand-drawn SVG (web) and Compose Canvas (phone).

### D64. In-app bug reports → GitHub Issues (temporary key in the builds)
- **What:** Settings → Report a bug opens a form (phone: its own screen; web/desktop: a dialog) — summary, what happened, steps, expected, and the technical details that will be attached (shown, can be switched off). Send creates an issue (labels `bug`, `user-report`). Phone → GitHub API directly; web/desktop → `POST /api/bug-report` on the user's own server → GitHub API.
- **Owner's choice (option 2, temporary):** the key is a fine-grained token limited to Issues on this repository, injected at build time from the `RW_ISSUE_TOKEN` secret (Android `BuildConfig.ISSUE_TOKEN`; a file inside the desktop bundle; `.env` for Docker). Never in the source. Accepted risk: it can be extracted from the builds and used to post issues (only). The planned replacement is a relay (Cloudflare Worker) holding the key — docs/BUG-REPORTS.md; the form shows the owner a reminder until then (web: admins only).
- **Limits:** 1 report a minute and 10 a day per phone / per user; field length limits; `@` defused (no GitHub pings); details in a code block. No key → the form falls back to the pre-filled GitHub page.
- **Outbound connection added:** `api.github.com` (issue creation), only when the person presses Send.

### D65. Recalls (History tab) and no "Coming up" card
- **Source:** NHTSA's public recall API (`api.nhtsa.gov/recalls/recallsByVehicle`) by **year, make and model** — the only public option. NHTSA's per-VIN status is not publicly available (its VIN lookup needs the manufacturer), so the app does not claim to know whether a recall applies to, or was done on, a specific car.
- **Status:** open / done / doesn't apply, set by the owner. "Done" is also inferred when a history record of type *Recall* mentions the NHTSA campaign number (or its 6-character short form, or the carmaker's own number parsed from NHTSA's text, e.g. "SC158") — shared rule `web/js/recalls.js` / `domain/Recalls.kt`, tested against `catalog/recalls_tests.json`. "Mark as done" adds a free *Recall* repair to the history and links it. "Check my VIN" opens nhtsa.gov in the browser (the only place the VIN goes).
- **Storage/sync:** new synced kind `recalls` (table `vehicle_recalls`, Room v3 auto-migration). Ids are name-based UUIDs of vehicle + campaign (same on server and phone); rows added by a lookup carry `updated_at` = 1970 so the owner's status always wins a sync. Lookups only ADD campaigns; existing rows are never changed. Pushed in their own sync request (older computers refuse them without breaking sync).
- **When:** looked up when the vehicle's history is opened (server: web/desktop; phone: directly) and on "Check for new". The server retries once (NHTSA sometimes drops the first request) and caches an hour.
- **Coming up removed** from the phone's vehicle screen: Reminders is the first tab and shows the same list.

### D66. Affiliate-ready Smart Shopping (nothing switched on)
- **Single config:** `catalog/affiliates.json` (merged into catalog.json by build_catalog.py, which refuses enabled entries without platforms/disclosure, empty or placeholder identifiers, non-https or `{url}`-less wrap links, unknown retailers). Shipped: all off, no identifiers.
- **Per retailer × platform** (`web`, `desktop`, `android`), because program terms differ by placement — e.g. Amazon Associates forbids Special Links in client-side software except app-store-listed Approved Mobile Applications using API-served links; Walmart (Impact) requires network-formatted Qualifying Links. Research and sources in docs/AFFILIATES.md.
- **Methods:** `param` (append the program's parameters, e.g. `tag=`) and `wrap` (network deep link with `{url}` = the ordinary search URL, URL-encoded).
- **Integrity:** affiliate handling happens only in `retailerUrl`, after the search text is final; tests (web + Android, shared cases) check the ordinary search URL is always contained unchanged, and that the shipped catalog yields ordinary links everywhere. Recipes/part numbers never depend on affiliate settings.
- **Disclosure + choice:** affiliate buttons are marked "affiliate" (`rel="sponsored"` on the web), the program's disclosure is shown in the dialog and Settings, and each device can turn affiliate links off. No accounts, servers or cloud services added.

### D67. Fixes for in-app bug reports #3–#5 and the sync banner
- **#3 VIN decode (connected mode):** try the computer first (it may add a paid spec service); on a network failure or 401/5xx fall back to NHTSA directly from the phone. 4xx answers about the VIN itself are still shown.
- **#4 VIN scanner:** the on-screen box is mapped onto the camera picture (FILL_CENTER scale + centred crop, `ScanRegion`) and only barcodes / text lines whose centre is inside it count; a barcode VIN must be read the same in 2 frames (on top of the check digit); focus is set at start.
- **#5 Notifications:** Android 13+ needs POST_NOTIFICATIONS at runtime; it was only requested when the switch was turned on, but the switch is on by default — so it is now asked once at start-up. "Check reminders now" forces a notification for every due reminder (ignoring the 3-day repeat window), reports due count vs shown, and offers "Allow notifications" (Android's app-notification settings) when blocked.
- **Sync banner:** a one-line banner (Resync, "Fix in Settings" after a failed retry, ✕ to hide until the app is reopened); the full explanation stays in Settings → Sync.
- **README:** features rewritten to match the app; web screenshots regenerated (now incl. reminders, Mark as done, metrics, recalls, parts, shopping list); real Android screenshots rendered from the app's own screens by the opt-in `PhoneScreenshots` test (no emulator needed).

### D68. More specs from the VIN, the owner's manual and the paint code
- **VIN (NHTSA vPIC):** every useful field NHTSA returns is now kept: engine code, horsepower, valve train, other engine info, turbo, electrification, model code/series, doors, curb weight, wheelbase, TPMS type, ABS, stability control, plus formatted transmission ("Automatic, 5-speed"), displacement and plant. Same mapping on the server (`vin.py`) and phone (`Nhtsa.kt`), checked against real NHTSA answers in `catalog/vin_tests.json`.
- **Fluids come from the owner's manual, not a database.** NHTSA has no fluid data, and no free, licensable fluid database exists. The server reads the manual PDF's text in the sandboxed PDF worker (`manual_specs.py`) and PROPOSES oil grade, coolant, transmission/brake/differential fluid, capacities, fuel tank, spark plug and lug-nut torque — each with the page and line it was found on. Several candidates are offered when the manual lists several; the owner picks, edits or skips each, and approved values are labelled **From owner's manual** (new spec source `manual`; the server now reads the allowed sources from the catalog). A value is only offered when it appears next to the right words; a value on the next line is only used when the line itself names the spec. The phone uses the computer for this (phones can't read PDF text without a large extra library); phone-only mode explains that.
- **Paint colour:** a curated code → colour-name table (`paint_codes` in the catalog) for Lexus, Toyota and Kia, built only from codes where public paint references agree (conflicting codes were left out). Only the vehicle's own make is used; unknown codes stay as the code. Specs shows "Paint code X on a <make> is <name> — Use it"; nothing is saved without the owner pressing it. Shared rule `web/js/paint.js` / `domain/Paint.kt`, tested with `catalog/paint_tests.json`.
- **No new outbound connections.**

### D69. Owner's manual from links or pasted text; "Engine model"
- **Why:** manuals come in many formats — one PDF, a PDF per chapter, web manuals with one page per link, in-app viewers, scans. Only a text PDF could be read before.
- **What:** Fill from owner's manual now starts with **Find your manual** (button to the maker's owner website from the catalog, or a search hint) and then offers four ways to read it: a saved PDF, upload a PDF, **From links** (up to 20 https links, one per line; each PDF is read in the sandbox and saved with the vehicle's documents, each web page becomes one "page" of text), and **Paste text** (works with any format). The review shows where each value came from ("page 512", "link 2 (host)", "pasted text"). Phone: same options, read by the computer.
- **Not done on purpose:** no crawling or "next page" following (only the exact pasted links), no signing in to maker websites, no OCR of scanned manuals (paste the text or use links instead).
- **New outbound connection** (SECURITY.md #6): only to the links the user pastes, with SSRF protection (public addresses only, pinned connection, redirects re-checked, https/443, size/time limits) — `manual_fetch.py`, no new libraries (Python standard library). Can be turned off: `RW_MANUAL_LINKS_ENABLED=false`.
- **"Engine code" renamed "Engine model"** (e.g. 2GR-FSE): it's NHTSA's engine designation used when ordering engine parts, not a check-engine trouble code.
- **Empty manual-findable specs** say "Not set · type it in or import from owner's manual". Tapping always opens the edit box (typing is never blocked); the box has "Import from owner's manual" (changed in 1.0.38 — the first version jumped straight to the reader) (`catalog.manual_specs`, kept equal to the reader's rules by a test).

### D70. Vehicle section in Specs; several-trim VINs; GVWR/GAWR from more labels and the manual
- **Specs → Vehicle:** VIN, year, make, model and trim are fields of the vehicle (its title), not specs, so they didn't appear in Specs and looked "missing" after a VIN decode. They're now shown first in Specs and edited with Edit vehicle (no duplicate data).
- **Several trims:** NHTSA sometimes returns every trim a VIN could be (2019 Tiguan: "4Motion SE, 4Motion SEL, …"). Then the vehicle's trim stays empty (unknown) and the Trim spec says "One of: …". Tiguan added to `catalog/vin_tests.json`, which now also checks year/make/model/trim on server and phone. "Model / chassis code" → "Series / chassis code" (NHTSA's Series; often not listed).
- **GVWR/GAWR:** one shared parser (`parse_weights` / `StickerParser.parseWeights`, cases in `catalog/sticker_weight_tests.json`) for the certification label (by the VIN) and tire placard: same-line, kg-then-lb, bilingual PNBV/PNBE with FRONT/AV REAR/AR, tables with values on the following lines, dotted labels, kg-only (converted to lb, rounded). A bare FRONT/REAR counts only after a GAWR label, so tire-pressure lines are never read as weights. The owner's-manual reader also proposes GVWR and GAWR. NHTSA only gives a weight *class* range, so it isn't used for GVWR.

### D71. Owner's manual reader covers every manual-listed spec (issue #6)
- **Why:** the reader only knew 14 fields (fluids, capacities, plug, torque, weights), so a manual's wiper, tire, battery… values were ignored.
- **Now** also: tire size / cold pressure (front, rear, spare), wheel size, wiper size (driver, passenger), battery group (BCI "Group 47", JIS "55D23L"), oil filter part number, power steering fluid, fuel octane, seating capacity, curb weight (lb), wheelbase, motorcycle chain size, sprockets, chain slack, fork oil. Specs that come from the VIN or the factory (VIN, engine model, plant, build date, paint…) are left to those sources.
- **Sides:** a value belongs to the side word before it ("Front … Rear …", "driver's … passenger's …", "Spare …"); "Front and rear 36 psi" applies to both; a single tire size or pressure with no side applies to front and rear (the manual means all tires); wipers with no side are not guessed.
- **Headings:** a heading line only carries over to the next line when it has no value of its own (prevents "Fork oil … (10W)" + next line's tire "58W").
- **Units:** torque prefers ft-lb when listed, curb weight "N lb" (same as Decode VIN). Shared list `catalog.manual_specs` (test keeps it equal to the reader's rules).

### D72. More manual specs (bulbs, A/C, drivetrain oils, capacities, motorcycle torques) and their parts
- **New spec fields (25):** bulbs (low/high beam, fog, front/rear turn, brake/tail, reverse, license), A/C refrigerant, spark plug gap, battery CCA, manual transmission oil type/capacity, front differential and transfer case fluid, washer fluid capacity, towing and payload capacity; motorcycles: front/rear axle and drain bolt torque, intake/exhaust valve clearance, idle speed, brake pad wear limit. "Differential fluid" is now "(rear, or the only one)". Car-only / motorcycle-only fields are hidden on the other kind.
- **Only owner's-manual torques:** car manuals give lug nut torque only; drain plug / caliper / suspension torques are service-manual data and aren't read (they can still be typed in as notes on parts or entries). Motorcycle owner's manuals do list axle and drain bolt torques, so those are fields.
- **Manual reader:** bulb tables are read label by label (the bulb number after each light's name, up to the next light); valve clearances split at IN/EX; gear oils combine viscosity and GL rating; "manual transmission" and "front differential" lines no longer feed the automatic / rear fields.
- **Parts:** every bulb, the spare tire, A/C refrigerant, manual transmission oil, front differential and transfer case fluid become parts (types lights_bulbs, tire_replacement, ac_service, transmission_fluid, differential_fluid, transfer_case_fluid). New mapping options: `skip` (no part, e.g. "LED") and `as_is` (battery "Group 47" / "55D23L" used unchanged instead of "Group {v}"). Shared rule `spec_parts.part_number` / `Repository.partNumber`, cases in `catalog/spec_parts_tests.json`.

### D73. Browser-only web manuals (Audi): copy/share instead of scraping
- **Investigated ownersmanual.audi.com:** the page is an empty Angular app shell (content loaded by JavaScript topic by topic), no PDF download, and its data requests are behind AWS WAF bot protection — even a full headless browser got 403. robots.txt allows crawling, but the WAF is a deliberate block.
- **Decision:** do not work around bot protection or ship a headless browser (~300 MB, fragile, against the site's intent). The owner's own browser can open the manual, so the text comes from there:
  - **Android share target** (`ShareActivity`, exported, `text/plain` only, length-capped, control characters stripped): Share → Ratchet Wrench → pick vehicle → manual reader runs on the shared text (connected mode; phone-only explains it needs the computer).
  - **Several pasted sections** (`text` may repeat, up to 20, 300,000 characters total); the review shows "pasted section N".
  - **Clear message** when a link is a JavaScript-only shell (under 100 characters of text plus scripts) or a bot-protection refusal (WAF/CloudFront/Cloudflare/captcha signatures on 202/403/405/429/503).
  - **Checklist** of the manual sections that hold specs (web + phone).

### D74. Phone and computer work independently; VIN beats the manual; newest edit wins (also over deletions)
- **Bug:** reading a manual link on the phone failed when the computer wasn't reachable (the manual reader ran only on the computer). Audit of every phone feature that used the computer: sync / sign-in / settings (inherently the computer's), VIN decode (already falls back to NHTSA), sticker AI (optional; reading is on the phone), recalls (phone → NHTSA directly), **owner's manual (computer only — fixed)**, **history report in connected mode (computer only — now falls back to the phone)**, thumbnails of photos stored only on the computer (shown when reachable).
- **Owner's manual on the phone:** `ManualSpecs.kt` is a line-for-line port of `manual_specs.py` and `ManualFetch.kt` of `manual_fetch.py`; both must give identical results on `catalog/manual_tests.json` and `catalog/manual_link_tests.json` (generated from the server by `tools/make_manual_tests.py`, checked on both sides). PDFs are read with Android's own `PdfRenderer` text API (Android 15+, no new library); older Android: links / paste, or the computer. PDFs read on the phone are kept with the vehicle's documents and uploaded at the next sync. When connected, manuals saved on the computer are listed (downloaded and read on the phone).
- **Contents-page manuals (Ford):** a link with 20+ same-site links is a table of contents; up to 30 topics whose titles look like specifications (capacities, specifications, fluids, bulbs, wheel nuts, parts, towing…, not warning lamps / precautions / how-to) are fetched on the same site, each page trimmed to its own heading, each value labelled with the topic title (the engine variant is in Ford's titles). Quantities that are engine sizes ("– 2.0L", "1.5L/2.0L EcoBoost") aren't capacities.
- **VIN beats the manual** (owner's rule): in `records.upsert` (API, sync, apply) and `Repository.saveSpec`, a spec from the VIN (`vin`/`provider`) is never replaced by one from the manual, regardless of time; the review shows it locked. The owner's own edits still change it, and a later VIN decode still replaces manual values.
- **Newest edit wins, also over deletions:** an edit newer than a deletion brings the record back (not for vehicles, and not when its vehicle is deleted); an older edit stays deleted. Everything else was already record-level newest-wins (specs per vehicle + field).
- **Manual reader crash (issues #8, #12; 1.0.45):** "drivers" / "passengers" (no apostrophe) or a curly apostrophe made the side lookup raise `KeyError` → HTTP 500 on real Toyota/Lexus manuals. The side word is now normalised the same way on server and phone, the shared cases include it, and a line the reader can't handle is logged and skipped instead of failing the whole manual. Found by running the real 684-page manual through the real code path (the earlier tests used short synthetic manuals).

### D75. Test on real data: manual reader, recalls, VIN decode; Carfax on the phone (issues #7–#12)
- **Method:** the first reader tests used short made-up manuals, which is how the Error 500 (#8, #12) got through. Now real text is part of the tests: excerpts of the real 2015 Lexus RC 350 owner's manual (Toyota OM24636U; `server/tests/real_lexus_excerpts.json`) and the spec topics of the real 2025 Ford Escape online manual (`real_ford_excerpts.json`), checked by eye in `test_real_lexus_manual_pages_give_the_right_values`; the same pages are in `catalog/manual_tests.json` so the phone must read them identically. The full 684-page Lexus RC and 960-page Lexus LX 570 PDFs and Ford's 956-link contents page were also run through the real code path (not committed). Live NHTSA tests (`RW_LIVE_TESTS=1 pytest tests/test_live_nhtsa.py`): recalls for six real vehicles, the real Tiguan VIN; skipped by default so the normal test run never depends on a website.
- **What real manuals taught (all fixed, both ports):** letter-spaced PDF headings ("Ti r e  s i z e") → `unkern`; index/contents lines (dot leaders) and "(→P. 211)" page references skipped; recommended pressure must be 20–70 psi and not follow "below / between / add / exceed"; GVWR/GAWR must follow the label with no "over / exceed / less than" between; "…or less" definitions ignored; payload ≥ 300 lb, towing ≥ 500 lb; spark plug = maker + code (never a model name) with the gap from the line under "Ignition system"; "(spare)" items don't count as the front/rear tire; "f t •lbf" / "N•m" torque units; "18  8J" rim size without ×; "LED" only as a light's own entry; duplicates that differ only in spacing / a trailing "(ILSAC GF-5)" merged. Ford's layout: the topic title is the context for its table ("Capacities / Variant / Quantity / All. / 2.25 gal"), fluids are named by spec code (WSS-M97B57-A2, WSS-M2C949-A, "DOT 4 LV"), Motorcraft part numbers for oil/air/cabin filter, spark plug (SP-597-X), battery (BAGM-48H6-760 = group 48 (H6), 760 CCA) and wipers (WW-2502-A (driver side)). New specs `air_filter_part`, `cabin_filter_part` (→ Parts).
- **Contents-page manuals:** topics are ranked (Capacity and Specification 6, Bulb 5, Specification 4, Capacity 3, wheel nuts / parts 3), "changing / viewing / roof rack / Mexico" skipped, at most 30 kept in manual order; the vehicle's engine size (specs `displacement_l`) boosts its pages and demotes others' (−1) when there are more than 30. Each topic is cut at its "Owner's Manual Feedback" form.
- **Recalls / VIN decode (#11):** could not be reproduced (NHTSA answers for every real vehicle tried); both hid the cause (the phone even replaced "HTTP 503" with a generic text). Now three attempts with pauses, and the message names the reason (HTTP code, DNS, certificate, timeout, refused, dropped) on server and phone, plus the "Check my VIN on NHTSA" link; the reason is also logged.
- **Layout (#9, #10):** `.form-grid { align-items: start }` (a hint line under one field stretched its neighbour's rows); the VIN box and Decode button now share one row (label above, hint below) instead of centring the button on the whole field. Measured in a browser: same top and bottom.
- **Carfax on the phone (#7):** it never existed on Android (web/desktop only), so it was "missing" rather than removed. Added an Import Carfax button: the PDF goes to the user's computer (the only place that can read Carfax's two-column layout: text WITH positions from the sandboxed reader), the phone reviews the records and applies them there, then syncs. NOT ported to read on the phone by itself: that needs Android 15's text-position API and real Carfax PDFs to verify, and none were available — the screen says what's needed when the computer isn't reachable. Shared fixture `catalog/carfax_api_sample.json` keeps the phone's screen and the server's schema in step.

### D76. RockAuto as a retailer (issue #20)
- **How its links work** (checked once against the live site): `/en/partsearch/?partnum=<number>` opens the part-number search filled in; `/en/catalog/<make>,<year>[,<model>]` opens a vehicle's page; there is no free-text search URL (so no `?q=`). Engines are numeric IDs, so the person picks engine and category on the site. Order: OEM number → vehicle page (year + make saved) → home page, each with a note. Never claims fitment. No affiliate, no tracking. Same logic in `shopping.js` and `Shopping.kt`, tested against `catalog/shopping_tests.json`.
- **Research etiquette:** RockAuto's robots.txt disallows AI crawlers; requests stopped after a handful, no scraping or private APIs.

### D77. Feedback & Support (issue #19) and the update-cancel fix (#23)
- Settings → "Feedback & Support": two rows (`bug`, `lightbulb` icons; chevron right). Suggestions reuse the bug-report pipeline (`send_issue(..., labels=)`, same limits and defusing); labels are `user-report` only. Server `POST /api/feature-request`; phone `BugReports.sendSuggestion`; without a key both open a pre-filled GitHub issue with `labels=user-report`.
- **#23:** the in-app update ran in a screen-scoped coroutine; leaving the screen cancelled it near 99% and the cancellation showed as a failure. It now runs in an app-level scope (one at a time) and cancellation is never reported as a failure.

### D78. Docker image published; Mac/Linux desktop builds dropped
- **Why:** Mac and Linux users are better served by Docker (one image, `docker compose pull && docker compose up -d`, data kept in a named volume) than by two more desktop builds that can't be tested on real machines here and slow every release. Windows (no Docker needed for most people) and Android stay.
- **How:** a `docker` job in the release workflow builds `server/Dockerfile`, starts it and checks `/api/health`, then pushes `ghcr.io/dannyspace21/ratchet-wrench:1.0.N` and `:latest` using Docker's own CLI and the job's `GITHUB_TOKEN` (`packages: write` for that job only; no third-party actions). `publish` needs it, so a release is never partial. `docker-compose.yml` uses that image (`RW_IMAGE` overrides) and keeps `build:` for source builds.
- **Limits:** amd64 only; the package starts private and the owner makes it public once (docs/DOCKER.md); not run on a real Docker daemon in the build sandbox (none available), so the first release run is the real test.

### D79. Test on the real platform: Android emulator gate; regex crash (1.0.47)
- **What happened:** 1.0.47 crashed on opening Settings: `Regex("(?U)\\s+")` is fine on the desktop JVM (where unit tests run) but Android's regex engine (ICU) throws `PatternSyntaxException`. Fixed in 1.0.49 with `uRegex()` (falls back to the plain pattern on Android) plus a test that forbids a literal `(?U)`.
- **Gate:** the release workflow now has an `emulator` job: install the signed, R8-shrunk release APK on an Android 16 emulator (KVM), open Settings, Feedback & Support and the forms, then run the Android `monkey` with two seeds; any fatal exception fails the job and `publish` needs it, so a crashing build is never released. Script: `scripts/emulator-smoke.sh`.
- **Limits:** not run in the build sandbox (no virtualization); the first CI run is its real test. Monkey is random, so it's a safety net, not proof of every screen.

### D81. Big owner's manuals (issue #25)
- A Mazda 6 manual PDF failed on the phone as "too large": the phone held the whole download in memory with a 40 MB cap, and the server's PDF limit was also 40 MB (and a manual kept with the vehicle would have been refused when it synced). Now the phone streams a downloaded PDF to a temp file (`ManualFetch.streamToFile`, tested with a 60 MB stream), safety cap 1 GB, shows download and "page N of M" progress; the server default `RW_MAX_PDF_MB` is 200 (was 40; max 500 — the Docker container has 1 GB of memory, so it's a safety limit, not unlimited). There can't literally be no limit on a phone or a 1 GB container; the limits are now far beyond any real owner's manual and the message names the limit.

### D80. Four record classes; database migrations (issue #18, phases 0-4)
- **Classes:** `kind` is now maintenance | repair | inspection | expense ("Ownership expense"). The shared catalog gives each type a `kinds` list (catalog/build_catalog.py `type_kinds`); it only filters the Add Entry pick list — a record keeps the class it was saved with, an edited record keeps its saved type, and nothing is reclassified automatically. Owner's rules: registration/insurance/detailing = expense, scheduled service = maintenance, recall = repair, inspections their own class; no parking/tolls/storage. No new column (kind is text), so no schema change was needed.
- **Metrics:** ownership expenses count only when asked for (kind filter) — they are not work on the vehicle; inspections are service work. Same rule on web (`metrics.js`) and phone (`Metrics.kt`), hand-worked cases in `catalog/metrics_tests.json`. The history report/PDF and the history totals show every class.
- **Compatibility:** `/api/health` lists `entry_kinds`; the phone reads it at each sync, offers only the classes its server knows and holds back (still queued, with a plain message) records an older server would refuse. An unknown class from a newer app displays as Maintenance and is never dropped.
- **Migrations (`server/app/migrations.py`):** `create_all` never adds columns to existing tables, so new columns would be missing on every installed copy. Now `PRAGMA user_version` + ordered steps; baseline 1 = the layout through 1.0.54; a copy of the database is saved before the first step; each step is an explicit transaction (Python's sqlite3 does not make DDL transactional by itself — a test caught that); a database from a newer app is refused with a clear message. Phone (Room) migrations come with the first phone schema change (phases 5-6).

### D84. The owner places every type under one kind (issue #18)
- The first placement (most types valid as both maintenance and repair) let wear items such as the oil and cabin filters show up under Repair. The owner reviewed the whole list in a "Maintenance or Repair Sorter" page and decided each type: **each type is in exactly one kind**. Rule of thumb they set: a part that wears out and is replaced on schedule or when worn is *maintenance*; something that broke, failed or was damaged is *repair*; checks are *inspection*; insurance/registration/detailing are *ownership expense*. "Custom / other" stays open to all four kinds.
- Their changes to my defaults: A/C service, chain replacement, fuel filter, sprockets and TPMS sensor → repair; engine/transmission mounts and locks/keys/fob battery → maintenance; tire pressure → inspection. They kept all 17 interior/body types I proposed (seat tear, power seat, seat belt, dashboard crack, headliner, dome light, carpet/mats, cabin cleaning, power window, loose trim, sun visor, mirror, door handle, bumper, headlight lens, rust, wiper motor) and added **Rewiring** (Electrical) and **ABS** (Brakes). The catalog has 99 types now; every new type has an icon.
- The single source of truth is the four lists in `catalog/build_catalog.py` (`MAINTENANCE_TYPES`, `REPAIR_TYPES`, `INSPECTION_TYPES`, `EXPENSE_TYPES`); the build fails if a type isn't in exactly one of them. The web app, the phone and the server all read `catalog.json`, so they cannot disagree.
- Still true: the kind only decides what Add Entry offers. A record already saved keeps its kind and an edited record keeps its saved type. The "Review my old entries" panel (D83) now proposes the type's kind for every record saved under a different one (never automatic; each change is confirmed; "Keep as is" hides it). Shared cases: `catalog/review_tests.json`.

### D83. Itemized costs, parts per entry, review of old entries (issue #18, phases 5-7)
- **Itemized costs (phase 5):** `entries` gains nullable `parts_cost_cents`, `labor_cost_cents`, `other_cost_cents`; **`cost_cents` stays the total** and is what every screen, report and Metric uses (nothing in Metrics changed). The server fills the total from the breakdown only when no total is given (`records.fill_total_from_breakdown`); a typed total that differs (tax, fees, a discount) is kept as typed. An empty breakdown is `null` — "not itemized" is never shown or summed as $0.00. The forms (web, phone) fill an empty total from the breakdown and never overwrite one the person typed.
- **Parts per entry (phase 6):** new synced table `entry_parts` (name, brand, part number, origin oem/aftermarket/unknown, quantity, unit cost, notes, optional link to a saved part) with the same sync fields, soft delete, ownership checks and generic CRUD routes (`/api/entry_parts`) as every other record. It stores only what the person entered — never filled from "compatible"/"recommended" data, never created automatically; `parts_used` (free text) is kept as is. Parts must belong to an entry of the same vehicle; they go when their entry or vehicle is deleted.
- **Database:** migration steps 2 (columns) and 3 (table) on the server; Room 3 → 4 on the phone is an automatic migration (additions only; Room generated and checked `schemas/…/4.json`). Tested on a real 1.0.54-shaped database (server) and a real version-3 database (phone): data intact, new columns empty.
- **Compatibility:** `/api/health` lists `features` (`itemized_costs`, `entry_parts`). An older server refuses unknown fields (422) — so the phone never sends the breakdown to a server that doesn't list the feature, keeps it locally (`keepBreakdown`, also when pulling), and queues the parts (own request, after their entry) until the server is updated. Old phones still work with a new server (no `entry_parts` in their push is fine). `SyncCompatTest` runs the real sync code against a small fake old/new server.
- **Reports:** both PDFs (server `report.py`, phone `LocalReport.kt`) add "Installed: …" and "Cost breakdown: …" lines, written by one rule each and checked against the shared cases in `catalog/entry_detail_tests.json` (server, web and phone tests).
- **Review my old entries (phase 7):** a *proposal* list, never an automatic change. Only the owner's decisions are proposed (`proposeKind`, shared cases `catalog/review_tests.json`): insurance/registration/detailing → Ownership expense, inspection/emissions → Inspection, recall → Repair. An oil change saved as repair, a brake job saved as maintenance, "scheduled service", accident damage etc. are never proposed. Each change needs a confirmation (single or ticked); the confirmation says totals will move. "Keep as is" is remembered per device (browser storage / phone settings) — no new database field, so nothing else can change.
- **Limits:** the phone's new screens and sync tests run in CI (Robolectric can't download its native library in the build sandbox); the web flow and all server paths were run here, the web in a real browser.

### D82. Owner's manual: oil grade per engine, FL-22 coolant (real 2021 Mazda6 manual)
- Read the real 635-page Mazda6 manual. The reader already found the oil grade (as four unlabelled options), capacities, ATF FZ and DOT 3, but not the coolant: the table says only "Coolant  FL-22 type" and the coolant rule wanted a two-word name. Now a coded coolant (`FL-nn`) is returned as `FL-22`.
- An oil grade/capacity differs by engine and region, and the manual says so in headings (the 2.5 takes 0W-20 in U.S.A./Canada, the 2.5T takes 5W-30). Each oil option's snippet is now prefixed with the engine (and the region heading before it) named within the five lines above the value, gathered across every place the same value appears — only the manual's own words (`SKYACTIV-G 2.5T`, `2.0L EcoBoost`, …); a grade the manual doesn't tie to a named engine (the diesel's 0W-30 on a page with no engine number) gets no label. The value itself stays clean (`0W-20`). Same in `manual_specs.py` and `ManualSpecs.kt`; shared case `real_mazda6_2021_excerpts` in `catalog/manual_tests.json` (fixture `server/tests/real_mazda_excerpts.json`).
- Not done (not found as text in this PDF): spark plug gap, wiper sizes, filter part numbers.

### D85. Alpha tab, phase 1 (issue #16)
- A new **Alpha** tab on each vehicle, beside Metrics (both always on; Metrics is untouched and pinned by tests), on web/desktop and phone together. It only reads the vehicle's own records; no example data anywhere. #17 (purchase price) is a separate later release.
- One filtered list feeds every figure (`web/js/alpha/calc.js`, `AlphaCalc.kt`), checked against the same hand-made cases (`catalog/alpha_tests.json`) in JS and Kotlin. Ownership expenses are off until asked for; a record with no cost counts and adds $0; "not itemized" is never zero; date ranges reuse Metrics' rule.
- Charts are built in (no library): monotone cubic curves that never overshoot (property-tested). Web CSS stays CSP-clean (`style-src 'self'`; styles set via CSSOM). Fonts (IBM Plex Sans/Mono, Geologica, SIL OFL) are bundled on web and Android; licenses in `web/fonts/LICENSES.txt` and `font-licenses.txt`.
- Phone UI tests run in CI only (Robolectric can't run here); the phone code compiles and the shared calc was verified against an independent Python reference.

### D86. Alpha phase 2a: maintenance intelligence, components, recurring repairs (issue #16)
- **Rules** (web `alpha/calc2.js`, phone `AlphaCalc2.kt`, both checked against `catalog/alpha_phase2_tests.json`, which an independent Python reference writes — `catalog/build_alpha_phase2_tests.py`): a component is the record's type (a custom record is its own exact typed name, never merged); gaps are between consecutive records; a mileage that goes down is flagged as a likely typo and left out; months are whole tenths (days × 16 ÷ 487, half up); the typical gap is the median; a reminder is compared only when there is exactly one enabled reminder with an interval ("on" within ±10%, else "long"/"early"); frequencies use the whole filtered history so every row compares fairly; "Lifetime" only for the wear-item list, everything else says "time between records"; a recurring repair is a Repair-kind record followed by another of the same component within the window (calendar months OR miles, inclusive, default 12 months / 12,000 mi, adjustable).
- **No guessing:** a record with no mileage never gets one estimated ("needs two mileages"); one record is "needs two records"; nothing is a prediction, only what was recorded.
- **Wear-item list** lives in the shared catalog (`wear_items`) so web and phone read one list.
- **Release split:** A2a now; the Timeline (lanes by system) is A2b.
- **Limits:** the phone's screens and shared-case tests run in CI (Robolectric can't download its native library in the build sandbox); the web was run in a real browser (77 checks) and looked at on desktop and phone widths.

### D87. Alpha phase 2b: Timeline (issue #16)
- One lane per **system** (owner's choice), most records first, dots oldest first, colored by kind; the time axis follows the filter bar's range (All time / 5 years / 2 years / 12 months) and runs from the range start (or first record) to today (or the last record). Dots within 10px in a lane are grouped into one dot showing the count; picking a dot lists its records with links.
- Mileage is shown exactly as recorded and is never estimated ("mileage not recorded").
- Same shared cases as phase 2a (`catalog/alpha_phase2_tests.json`, now with a `timeline` result and a record on each side of the "last 12 months" boundary). Writing them caught a bug in the independent reference (it started the range one day early); the app already matched the Metrics tab's rule.
- Web chart scrolls sideways at phone width and opens at the newest records; the phone's chart does the same. Dots work from the keyboard (web).
- Fixed: the phase 1 spending chart drew an invalid empty path (console error) when a filter left no records.

### D88. Issues 30-34 (owner's reports from the phone)
- **#30** The form and its button are **Add Service** / **Edit Service** (phone and web); the records can still be a repair, inspection or expense.
- **#31** The Garage's shopping button is the plain basket (new `basket` icon; `basket_plus` stays on "add to list") with only the count; the web menu link matches (its accessible name is still "Shopping Cart").
- **#32** Maintenance chart: at most one date label per ~56 units, counted back from the newest. Back from a record keeps your place: the phone no longer draws the "No history yet" page while records load (that made the list forget its position); the web remembers the scroll position when you open a record.
- **#33** The blank screen was a second Back tap landing on the exiting page's Back button, which popped the Garage (the last screen). `NavHostController.safeBack()` never pops the last screen; every screen uses it. Phone test: two instant Back taps leave the Garage.
- **#34** The Alpha list leaves room for the keyboard (`imePadding`) and the two window fields scroll themselves into view when focused.

### D89. Alpha phase 3a: Parts intelligence (issue #16)
- **Four levels, never a guess:** (1) confirmed installed = parts listed on a record (`entry_parts`); (2) mentioned = the record's free-text "Parts used", shown as written, never parsed; (3) compatible or reference = saved part numbers (`parts`) and part-number specs (VIN, sticker, manual, typed), always labelled "not proof anything was installed"; (4) unknown = a component with records and none of the above. A saved number or a spec is never reported as installed (tests pin this).
- **Owner's decisions (Nov 30):** show level 3 for components that have no records yet; flag a saved number that equals an installed one (equal after ignoring spaces, dashes and case, 4+ characters); parts spend stays separate from the itemized "Parts" cost on Spending (both labelled, never added); brand spellings are merged (A3b); shipped as two releases, A3a (this) and A3b (OEM vs aftermarket and brands).
- **Same fact twice:** the app saves a part for every part-number spec, so a saved part whose number equals a spec's number in the same component is dropped and the spec stays (it carries the source).
- **Shared cases** `catalog/alpha_phase3_tests.json` (independent Python reference `catalog/build_alpha_phase3_tests.py`; deleted parts, records, specs; blank "parts used"; custom components; matching numbers that differ only in dashes or case). The system filter applies to level 3; the time, kind and who-did-it filters apply to records only.
- **Local check for the phone's logic:** `tools/kotlin_logic_tests.sh` runs the Alpha calculation tests on the JVM (Robolectric can't download its native library here); the screen tests still run in CI.

### D90. Build caching (CI)
- Release run 78 failed before any test ran: Maven Central answered "429 Too Many Requests" while Gradle downloaded a Robolectric jar. Retrying a rate-limited server is not a plan, so the release workflow now keeps what it downloads: `actions/setup-java` with `cache: gradle` (Gradle caches and wrapper, keyed on the Gradle files) and `actions/cache` (pinned by commit, v6.1.0) for Robolectric's Android runtime jars in `~/.m2/repository/org/robolectric`. CodeQL's Android build uses the same Gradle cache.
- The release workflow runs only on pushes to main and by hand, so only trusted builds write its cache. The first run after a Gradle-file change still downloads once.

### D91. Alpha phase 3b: OEM vs aftermarket and brands (issue #16)
- **Confirmed installed parts only** (the parts you listed on records in view). OEM, aftermarket and "not sure" (anything else is "not sure"): number of parts, units, and spend = unit cost x quantity. A part with no unit cost is counted ("cost not entered") and adds nothing; a group where every part is unpriced says "cost not entered", never $0.00. Spend is kept apart from the record's itemized "Parts" cost on Spending (owner's decision 4); the two are never added.
- **Brands are merged (owner's decision 3):** the key is the brand with everything that is not a letter or digit removed, lower case, so "Wix", "WIX" and "W.I.X." are one brand. The name shown prefers a spelling with mixed capitals ("Toyota", "AcDelco"), then ALL CAPS ("BMW"), then lower case (owner's request, so "Toyota" is shown rather than "TOYOTA"); within the same style, the spelling used most often, then the one on the newest record (then the larger part id); the other spellings are listed ("also written ..."). A part with no brand is counted apart ("brand not entered"). Order: spend, then parts, then key.
- Shared cases: the same `catalog/alpha_phase3_tests.json` (a `summary` in each case; new records with several spellings, an unpriced part, a made-up origin); JavaScript, Kotlin and the Python reference agree.

### D92. Alpha phase 4: the vehicle knowledge graph (issue #16)
- **One release** (owner's decision), data and picture together. Owner's decisions: records collapsed under their component by default; service providers are nodes (DIY records link to "You (DIY)"); dates, mileage and costs appear on the selected node's text card, not on the picture; a size guard at 300 nodes.
- **Every line comes from a stored field.** vehicle -> system -> component "contains"; component -> record "serviced by" / "repaired by" / "inspected by" / "recorded as expense", and **"replaced" only when that record has an installed part** (a record alone can't prove a replacement); record -> part "installed"; part -> brand "made by" (brands merged as on Parts); record -> provider "done by" (shops merged by spelling; a shop record with no name goes to "Shop (name not entered)"); component -> saved part number or spec: **dashed "compatible (not verified)" / "spec (not verified)"**, never "installed". The graph is built on the Parts view's levels of certainty (phase 3).
- **Size guard:** more than 300 nodes -> only the vehicle, systems, components and references are kept, and the screen says so (narrow the time range or system to get the records back).
- **Layout:** a small built-in force simulation (no library): fixed seed, a ring of systems around the vehicle, every other node seeded near its parent, a fixed number of steps, overlaps resolved, then it stops; it is only recomputed when the set of things on screen changes, and nodes that already have a place keep it, so opening a component moves little. The web and the phone use the same method; the two are checked by properties (repeatable, finite, no overlaps, connected nodes closer than unrelated ones, new nodes near their parent, a 300-node graph in seconds), not by exact positions.
- **Always a text list:** the same graph as a nested list (system -> component -> records -> parts), keyboard and screen-reader friendly, and every node's details are text.
- **Shared cases** `catalog/alpha_phase4_tests.json` (independent Python reference `catalog/build_alpha_phase4_tests.py`, including a 320-record case for the guard): JavaScript, Kotlin and the reference agree on every node and line.

### D93. Issues 35-38 (owner's reports from the phone)
- **#35** The Garage's settings button is just the gear (the screen reader still says "Settings"; the web menu matches). Every cost field (Total cost, Parts, Labor, Other, Unit cost) shows the currency symbol in front of what you type (a prefix on the phone; drawn by CSS on the web, so it is not part of the label's text).
- **#36** Maintenance chart taps use the real 2-D distance (before, only the horizontal distance counted, so empty space opened a record). Touching shows a ring and line where the finger is and which dot it is closest to; lifting the finger on (or within 22dp of) a dot selects it, with its date and value and an "Open the record" row; lifting on empty space selects nothing.
- **#37** An opened component lists every record, oldest first, with the time and miles between each pair ("2 records" now shows 2 rows and 1 gap). The component rows of the shared phase 2 cases now carry `ids` (the records in order).
- **#38** The knowledge graph: a legend sits above it and the explanatory text is gone (the dashed-line meaning is in the legend; the large-history note stays when it applies). It opens on the **first layer only**: the vehicle, its systems and its providers. A system opens its components, a component its records, and **a provider opens ALL the work it did, in every system** (their components open too); providers hang off the vehicle with a "work done at" line (a new line in the shared phase 4 cases). Records are named by date on the picture (their component is the line they hang from). **Tidy** starts the picture again with 1.5x the room; **Collapse** returns to the first layer. Labels are placed in priority order (selected, its neighbours, vehicle, systems, shops, components, the rest) and one that would sit on another is left out. The picture can't be dragged out of its frame (clipped and clamped).

### D94. Owner's clarifications on issues 36 and 38, and Alpha sections as tabs
- **Graph first layer = the categories only.** Shops and DIY are not their own bubbles at the start (I had put them on the first layer; the vehicle -> provider line is gone from the shared cases). They appear with the records they did. Tapping a shop draws lines to every component it worked on, with how many jobs ("3 jobs"), and opens those components WITHOUT opening all their records, so a shop that did everything (DIY) no longer floods the picture; the lines are worked out from the records. The picture opens with the vehicle and its systems; a system opens its components; a component opens its records.
- **Always laid out again and fitted.** Every time the set on screen changes, the whole picture is laid out from scratch (not nudged from the last one) with room that grows with how crowded it is (up to 2x), then fitted to the frame. **Tidy up** gives it 1.3x more room each press (up to 2.4x); **Collapse** returns to the first layer. The two buttons wrap so they are always in view. The zoom floor is 0.1 so a very large graph can still be fitted and moved.
- **Maintenance chart (phone):** while a finger is held on the chart the chart owns the touch (the events are consumed), so moving up or down no longer scrolls the page; the reminder and median lines are named in a legend under the chart instead of labels on it (their labels collided when the two lines were close).
- **Alpha sections are tabs** (Overview, Spending, Maintenance, Components, Timeline, Parts, Graph), with the filter bar, the active filters and Reset staying on top for every tab; the open tab is remembered per vehicle (web) and while the screen is open (phone). The web's left section list is gone; its tabs are real tabs (role, arrow keys).

### D95. Knowledge graph rebuilt as an incremental, persistent simulation (owner: "the knowledge graph still sucks")
- **Assessment first** (`docs/GRAPH-LAYOUT.md`): G6 (MIT, ~1.35 MB raw / ~380 KB gzipped, 11 dependencies) and Cytoscape.js + fCoSE (MIT, ~750 KB raw / ~200 KB gzipped) are web-only: neither runs in Compose, so the phone would need a WebView (a second, different graph) or a port, and fCoSE is a one-shot layout (it can start from current positions and fix nodes, but it does not animate or settle by itself). The web app has no build step and a strict `script-src 'self'`. Decision: **improve the custom layout, with one algorithm written identically in JavaScript and Kotlin** (`web/js/alpha/graph-sim.js`, `AlphaGraphSim.kt`). The old one-shot layout is removed.
- **Incremental, not recomputed.** Nodes that stay keep their place; new nodes are seeded in a fan around their parent, facing away from the rest of the picture; only the neighbourhood of the change is warmed (by hops and by cluster), far clusters are nearly frozen; an opened node asks for personal space that grows with what it holds, so neighbours are pushed aside smoothly.
- **Clusters:** each system is a cluster centre that holds its members in a radius that grows with its size; clusters repel by size; a soft dashed outline is drawn around each.
- **Persistent and cooling:** a few steps per animation frame (`requestAnimationFrame` / `withFrameNanos`) until the simulation settles, then it stops and nothing runs (also paused while the page is hidden or the picture is not shown; reduced-motion settles at once). Dragging a node pins it (it stays through later changes); Tidy up releases pins and re-settles with more room; Collapse goes back to the first layer. The camera follows the picture until the user pans or zooms.
- **Routing and reading:** curved lines (lines between different systems bow out), the selected node's lines and the path back to the vehicle stand out and everything else fades, dashed = not verified, solid = from a saved record, dotted = a shop's derived "worked" line; at most 8 line labels, only the selected node's, only where there is room. A path bar (vehicle > system > component > record) climbs back up and closes what is below.
- **Labels:** chosen by priority, never overlapping, re-chosen only when the picture settles, the zoom changes or the selection changes (so they do not flicker while moving); records, parts, brands and compatible numbers name themselves when zoomed in or next to the selection.
- **Unchanged:** the data model, node types, colours, line meanings, the four parts-certainty levels, the 300-node guard and the Metrics tab. Tests: `web/tests/graphsim.test.mjs` and `AlphaGraphSimTest.kt` check, on deterministic graphs of about 12 / 50 / 150 / 300 nodes, no overlaps, locality (a far cluster barely moves when another opens), repeated open/close, pinned nodes staying put, settling inside a step limit, repeatability and a speed budget; the browser suite checks that the picture stops moving, the path bar, curved lines and a dragged node staying put.

### D96. Graph size guard raised from 300 to 3,000 things
- Owner: on real data, tapping a component (Brake pads) or its number did nothing. Cause: the old guard dropped every record, part, brand and shop once the whole history passed 300 things, so components had nothing to open. With progressive disclosure only what is opened is drawn (the simulation handles several hundred on screen), so the guard is now 3,000. The shared cases (`catalog/build_alpha_phase4_tests.py`, `LIMIT`, and a 3,100-record bulk case), `calc4.js` and `AlphaCalc4.kt` agree.

### D97. Alpha sub-menu (owner chose sample A)
- The Alpha sections are an underline sub-menu directly under the Alpha tab (like History / Metrics but smaller and blue-grey, `--sub` / `--sub-on`), in this order: Overview, Spending, Maintenance Intelligence, Knowledge Graph, Timeline, Components, Parts. The filter bar and active filters sit under it. The "Experimental view" banner and the section names repeated as headings inside cards (Maintenance intelligence, Components, Timeline, Parts intelligence, Knowledge graph) are removed on web and phone. Descriptive widget titles (for example "Spending by system") stay.

### D98. Phone graph taps only found the first layer
- Cause: the touch handler (`pointerInput(Unit)`, which never restarts) hit-tested the node list captured when the screen first drew, which held only the vehicle and systems. Components, records and the rest were drawn but could not be tapped or dragged. It now tests the simulation's own live node list. The web graph was not affected (its click handlers belong to each node).

### D99. Graph labels: every node named, four spots, then a short form
- Owner: after digging deeper, nodes had no names ("I have to guess"). Records, parts, brands and compatible numbers were only named when zoomed in, and any colliding label was dropped. Now every node gets a label, placed in priority order (selected, its neighbours, vehicle, systems, shops, components, parts, records, the rest), trying below, above, right and left of its bubble, then a shortened name (11 characters); bubbles are obstacles too, so a name never covers a node. Only a label with no free spot is left out (zoom in or select it). Labels keep their offset from the node so they move with it. Web: label text keeps the same on-screen size at any zoom (it used to shrink with the fitted picture). Phone and web use the same rules.

### D100. Vehicle photo diagnostic (issue #39, cause not yet found)
- Owner: editing a vehicle, taking a photo with the camera, Done, Save: the photo shows neither in the Garage nor on the vehicle screen. Reading the code did not find the cause (camera result, save, local query and sync all look right). The phone now records the last steps (camera result and whether the file exists; save with or without a photo; the stored record read back; upload dropped/refused/done) and adds them to the bug report's details.

### D101. Vehicle photo (issue #39): the vehicle's photo pointer
- Cause: the vehicle keeps `photo_attachment_id` (its chosen photo). A car that already had a photo kept pointing at the old one, and the Garage prefers that pointer, so a new photo was saved but never shown. Saving a new photo now sets the pointer to it. The upload badge is no longer shown on the Garage/vehicle avatar (a photo waiting for the computer is still the vehicle's photo); it stays on the photo in the form.

### D102. Graph names: one shared placement function, taller phone graph, readable badges
- Owner (1.0.91): opened nodes still had no names on the phone, and the numbers in the bubbles were unreadable in light mode. Cause: the phone's frame is small in pixels, and the placement tried only four spots at one size, so almost every name was dropped; the badge digits were always dark. The placement is now one plain function written identically in JavaScript and Kotlin (`graph-labels.js`, `AlphaGraphLabels.kt`) with tests at a phone's and a desktop's pixel size: full size, then smaller type (to 68%), then a shorter name; eight spots (four sides and four corners); never over another label or bubble; always inside the frame; the selected node always named. The phone's graph is 520dp tall (was 380dp). Badge text is dark or white by the bubble's brightness. A node with no free spot stays unnamed until zoom or tap.

### D103. Phone graph names: a cached function reference saw only the first picture
- Found by rendering the phone screen locally (Robolectric, with Maven Central's Google mirror because Central answered 429): after opening a component the picture had 13 nodes but the naming step saw 3 — the vehicle and its systems. `rememberUpdatedState(::chooseLabels)` held a function reference the Compose compiler had cached from the first composition, so it kept reading that composition's node list. The naming step now reads the nodes, lines, selection and neighbours through `rememberUpdatedState` values that every composition refreshes. The same render showed the fit cap was 1.6 pixels per unit (right on the web, a third of the size on a ~2.6x phone); it is now 1.6 dp. The phone screen test now opens a component, switches to the picture and saves a screenshot (`build/metrics-shots/graph-open.png`).

### D104. DIY-only graph and the "DIY & Shop" label
- Owner: with the DIY only filter a "You (DIY)" node repeats what the filter says, so the graph leaves it out (web and phone, `prov:you` and its lines); "DIY & Shop" keeps it. The filter's first option, and the Overview card, read "DIY & Shop" (was "DIY and shop"). The data model and shared cases are unchanged (the node is dropped by the screens, not by `buildGraph`).

### D105. Issue #17: purchase information and the Ownership Cost Analysis (release 2.0.0)
- **Data:** four optional fields on a vehicle: `purchase_price_cents`, `purchase_date`, `purchase_mileage`, `purchase_type` (new, used, leased, gifted, other; empty = not entered). Server migration step 4 adds them as nullable columns (every existing vehicle keeps working, nothing is backfilled), the phone's Room database goes to version 5 (automatic migration, nullable columns, `purchase_type` defaults to empty), and the sync sends them only to a server that lists the `purchase_info` feature (an older server refuses unknown fields, so the phone keeps its own copy). An empty field is sent as `null`, which also clears an earlier value. "Unknown is never zero": a price of 0 (a gift) is a real price; no price is no figure. Room for a later *estimated market value*: one more nullable column and one more migration step; nothing is added until it is used.
- **Where it shows:** the Add/Edit vehicle form (web and phone, "How you got it (optional)"); History, on its own line *before* the running costs and never added into them; Sauron > Ownership Cost. Metrics and the existing vehicle workflows are unchanged.
- **The calculation** (`calc5.js`, `AlphaCalc5.kt`, independent Python reference `catalog/build_alpha_phase5_tests.py`, 14 shared cases): records counted are those dated on or after the purchase date (earlier ones belong to a previous owner, for instance from a Carfax import, and the screen says how many were left out); with no date every record counts. *Lifetime maintenance* = maintenance + repair + inspection costs; *ownership expenses* = expense records; **total recorded ownership expenditure = purchase price + maintenance + ownership expenses** (the issue's "recorded ownership expenses" is read as everything recorded after the purchase); ratio = maintenance / price (shown as a percent, needs a price above zero); average annual = total per 365.25 days (needs the price and at least 30 days of ownership); per 1,000 miles/km = maintenance over the distance since purchase (needs both mileages and a positive distance); trend = spending per year of ownership (year 1 starts on the purchase date, a new year on each anniversary), or per calendar year with no purchase date. A record with no cost is counted ("1 of 2 records have a cost") but adds nothing. Every figure that cannot be worked out shows why. Everything is recorded; nothing is estimated, and the page says so.
- **Not the filters:** this section always covers the whole ownership period (the filters would make "since purchase" meaningless); the page says so.
- **Placement:** the new tab sits after Spending: Overview, Spending, Ownership Cost, Maintenance Intelligence, Knowledge Graph, Timeline, Components, Parts.

### D106. Sauron and the 2.0 version numbers
- **Sauron:** the experimental "Alpha" tab is called **Sauron** on the web and the phone (owner's choice, changeable later). Internal names (files, the `/alpha` address, the Alpha* classes) are unchanged so nothing breaks.
- **Version numbers restart at 2.0.0** (2.0.0, 2.0.1, ...), counted from the run recorded in `.github/version-base` (the run that published 2.0.0). Visible everywhere: the app's version, the APK file name, the release title, the Docker tag, the release notes entry.
- **What stays the same, and why:** the release *tag* stays `v1.0.<build number>` and the Android version code stays build × 1000. Installed phones find updates by that tag (`Updater.kt` accepts only `v1.0.N`), so a `v2.0.0` tag would have left every installed phone on the old version for good. The updater now shows the version from the release title (2.0.N), the "What's new" list and the release page notes order versions by position in the notes file (newest first) instead of by their last number, which stops working when the numbers restart. The next release run must be the run in `.github/version-base`; if a push lands on another run number the first check fails with the version it computed.

### D107. Issues 40-43: History cleanup, dates, Add Service tidy-up (release 2.0.1)
- **#40 History:** the purchase line and the line of cost totals are gone from History (web and phone). The purchase price still lives on the vehicle and in Sauron > Ownership Cost. (#48 and #49 are separate: the purchase price under ownership expenses, and the "All" filter.)
- **#41 Dates:** one date control for the whole app: type or open a calendar. The typed form is always YYYY-MM-DD and the dashes are added as you type (deleting a dash deletes the digit before it). A date that is not a real date is refused ("Use the form 2024-10-15"). Web: `dateField` (a text box with a calendar button that opens the browser's own calendar); phone: `DateField` (the Material date picker). Both use the same typing rules and the same table of cases (`catalog/input_format_tests.json`: web `inputs.js`, phone `InputFormat.kt`). Applied to every date box: Add/Edit Service, mark a reminder done, new/edit reminder (last done), recalls (done on), Update mileage, the Carfax review, and the vehicle's purchase date.
- **#42 Add Service:** "DIY" / "Shop" (was "I did it (DIY)" / "A shop did it"), also in the Carfax review. For a new entry, the part(s) saved for the vehicle under the chosen type appear under Parts installed by themselves (up to 3), marked automatic until the owner edits one; picking another type replaces only the automatic ones; they can be removed. Nothing is filled from compatible or reference data, only the vehicle's own saved parts.
- **#43 Cleanup:** the record kinds sit on one row that scrolls sideways; mileage shows thousands separators in every mileage box (web `mileageField`, phone `thousands`), including Update mileage; the example texts for cost boxes, description and quantity are gone, and the currency symbol shows once you type; the helper sentences, "(optional)" on Parts installed, "Not sure" (OEM or Aftermarket only; neither highlighted means not recorded) and the part Notes box are gone (saved notes on old parts are kept); "Photos & Receipts" is capitalised. The `$` in the issue text and "remove the example" conflicted; the owner's last word was no example and the symbol while typing, which is what shipped.

### D108. Issues 44, 47, 48, 49, 51, 53, 54, 55, 57 (release 2.0.2)
- **#44** The Update mileage pop-up uses the shared mileage box (commas as you type and when it opens); done with the dates and mileage work in 2.0.1. Web: checked in the browser suite. Phone: the same box is checked on the Add Service screen; the pop-up itself can't be opened in the phone tests (a text box inside any dialog never lets the test emulator settle, with or without commas), so it is covered by the shared box's tests and by hand on a device.
- **#47** Metrics: the "Showing everything… to filter" line is removed (web and phone); the active-filter chips still appear when a filter is on.
- **#48 / #49** History has no "All" button (it never included recalls). It opens on the first kind that has records, and remembers the choice. Under **Ownership expenses** the purchase price is the first row ("Purchase price", with how and when it was bought and the mileage), only when a price was entered; the Ownership expenses button is offered whenever a price is entered, so the row can be seen even with no expense records. No price: no row, no button.
- **#51** The Ownership Cost note ("Recorded figures only…") is removed (the recommendation in the issue); the page still has its own "Estimates" card saying market value is not tracked.
- **#53** Specs: no explanatory paragraph (the recommendation in the issue) and no second door-sticker button (web "Fill from door sticker", phone "Door sticker" chip in Specs); Scan door sticker stays at the top of the vehicle.
- **#54** "Owner portal" becomes "Manufacturer website" (vehicle screen, and the Edit vehicle override field).
- **#55** The per-retailer search note (RockAuto) is no longer shown in Find Products on web and phone; the general "check that the product fits" line stays. The note text remains in the catalog and its tests.
- **#57** The Garage shopping button is named "Shopping Basket" and uses the cart icon (same as Find Products); to keep one name the list screen title, its empty message and the README say "Shopping Basket" too.

### D109. Issue #57 again, and the date cursor
- Owner: #57 was not addressed as asked. Two icons were meant: the **Garage button is a shopping basket** (the basket icon, named "Shopping Basket") and every **Find Products button is the cart**, including the one on each basket item, which was a magnifying glass. In 2.0.2 I had made the Garage button a cart by mistake; it is the basket again (web menu, phone Garage, and the empty-basket picture), and each basket item's Find Products button is now the cart (phone `ShopIconButton`, web item button). The magnifying glass stays only where something is really a search (for example Decode VIN).
- Owner: typing a date, the cursor jumped to the left of the digit just typed after the year and the first digit of the month. Cause: the dash is added after that digit, and the box kept the cursor at its old position. Now the cursor goes just after the same number of digits it was after before (`dateCaret`, web `inputs.js` and phone `InputFormat.kt`, one shared table of cases `date_caret` in `catalog/input_format_tests.json`); the phone's date box keeps its own cursor (a text-field value, not just text). Tested by typing one digit at a time on the web and on the phone screen.

### D110. Issues #73-#80: icons and wording
- Owner: Sauron gets Lucide `scan-eye` (it shared Metrics' chart icon), Parts gets Lucide `component` (it looked like Settings), Manufacturer Website gets Lucide `factory`. The three icons are Lucide (ISC licence); the notice is `icons/LICENSE-LUCIDE.txt`, and they are drawn by `icons/build_icons.py` like the others.
- Owner: "Door Sticker" (capitalised) on both platforms; web text "Upload tire & loading placard and the certification label inside the driver's door jamb."; phone text "Photograph or upload ..." because it has a camera. The web line about the text being read on the server is removed.
- Owner: the report button is "Generate History Report" on both platforms (#77, #78). The Android download bug (#46) is a separate issue and still open.
- Web: the Manufacturer Website link moves from the Documents tab to the vehicle header buttons (#80), as on the phone; it only shows when the vehicle has a link.

### D111. Issues #67-#71: category suggestions, recalls, labels
- #67 finding: the server did receive and keep the phone's category change (a new test pushes a change and an older copy; the newer one wins). The mismatch came from the **review panel**: "Keep as is" was remembered only on the device where it was pressed (phone setting / browser storage), so another device kept suggesting the change. Fix: the choice is saved on the record (`entries.kind_confirmed`, server migration 5, phone database 6, synced; health feature `kind_confirmed`). Choices already kept on a device are sent once. A server that does not know the field is not sent it, and the phone keeps its own value when pulling from such a server.
- Wording (owner): "category" instead of "kind" in the suggestion box, with the shorter text from the issue. The word "kind" remains elsewhere in the app (Add Service's "Kind of record"); only this message was asked for.
- #68: "Ownership Expenses" capitalised in History; the web Recalls tab shows "Recalls (1)" (count of open recalls, no word "open"), like the phone.
- #69: Recalls text replaced; the "add the year, make and model" line is gone everywhere (the empty state still says what is missing); the button reads "Check for New". The web already had this button (as "Check for new recalls"); it is now named the same as the phone's.
- #70: the recall lookup refused any make or model containing a character outside letters, digits and `. & ' -` (for example a slash, bracket, comma or accent), and then said the year, make and model were missing. It now accepts any printable name up to 60 characters (the value is URL-encoded when sent), and blank values get their own message. If the message still appears for a specific vehicle, send me its make, model and year.
- #71: the repeated kind note after a service name is removed from the Metrics record list (web and phone).

### D112. Issues #58, #59, #62-#66
- #58: the web Garage basket shows the number of items still to buy (same count as the phone: not purchased); nothing when empty. It updates after every change to the shopping list (the web client announces changes to `/api/shopping`).
- #59: "(optional)" removed from the Add to Shopping List form on both platforms; the web form loses the "For reminder" field (an item added from a reminder keeps its link, and the link is cleared only if the item is moved to another vehicle). The phone keeps its "For reminder" picker, since the issue asks for its removal on Windows only.
- #62: the scroll bar beside the tabs was vertical: the active tab's -1px margin made the row 1px taller than its box. The row now clips vertically (it still scrolls sideways when the window is narrow). Same fix for the Sauron section tabs.
- #63, #66: texts and buttons removed as asked (web only).
- #64: one shared rule for typed dates (`catalog/input_format_tests.json`: `date_problems`, `earliest_dates`): a half-typed date is named only after leaving the box; a complete date that is not real, too early or in the future is named at once. The earliest date is the vehicle's model year minus one (D-rule from the issue); a vehicle with no year has no limit. Save waits (web dialogs and forms, phone buttons) with the reason shown. Applies to Add Service, reminder "last done" and "done on", recall done, the purchase date (follows the year being typed on the web) and the Carfax review.
- #65: on a screen at least 900px wide, `#/settings` opens a panel that slides in from the right and stops 12px from the edge; the page stays and moves over to make room. Escape or the close button goes back to the page behind; opened straight at `#/settings` the Garage is drawn behind it. Narrower screens keep the full page.
- Test note: the browser test for the Sauron graph now presses Fit first when a node is outside the frame (as a person would); the layout depends on random ids, and a node could sit just outside after a drag. This flake existed before this release.

### D113. Issues #60, #61, #72
- #60: the box next to a basket item is a selection box and nothing else. Selecting shows a bar ("N selected", Mark as Bought / Mark as Not Bought, Remove, Clear Selection); only those actions change the list. Selection is not saved and not synced. The top "Remove bought items" action stays for items already marked bought. The box is named "Select <item>" for screen readers (it was "Bought <item>").
- #61: subtitle "Build your parts list for the work ahead" on both platforms.
- #72 (web): a graph line's text label was removed only while its line still existed, so a line that disappeared (collapse) left its label behind; it is now removed with the line. Lines and their labels carry a `data-edge` key so a test can check that every label has a line. The "Pick a node…" helper line is removed on the web; the phone keeps its own (the issue names Windows/server).

### D114. Issue #50: the Sauron section menu
- Owner approved the phone mock-up (one row in History's connected box, sliding sideways when wider than the screen) for both platforms. Same colours, radius and raised selected pill as History (web: the app's own tokens; phone: the shared Segmented control). The phone's Segmented gained an optional description so the screen-reader names "Section X, selected / not selected" are unchanged. On the web the row does not wrap: it scrolls sideways (hidden scroll bar), and the selected section is scrolled into view.

### D115. Issue #56: retailer logos on Find Products
- Owner approved version B (logo and name side by side) from a mock-up with the real logos. Each logo sits on a small white chip so it reads in light and dark; the name stays beside it and is the accessible label (the logo itself is hidden from screen readers).
- Sources: Amazon and Walmart marks from Simple Icons (CC0 artwork, trademarks remain the owners'), Advance Auto Parts' round app icon and RockAuto's header logo from their own websites. The retailers' brand guidelines were NOT checked; the dialog says logos belong to their owners and identify the store only. A retailer that objects is removed by deleting its key from the logo list (`LOGOS` in `web/js/views/shopping-ui.js`, `retailerLogos` in `ShoppingUi.kt`); its button falls back to the cart icon.
- Files: `web/img/retailers/<key>.png` and `res/drawable-nodpi/retailer_<key>.png` (same images, keyed by the catalog retailer key).

### D116. Issue #81: Quick Log and the sectioned Add Service form
- Owner approved the mock-up (several rounds) and chose: Quick Log inside Add Service (it opens there; "More Detail" carries everything over), services on one row that slides sideways, the five usual services (Oil filter, Tire rotation, Engine air filter, Cabin air filter, Washer fluid) editable from the app's own types, phone and web in one release, and no "Optional", "Suggested" or hint text anywhere.
- Several services in one visit: each selected service is saved as its own ordinary record (same date, mileage, DIY or Shop, shop name, notes and description; its own parts, cost and photos). Nothing links the records, so there is no schema or sync change; editing an old record keeps it one service and "Add Service" there creates new records beside it.
- Cost: the total follows Parts + Labor + Other until typed by hand; Parts follows the listed parts' prices until typed by hand; a total that disagrees with the lines shows "Use $X". Rules shared with the phone in `catalog/quick_log_tests.json` (`next_total`, `disagrees`, `resolve`).
- The Quick Log row was first stored per browser and per phone; D117 replaces that with a synced setting.
- Phone: `EntryForm.kt` (state kept with `rememberSaveable`, the services as JSON, so the camera round trip keeps them). Web: `web/js/views/entry-form.js`.
- "(optional)" labels and "Optional" placeholders were removed everywhere (web and phone); the Settings sentence no longer starts with "Optional".
- Real-world validation: the issue asks for real receipts across vehicle types. None were available (owner confirmed), so nothing was invented. Tested with the owner's scenarios in the issue as automated cases (oil filter, rotation, two services at once, brake job with parts and labor, expense, an old record with free-text parts) plus the existing records in the test garage. Findings are in docs/QUICK_LOG_FINDINGS.md. Real receipts remain a follow-up.

## D117 — The Quick Log row is synced between the server and the phone
- It is a per-user server setting (`user_settings.quick_services`, comma separated catalog type keys, empty means the usual five; migration 6; health feature `quick_services`). `PUT /api/auth/settings` validates it (lowercase letters, digits, underscore and commas, 600 characters at most); the phone receives it in `GET /api/sync` with the other settings.
- Web: reads it from the account; a row saved earlier in that browser (`rw-quick-types`) is moved to the account once. Against an older server the browser copy keeps working.
- Phone: the server's row replaces the phone's on sync unless the phone changed it and has not sent it yet (`SecureStore.quickDirty`). Editing sends it at once, best effort; otherwise the next sync does. Reset sends an empty row. An older server is skipped.

## D118 — Nothing is selected for you in Add Service; Quick Log order is dragged
- A new record opens with no service selected, on the web and the phone. A selected service can always be unselected; Save says "Select a service." until one is. Editing an existing record still keeps its one service (it can be changed, not removed). While nothing is selected, the cost field holds what was typed and moves to the first service chosen.
- Quick Log Services: each row has a handle (new "grip" icon). Hold it and drag the row to a new place (touch, mouse or pen); the arrow keys on the web, and "Move up" / "Move down" accessibility actions on the phone, do the same. The order is saved with the row (D117).

## D119 — Services are on the form in More Detail
- The Add Service pop-up (web) and picker screen (phone) are gone. In More Detail the services of the chosen kind are icons on the form, under their system's heading, with a search box. The owner's Quick Log services are a group at the top and are not repeated below. One tap selects, one tap unselects; the selected ones are also listed above the icons. Nothing is selected when the form opens.
- Editing a record keeps its one service: tapping another icon changes it. Changing the kind of record drops services the new kind does not offer and picks none for the owner.
- Approved from the mock-up "Proposal, nothing selected".



## D120 — A cost box is never rewritten while it is being typed in
- The total used to be rewritten as "1.00" after every keystroke (web and phone), so zeros appeared behind the cursor and came back after deleting. Now only a total the form works out itself (from Parts, Labor and Other) is written into the box; a value being typed stays exactly as typed. Tests type and delete in every cost box (Total cost, Parts, Labor, Other) on both platforms.
- The parts offered for a chosen service skip a saved part with no name, brand or part number, and drop repeats of the same part.

## D121 — Service Schedule: the maker's schedule, read and checked by the owner (issue #82, release 2.1.0)
- Built from the approved phone redesign (Specs: Owner's Manual and Service Schedule side by side) and `docs/PROPOSAL-82-OEM-SCHEDULES.md` revision 4.
- Three new synced record kinds: `schedule_docs` (the document read, what it is, whether the schedule is in it, the fit check), `schedule_items` (one line each, with its rule, driving condition, what it applies to, page and quote) and `schedule_settings` (one row per vehicle: driving conditions and setup answers, fixed id `name_uuid("ratchet-wrench:schedule-settings:<vehicle>")`, created with the 1970 time so any answer the owner gives wins a sync). Server feature `schedules`; phone Room version 7 (tables added only).
- The server reads a document (`server/app/schedules.py`): its identity (title, type, models, years), its state (`included`, `points_elsewhere`, `partial`, `none_found`, with the page and the sentence that says so), the fit check against the vehicle, and its lines. Only the document's own words are used: nothing is invented, and no maker's interval comes from anywhere else. A line read with less certainty is marked "review".
- Nothing counts until the owner accepts it (Check Items, one at a time, with the page text). Reading the same document again replaces only the lines still waiting; accepted and "doesn't apply" lines stay.
- When each line is due is decided by the same rules on the web and the phone (`web/js/schedule.js`, `domain/Schedule.kt`), checked against `catalog/schedule_tests.json`. A line linked to a service counts from its last record; with no record it counts from 0 and from the in-service date of a vehicle bought new. A line the history can't track (an inspection) is shown at its next point in the schedule, never as overdue.
- Brackets that only say what a line applies to ("(AWD)", "(Applies to models with same size front and rear tires…)") leave the line's name; they are kept as its condition and asked about in Set Up Schedule.
- A document for a different model or year is not used; it can be kept for another vehicle (`POST /api/schedule_docs/{id}/move`, checked again there). Removing a document removes its lines.
- The phone shows, reviews and syncs the schedule offline, but reading a new document needs the computer (the reader is on the server). In phone-only mode Add Document says so.
- Log Service opens Add Service with that service selected (web `?type=`, phone route `entry-edit/<vehicle>/new?type=`).

## D122 — Versions move to 2.1.N
- 2.1.0 is the first release with the Service Schedule (owner's request: a new feature is a new minor version). `.github/version-base` is now 111, the run that publishes 2.1.0, and the workflow names releases 2.1.N. The tag stays `v1.0.<build>` (D-note under the 2.0.0 restart).
- The phone's "What's new" knows where each family starts (2.0 at build 95, 2.1 at build 111), so a phone that skips from 2.0.x to 2.1.0 still sees the 2.0.x notes it missed.


## D123 — The phone reads a maintenance document itself (issue #88, release 2.1.1)
- A phone works on its own: it reads a Service Schedule document (owner's manual or maintenance guide) without the computer, and syncs the result when they're connected. Before, reading needed the computer, so a phone with no computer couldn't add a document.
- The reader is ported to Kotlin (`domain/ScheduleReader.kt`) and must match `server/app/schedules.py` exactly. `ScheduleReaderTest` checks all four real manuals in `catalog/schedule_reads.json` (item by item, field by field), and `tools/kotlin_logic_tests.sh` runs it on the JVM too. The Python reader stays the reference: change the rules in both, then regenerate the fixture.
- Text comes from a PDF (read on the phone only on Android 15 or newer, SDK 35; older phones are told to use a link or pasted text), a saved manual, a public link (`ManualFetch`, same as Specs), or pasted text (`data/ScheduleIntake.kt`).
- A PDF is kept with the vehicle's documents and uploaded at the next sync. The document's id is the file's SHA-256 (as on the server) or, for text, the SHA-256 of its pages joined by a form feed.
- Re-reading keeps the lines the owner has reviewed and replaces the pending ones; moving a document to another vehicle is done on the phone with the same fit check. The server's read and move endpoints stay for the web app.

## D124 — VIN text reading, cost boxes, camera lenses and one motion (release 2.1.2)
- The VIN scanner's text reading now works the way it was described: label words are dropped ("VIN", "Vehicle Identification No.", "Chassis #"), a VIN printed in groups is joined back, up to two look-alike characters (S/5, B/8, Z/2, G/6, D/0, T/7, A/4) are repaired when exactly one valid VIN results, and readings are combined across frames, character by character (`VinFinder.Votes`). The screen says what it is reading as it goes. The owner still confirms a VIN read from text. The preview and the analysed picture now share one 16:9 shape, so the orange box is the part that is read.
- Cost boxes (phone and web, all six: Total cost, Parts, Labor, Other, Unit cost, Purchase price) always show the currency symbol, show commas while typing (21,500), and are written with cents when left (21,500.00). The box keeps only digits and one point (at most two decimals); shared cases in `catalog/input_format_tests.json` (`money_typing`, `money_final`). This keeps D120: what is typed is never rewritten under the cursor. Amounts put into a box no longer follow the phone's language (`moneyInputText`), which could turn 12.50 into 1,250.
- The camera offers every lens the phone exposes, named by its zoom (Ultra-wide, Main, Telephoto; Front for photos), zoom stops from the camera's own range (0.5x on phones with an ultra-wide: most phones reach their other lenses this way), pinch to zoom, exact zoom and brightness under More, and Off/Auto/On flash for photos (`camera/CameraLenses.kt`).
- One motion for the whole app (`ui/Motion.kt`): screens slide in from the right and Back slides them out; pages inside a screen (Set Up Schedule, Check Items, Quick Log Services) use the same motion through `PageTransition`, and the phone's Back button steps back through them instead of leaving the screen.

## D125 — The phone's schedule reader works on Android, and never on the screen's thread (issue #89, release 2.1.3)
- 2.1.1 and 2.1.2 closed the app on any Service Schedule read: `ScheduleReader` built its patterns with `Pattern.UNICODE_CHARACTER_CLASS`, which Android's regex engine (ICU) rejects, so the reader failed to load. It is the 1.0.47 crash again in another spelling. The reader now uses `uRegex()` like the manual reader, and `AndroidRegexTest` fails the build on `UNICODE_CHARACTER_CLASS` as well as `(?U)`. Desktop unit tests can't see this class of bug (the JVM accepts both), so the guard test is what protects it.
- Reading a whole manual takes about 0.75 s per 600 pages on a desktop and several seconds on a phone, and it ran on the main thread, together with loading the whole PDF to hash it: the screen froze. Reading now runs on a background thread, the PDF is hashed a piece at a time, a read stops when the screen is left or Cancel is tapped (checked between PDF pages), and any failure, including an Error, is shown as a message instead of closing the app.
- The paste box shows at most 8 lines and takes at most 200,000 characters; the Add Document sheet moves above the keyboard.
- Screen tests cover the read flow with no saved manuals and with two: an unreachable link gives a message, pasted text reaches Check Items, and Back steps out of Check Items and then off the screen.

## D127 — A partial VIN answer is not an error: explain it, keep what was found, offer the fix (issue #90, release 2.1.5)
- NHTSA codes 5 and 14 ("VIN has errors in few positions", "Unable to provide information for some of the characters") mean the VIN is well-formed but the maker's data doesn't cover some characters. The 2015 Lexus RC 350 VIN JTHSESBC0FS002615 passes the check digit and still gets this answer, with year, make, model, engine and body filled in.
- The app now says it in plain sentences (server `explain_nhtsa_errors`, phone `Nhtsa.explain`; the same cases in `catalog/vin_tests.json`). Code numbers no longer reach the screen; other codes show NHTSA's own sentence without the number.
- A corrected VIN is offered only when look-alike swaps (S/5, B/8, Z/2, G/6, D/0, T/7, A/4) inside the characters NHTSA says are allowed give exactly one VIN that passes the check digit. The phone asks "Use ..." or "Keep mine"; the web has an unticked box. Nothing changes the VIN without a choice.
- A partial answer fills only empty Year/Make/Model/Trim boxes on the phone and leaves ticked-off boxes for filled ones on the web. A clean answer still fills everything.
- Nothing is specific to one VIN.
## D126 — Add Service returns to History on the kind just saved (issue #87, release 2.1.4)
- Saving a new record used to go back to whatever tab and category the vehicle screen was on, so a new entry could be out of view ("History did not move"). Now a new record opens the vehicle's History tab with the saved kind selected. Editing a record is unchanged.

## D128 — Generate Report opens report choices; the default report is unchanged (issue #86 stage 1, release 2.1.6)
- The button is "Generate Report" on the phone and the web (Daniel's choice). It opens the report choices directly; there is no separate Customize button. The choices start on Complete Vehicle History, so Generate straight away gives the same report as before (checked: the default PDF's text is identical to the previous generator's).
- Presets are starting points, not separate generators: Complete Vehicle History, For Sale / Buyer Summary, Maintenance History, Costs & Metrics, Custom. They live in `catalog/report_presets.json` (bundled into catalog.json), so the computer and the phone offer the same choices.
- Choices travel as query parameters on `/api/vehicles/{id}/report.pdf` (preset, sections, range, from, to, photos, notes). None = the complete report, so older apps keep working. The phone's offline report applies the same rules (`ReportConfig.kt` = `report_config.py`); `catalog/report_filter_tests.json` checks both.
- The seller report shows the full VIN (Daniel's choice) and the full maintenance and repair history; it leaves out ownership expenses and personal notes unless they are ticked.
- Totals in the summary count only the records in the report. Stage 1 keeps the existing cost rules; the "unknown cost is not $0" rule comes with the metrics stage.
- The "working" animation is the app's wrench icon tightening a bolt: it sits on the bolt, turns it, slides up and goes back. It shows only while the report builds. Saved for reuse: `brand/wrench-loader.svg`, `web/js/wrench-loader.js`, `android ui/WrenchLoader.kt` (same drawing and timing). With motion turned off it stays still.
- Later stages: choosing individual photos and documents, metrics and charts, source labels, and the cover/contents page.
- (2.1.7) The progress line always reads "Generating your report…" on the phone and the web; it never names the computer. Cancel closes the animation at once; the download is interrupted, and a report that finishes after Cancel is not saved or opened.

## D129 — Report photos and supporting documents (issue #86 stage 2, release 2.1.8)
- Photos: All (as before), Choose, or None. Choose shows the photos grouped by service record; only ticked photos from records already in the report go in. Sent as `photos=selected&photo_ids=...`.
- Documents (receipts, manuals, Carfax reports): each one is left out (default), listed, or attached. Sent as `docs=ref:<id>,att:<id>`. A "Supporting documents" page lists the chosen ones with type, date added, size and how each was included; attached ones follow as Exhibit 1, 2… each with its own title page.
- Attached pages are capped at 20 per document and 60 per report (`catalog/report_presets.json`), in the order the documents were added; a longer document says "first 20 of 45 pages; the rest is kept in Ratchet Wrench". Same rule on the computer and the phone (`catalog/report_filter_tests.json`).
- On the computer, attached PDFs are opened only in the sandboxed PDF helper (as uploads are), and links and page actions are dropped: only what is printed on the page is kept. Page numbers count the attached pages.
- On the phone, attached PDFs are drawn page by page; only files kept on the phone can be attached, and the list says so when a file isn't on the phone.

## D130 — Report "Costs & metrics" page and source labels (issue #86 stage 3, release 2.1.9)
- New report section "Costs & metrics (calculated)". Ticked in the Costs & Metrics and Custom presets; left off the Complete, seller and maintenance reports so those stay as they were.
- Rules (`server/app/report_metrics.py`, `domain/ReportMetrics.kt`, shared cases `catalog/report_metrics_tests.json`): a record's cost is its total, and listed parts are never added on top; a missing cost is unknown, never $0.00, and every total says "a of b records with a cost"; service spending (maintenance, repair, inspection) is kept apart from ownership expenses.
- Cost per mile (service spending ÷ miles between the lowest and highest readings) and average per year (÷ days covered × 365.25) are shown only with at least two readings 1,000 apart, at least a year of records, and costs on 80% of the records (`report.metrics` in the shared choices file). Otherwise the page says "Not shown" and why. Each figure prints how it was worked out.
- Also on the page: spending by category (the Metrics tab's groups) and by year with bars, a mileage-over-time line, repairs done more than once, and the parts installed with date and mileage.
- On every report, a record without a cost says "cost not recorded" instead of $0.00, and a record imported from Carfax says "Imported from Carfax". The computer's Summary values shrink to fit instead of running off the page.

## D131 — Report cover, contents and "About this report" (issue #86 stage 4, release 2.1.10)
- Only the Complete Vehicle History gets them (Daniel). The seller, maintenance, costs and custom reports are unchanged. Shared rule: `front_matter` in `catalog/report_filter_tests.json`.
- Cover: the report type, vehicle, full VIN, an optional "Prepared by" line, the cover photo, four facts (current mileage, records and their date span, recorded spending counting only records with a cost, report date) and what the report includes. The cover has no page footer.
- Cover photo: one of the vehicle's photos, a new picture taken in the app, or an uploaded one; or none. The default is the vehicle's own photo. A new picture is saved as a vehicle photo (not as the vehicle's main photo), so it works offline on the phone and syncs. Sent as `cover=<attachment id>` or `cover=none`.
- "Prepared by" is a per-user setting (`user_settings.report_name`, migration 7, at most 120 characters), synced with the phone and edited in the report choices. When it is empty, the line is left out entirely.
- Contents: each section with its page number and a one-line description; attached documents appear as exhibits under Supporting documents; a "Report choices" box records how the report was set up. The computer uses the PDF's own contents placeholder and also adds PDF bookmarks. The phone makes a quick first pass, without decoding pictures, to find the page numbers.
- "About this report" is the last page, with the wording Daniel approved. It ends with "not a warranty, inspection or appraisal". The Supporting documents paragraph appears only when documents are included.

## D132 — Import Carfax wording (issue #45, release 2.1.11)
- Intro, phone and web (Daniel's wording): "Upload your Carfax report and Ratchet Wrench will analyze it and suggest service records from the list to import."
- Under the button: "The PDF is sent to your Ratchet Wrench server and kept with this vehicle's documents." This replaces "your own computer", which was wrong when a phone or home server is used. The phone's progress line now says "your Ratchet Wrench server" as well.
- The "Needs your computer" card on a phone used without a computer is unchanged: reading a Carfax report still needs the computer's PDF reader.

## D133 — Web at phone width follows the Android app (issue #85, release 2.1.12)
- Daniel turned down the first round of proposals, which would have changed the Android app. The Android app stays as it is. The web app, at phone width (640 px or narrower), now uses the Android app's layout. Desktop is unchanged.
- Vehicle page:
  - A title bar with a back arrow, the vehicle name and an edit pencil replaces the "Garage" link and the big header card.
  - The photo, mileage and Add Service sit on one line.
  - Mileage, Door Sticker, Import Carfax, Generate Report and Manufacturer Website are one row of chips that scrolls sideways.
  - The tabs are text only, in brand orange, and the chosen tab is scrolled into view.
- Reminders: Add reminder sits on the left, and Find Products goes under the reminder's text. This also fixes the page being wider than the screen.
- Parts:
  - Add part comes first.
  - Find Products and Add to List become icon buttons beside the name. They no longer cover it.
  - Tapping a part opens its editor, as on Android, so the pencil is hidden at phone width. On desktop the pencil is still there, and tapping the name also opens the editor.
- Filter buttons (History kinds, Metrics period, kind and who did the work) are one row that scrolls sideways instead of wrapping.
- A service record's facts read "Nov 4, 2026 · 47,950 mi · DIY".
- Covered by the "phone:" checks in `tools/ui_test.cjs`.

## D134 — Vehicle actions move to a last "More" tab; tap the mileage to update it (issue #85, release 2.1.13)
- Daniel's choice. Door Sticker, Import Carfax, Generate Report and Manufacturer Website leave the top of the vehicle page. They become tiles on a new last tab, "More", on the phone and the web. This gives the page back the space above the tabs.
- Tiles: two to a row on a phone, with the icon above the words. On a desktop they fill one row. Manufacturer Website appears only when the make has a known site; an odd last tile spans the row on a phone.
- Mileage is updated by tapping the mileage beside the vehicle photo, which opens the same Update mileage pop-up. There is no pencil next to it (Daniel), no Mileage chip, and no Mileage tile: two ways in are enough (tap the mileage, or Edit vehicle).
- The desktop header loses its "Update mileage" button and its second row of buttons. Add Service and Edit stay.

## D135 — Docker installs with one pasted command (release 2.1.14)
- `install.sh` (run with `curl … | bash`) checks Docker, downloads `docker-compose.yml` into `~/ratchet-wrench`, starts the server, waits for `/api/health`, and prints the setup link with the code filled in. Running it again updates the app and keeps the data.
- A `.env` file is optional. With no admin password set, the Docker image (`RW_AUTO_SETUP=true`) makes a one-time setup code at start-up, prints it in the logs, and the first account is created in the browser (the setup page asks for the code when it isn't in the address).
- `RW_COOKIE_SECURE` now defaults to `false` in the compose file so login works over plain http on a home network; with HTTPS in front, set it to `true` (docs/HTTPS.md).
- Fixed the folder name typo (`Rachet-Wrench`) that stopped the old steps at the first command.

## D136 — The Docker installer fixes the common "Docker isn't running" stops itself (release 2.1.15)
- `install.sh` now tells "permission denied" (re-runs the Docker commands with sudo) from "Docker isn't running" (opens Docker Desktop on a Mac, starts the service on Linux, then waits up to two minutes) instead of stopping at the first check with a message.

## D137 — README matches the one-command Docker installer (release 2.1.16)
- The README and docs/DOCKER.md describe the installer as it now behaves: it starts Docker and uses sudo itself, and running it again updates the app.

## D138 — Edit from the Garage; the full vehicle as the title; New / Used / Leased (release 2.1.17)
- Daniel's choice, from the mockup he approved. Each Garage card has an orange pencil on the right that opens Edit vehicle. The Overdue / Due soon badge sits between the mileage and the pencil. The rest of the card still opens the vehicle.
- Android Garage cards take the web-on-a-phone style: wide photo on top, the name, then mileage, badge and pencil. On a desktop the cards are wider (at least 320 px, so three to a row on a normal screen) and the name runs the full width of the card.
- Inside a vehicle: no edit pencil, no Edit button and no photo. The title is the full vehicle (year, make, model, trim; the nickname only when those are empty), with the mileage underneath. Tapping the mileage still updates it. Delete vehicle stays in Edit vehicle.
- Edit vehicle: no "How you got it" heading, no "e.g. 21,500.00", no "Optional" and no "Not entered". Purchase type is New / Used / Leased, none picked until tapped; tapping the picked one clears it. Gifted and Other are not offered (Daniel). A vehicle already saved as gifted or other shows none picked and keeps its value unless one of the three is tapped; the server still accepts those values.

## D139 — Quiet sync, no VIN under the mileage, Update mileage always saves (release 2.1.18)
- Daniel's choice (option 3 of the sync mockup). Opening the app no longer shows the pull-to-refresh spinner. A small sync icon beside the basket turns while a sync runs, disappears when it works, and becomes a grey cloud with a line through it when the computer can't be reached. Tapping the cloud tries again; if it still fails a short message offers Settings. Pulling the Garage down still shows the spinner (you asked for it). The icon only appears on a phone that syncs with a computer.
- Before each sync the phone checks the computer is there, giving up after about 2 seconds (the usual wait was 15). Real syncs keep their normal time limits.
- The "Not synced with your computer" bar no longer appears when the computer simply can't be reached (the cloud says it). It still appears for other problems, such as a sign-in that has ended.
- The VIN line under the mileage inside a vehicle is gone (Android and web). The VIN stays in Specs and Edit vehicle.
- Update mileage: what you type becomes the current mileage, even when it is lower (correcting a typo). Before, a reading only ever raised it. On the web this applies to a reading dated today.
- Bug fixed: an edit saved while a sync was running (for example Update mileage right after opening the app) was overwritten by the computer's reply to that sync. The phone now keeps any record changed after it was sent and sends it next time. Covered by `SyncCompatTest.anEditMadeDuringASyncIsKeptAndSentNextTime`.

## D140 — README trimmed to highlights (release 2.1.19)
- Cut the README from ~227 lines to ~90: a tight highlights list, six screenshots in place of ~20, and the deep feature detail left in the docs it links to. Kept the owner's voice and all install instructions. Removed a broken duplicated screenshot table. Documentation only; no app change.

## D141 — Pulse (OBD-II) and "Will It Work, Frodo?" (release 2.1.20, issue #21)
- Built as Daniel approved in the Pulse mockup, in one release, Android only. Name: Pulse.
- Settings: "OBD-II adapter" is the first item, Appearance second. Miles/Kilometers is gone from Appearance on the phone and the web; each vehicle keeps its own unit (Edit vehicle). A new vehicle still starts in the account's unit.
- Adapter: Bluetooth Classic ELM327 adapters (OBDLink, Veepeak, vLinker and clones), paired once in Android's Bluetooth settings. The app only asks for Nearby devices (no location, no scanning). Bluetooth LE-only adapters are not supported yet. A built-in demo adapter shows everything without a car.
- Vehicle page: a soft pulsing green light at the right of the title bar only while connected to that vehicle; nothing otherwise. Tapping it opens a quick look (my call): connection, four live readings, code count, Open Pulse, Disconnect.
- Pulse tab after Sauron: connection (Connect / Stop), the codes card, and every live reading the car reports (about once a second).
- Trouble codes: one list of stored, pending and permanent codes with meaning and freeze frame; Add to History and Clear Codes docked at the bottom. Clear Codes always confirms and explains what it erases; the codes are saved to History first. Permanent codes can't be cleared by any tool and say so.
- Codes show under Add reminder (code and meaning only), as an orange "N pending codes" line on the Garage card (only when there are codes), in History > Diagnostics (codes found, Open until cleared, and "Codes cleared" events), and in Metrics and Sauron (Diagnostics card). No drive records anywhere.
- Notifications: only one kind, "New trouble code". The quiet check ("Check for codes when the car is on", on by default) runs about every 15 minutes, connects, reads the codes and lets go; it does nothing when the car is off. No foreground service, nothing on the lock screen.
- Readings are stored in metric and shown in the vehicle's unit (miles vehicles get °F and mph). A reading of each value is saved once a minute while connected (newest 20,000 per vehicle) for Frodo.
- Phone only: codes, clears and readings live in three new local tables (database version 8, additions only) and are not synced, so the computer is never needed and no server change was made. My call, consistent with keeping OBD Android-only.
- "Will It Work, Frodo?": tab "Frodo" after Pulse. A test copy of Sauron (same code path with a flag) adding Pulse Readings, Trouble Codes and Pulse's codes and readings in the knowledge graph (codes are tied, dashed and marked not verified, to the components they usually point at). Sauron gains only the Diagnostics card, as asked.
- Not tested on a real phone with a real adapter and car: everything was driven with the demo adapter on the build machine.

## D142 — Pulse data syncs to the computer; the web shows it; version 2.2 (release 2.2.0, issue #21)
- Daniel's request: what the phone captures from the car must also be on the server, "in every way possible", leaving out what only makes sense on the phone. This replaces D141's "phone only" choice for the data. He asked for this release to be 2.2.
- Synced (phone to computer and back, like every other record): trouble codes (with freeze frames, when first and last seen, how and when cleared, whether added to History), "Codes cleared" events, and the saved readings. Server tables `diag_codes`, `diag_events`, `obd_snapshots`; `/api/health` lists the feature `diagnostics`. Deleting a vehicle removes them with it.
- Readings are now saved as one snapshot a minute (every value read at that moment, "rpm=750.0;coolant=90.0", metric) instead of one row per value. Phone database version 9 adds the sync columns and copies the readings already saved into snapshots (nothing is lost; all of it is queued to send). The phone keeps the newest 5,000 snapshots per vehicle (about 80 hours of driving); the computer keeps every one it receives.
- Readings and codes are checked by the server: codes must look like a real code (P0420), readings must be names and plain numbers, so nothing a page could show as markup gets in.
- An older computer (before 2.2.0) doesn't list `diagnostics`: the phone doesn't send Pulse records to it, keeps them queued, and sends them once it is updated. Nothing else in the sync is held up.
- Phone only (they talk to the car), not on the web: connecting the adapter, live readings, the green light and quick look, Clear Codes, the quiet code check and its notification, and the adapter settings. The web's Pulse tab says so.
- On the web: a Pulse tab (after Sauron) with the last readings in the vehicle's units, the open codes with freeze frames, earlier codes and "Codes cleared"; Add to History (an ordinary edit that syncs back). Also the orange "N pending codes" line on the Garage card, the codes card under Add reminder, History > Diagnostics, the Metrics Diagnostics card, and Frodo (Sauron's copy with Pulse Readings charts, Trouble Codes and the knowledge-graph additions). Sauron is unchanged.
- Reading text and code severity are shared cases (`catalog/pulse_tests.json`) checked on both the phone and the web.
- Version: the release workflow now publishes 2.2.N, counted from run 132 (`.github/version-base`), so this release is 2.2.0.
- Not tested on a real phone with a real adapter and car, and not with a real phone syncing to a real computer: sync was tested against a fake server on the build machine and the server's own tests; the web pages in a browser against a local server.

## D143 — Service Board, Ledger, phone bottom bar and job time; version 2.3 (release 2.3.0, issue #99)
- Designed with Daniel in mockups (Ledger image, Service Board desktop and Android, four bottom-bar options). He chose the names, layouts and option C below, asked for one 2.3 release, and gave me the remaining calls.
- **Service Board** (web and phone): four columns. Coming up fills itself with overdue and due-soon reminders and open recalls (a "park it" recall first, then overdue, other recalls, due soon, then jobs added by hand); "+ Add a Job" goes straight to the add form, no menu. Get parts is the same list as the Basket (items carry the job, `shopping_items.job_id`; ticking one ticks it in the Basket). In progress only starts a timer and changes nothing else. Done opens a log form (date, mileage, DIY/Shop, time from the timer and editable, parts used with editable costs and new parts, labor for a shop, notes, total; money with $, commas while typing and cents when leaving the box). Saving writes the History record and its parts, resets the reminder, marks a recall fixed, takes the used Basket items off and keeps the job in Done for 30 days. Stopping a timer sends the job back to Get parts while something is still to buy, otherwise Coming up.
- Desktop: drag between columns or click a card; vehicle chips; a "Time on DIY jobs" strip under the board. Android: one column at a time (tabs with counts), buttons on the cards instead of dragging, a timer bar above the bottom bar while a job runs, and no time strip (as asked).
- **Job time** (options B, C and D, phone and web): records get `minutes` (DIY only; on a visit with several services the time goes on the first one so it isn't counted twice). Add Service has "Time to complete" (hours and minutes) for DIY. B: Metrics with the DIY filter shows hours worked, spent on parts, what a shop would charge and what you saved, using the shop labor rate in Settings (`shop_rate_cents`, shared with the account), and hours per month. C: Sauron gets a "Workshop Time" section after Spending (getting faster, hours by system, hours by month). D: History shows "took X"; board cards show "You usually take X". The rules are shared cases (`catalog/job_time_tests.json`) run on both (web `jobtime.test.mjs`, phone `JobTimeTest`).
- **Ledger** (desktop web only, hidden at phone width): every record from every vehicle in one table (Date, Vehicle, Type, Job, Mileage, Where, Part #, Parts, Labor, Total) with vehicle, year, type and search filters, sorting and Export CSV. Totals always equal the rows shown; a record with no cost shows "—", not $0.00. Top bar order: Garage, Service Board, Basket, Ledger, Settings. Also opens from a vehicle's More tab (pre-filtered) and the Garage's "Spent this year" (that year).
- **Phone bottom bar, option C**: Garage, Service Board, +, Basket (basket icon), Settings (bottom right). Shown only on those four screens; inside a vehicle it is hidden and the vehicle keeps its back arrow and tabs, gets an "Add Entry" button at the bottom (it replaced the header's Add Service button), and the header and button slide away while scrolling down and come back scrolling up. The + depends on the screen: Add vehicle (replaces the Garage's floating button), Add a job, Add item (for the vehicle the Basket shows), dimmed on Settings. Basket and Settings show a back arrow only when opened from inside a vehicle. "Add Reminder" and "Add Entry" are title case.
- Sync: server table `jobs`, `entries.minutes`, `shopping_items.job_id`, `user_settings.shop_rate_cents` (migration 8, additions only); `/api/health` lists `jobs`. Phone database version 10 (automatic migration, additions only). A computer older than 2.3 doesn't list `jobs`: the phone doesn't send jobs, job times or the item's job to it (they stay on the phone, queued) and nothing else is held up.
- Version: `.github/version-base` now holds the series and its first run ("2.3 <run>"), so the workflow publishes 2.3.N. A release workflow started by hand on a branch other than main now builds and tests everything and publishes nothing (no release, no Docker push, no release-notes check); I used it to build the phone app before releasing, since this machine can't download Android's build tools.
- Not tested on a real phone: the phone app was built and its unit and screen tests run on GitHub's machines, and it was installed on an emulator by the release workflow. The web was checked in a real browser against a local server.

## D144 — The web app always loads the code that matches the server (release 2.3.1)
- **Problem (2.3.0):** after updating the server, a browser showed the new top bar (the page was fresh) but ran the 2.2 scripts it had kept, which don't know the Service Board or Ledger addresses, so both opened the Garage. The server sent no caching instructions for web files, so browsers guessed how long to keep them.
- **Fix:** the page loads its scripts and styles from `/w/<fingerprint>/…`, where the fingerprint comes from the content of `web/js` and `web/css`. Any change gives new addresses, so a browser can't mix old and new code. The page and all web files are sent with `Cache-Control: no-cache` (always checked with the server; unchanged files cost a short 304 reply).
- **Verified:** reproduced in Chromium (open 2.2, update the server to 2.3.0, reload: Service Board and Ledger open the Garage); with the fix the same steps open Service Board and Ledger. Server tests and all 315 browser checks pass. The Docker image could not be built on this machine (its package downloads are blocked here); the release workflow builds it and proves it starts.

## D145 — Desktop web redesign; "Add Service" everywhere; version 2.4 (release 2.4.0, issues #100–#114)
Daniel reviewed the desktop web app on his Docker server and confirmed a clickable mockup (round 3) before any code changed.
- **Sizing:** from 900 px wide the app uses desktop sizes (14 px text, 34 px controls, tighter cards, compact Garage cards with the photo on the left). The phone width keeps touch sizes.
- **Top bar:** Garage, Service Board, Shopping Basket, Ledger, Settings, each with its label.
- **Garage:** no "Garage" heading on a computer; Add Vehicle floats at the bottom right.
- **Vehicle page:** from 900 px the name, mileage and sections are a list on the left; no "‹ Garage" back link on a computer. Add Service floats at the bottom right; on Reminders, Add Reminder sits to its left; on Parts, the make's parts site and Add Part do. Everything inside the sections stays: History's record filters, Parts' Find Products and Add to List, Metrics' filters.
- **Forms:** no back link at the top on a computer; they end with Cancel (Edit vehicle gained one).
- **Settings:** no title in the side panel; Currency (always US dollars), Push alerts and Icon set are gone (the Icon set page still opens from its address); password and users moved to an Account page; About Ratchet Wrench at the bottom shows the version, which the release workflow writes into the server (`server/app/_version.py`) and `/api/auth/me` reports.
- **Ledger:** no subtitle. **Pulse (computer):** no phone/adapter explanation, only when the last reading synced.
- **Phone:** the vehicle's floating button is renamed Add Service (was Add Entry). Nothing else on the phone changes.

## D146 — Owner's Manual, Service Schedule and Warranty share one import; manual viewer, mileage grid, warranty tracking, Documents; version 2.5 (release 2.5.0, issues #115–#119)
Daniel confirmed desktop and phone mockups before the release ("no Replace buttons", "remove the scroll bar on the phone").
- **Specs:** three small tiles (Owner's Manual, Service Schedule, Warranty), no counts; a green dot means imported.
- **One import screen** for all three: "1. Find it" (what to search for and the maker's owner website) and "2. Read it" (Saved PDF, Upload PDF, From link(s), Paste text). Reading runs in the background (server: `read_jobs.py`, `POST /api/vehicles/{id}/read/{kind}`; phone: `data/DocReads.kt`) with the wrench loader, progress (MB downloaded, page N of total) and Cancel; a cancelled or failed read keeps nothing. Once imported, Find it / Read it are gone.
- **Big manuals (#115):** no total time limit on a download (only a site that stops sending for 60 s is given up on), browser-like request headers, the PDF helper's CPU limit follows the read's timeout (it was a fixed 30 s), and the read limit is 30 minutes. The Honda link Daniel gave could not be reached from the build machine, so this was checked with generated large PDFs, not that file.
- **Owner's Manual:** after import it opens as pages: contents from the PDF's bookmarks, page controls, search, Open PDF. Phone: Android draws the pages; bookmarks are read by `data/PdfOutline.kt`; search uses the page text kept at import (Android 15+ reads PDF text).
- **Service Schedule (#118):** two layouts behind a switch, "Mileage grid" (default) and "Next due". The grid lists every service with a dot per milestone; the next milestone's column is highlighted, past ones faded; on the phone it slides sideways with no scroll bar. A read is reviewed on the same grid with tick boxes (less certain lines start unticked).
- **Reminders from the schedule:** from 3,000 mi (5,000 km) before a milestone, its services become reminders (deterministic id `name_uuid("ratchet-wrench:schedule-reminder:<item id>")`, the same on the server and phone, so they never double up) and so show on the Service Board under Coming up. A service the owner already has a reminder for, or whose added reminder was deleted, is left alone. Shared cases: `catalog/schedule_grid_tests.json`.
- **Warranty (#117):** new `warranty_items` records (synced; server feature "warranty"; phone database version 11). Each coverage keeps its term, the in-service date and mileage, page and quote; how much is left (by date or distance, whichever ends first) and Active/Ended are worked out when shown. In-service date defaults to the purchase date of a vehicle bought new. Shared cases: `catalog/warranty_tests.json`.
- **No Replace (Daniel):** to use a different document, delete it in Documents and import again. Deleting a document never deletes the specs, schedule, reminders or warranty saved from it; their page then says the document was deleted and offers "Import a New One". A new import updates what it shares with the old one (a warranty coverage of the same kind; a new schedule takes over from the older one).
- **Documents:** every file uploaded or read for the vehicle (PDFs and photos), what it is used for, Open and Delete. On the phone it is a new tab after Specs.
- **Phone (#119):** all of the above works offline and syncs.

## D147 — No limits on reading documents; downloads resume after a stall (release 2.5.1, issue #115)
Daniel: "there should not be any limit when intaking the owners manual from the url", and the same for everything that goes through documents.
- **No size, page or time limit** for a document anywhere it comes in: a PDF from a link, an uploaded PDF (Documents, Owner's Manual, Service Schedule, Warranty, Carfax), and on the phone. The upload routes have no body limit; photos keep their own size limit (`RW_MAX_IMAGE_MB`). The background reader runs until it is done or cancelled (no CPU or wall-clock limit, no page limit); only an 8 GB memory ceiling remains so a broken file can't take the whole computer with it. A PDF already read in full is saved without reading it again. Web pages read from a link keep a 50 MB cap (they are never that big).
- **Downloads resume:** a connection that stops sending for 60 s or drops part way is opened again and continues from the byte it reached (`Range`, with `If-Range` on the file's ETag); a site that can't resume starts over. It keeps going for as long as it gets further; only 8 tries in a row without any progress give up, with a message saying how much was received.
- **Asking twice:** the first request carries a complete, consistent set of a browser's headers (the old one had a malformed Chrome version, which bot protection such as Akamai's flags). If the site refuses (401/403/405/406/429/503, a bot-protection page) or doesn't answer, it is asked once more as a plain download program (`RatchetWrench/2.5`).
- **Addresses:** every checked public address is tried in turn, IPv4 first (a home network without working IPv6 would hang on a big site's IPv6 address).
- **Web progress:** a missed progress check (Wi-Fi blip, busy server) no longer stops following the read; it keeps asking.
- The Honda link still can't be reached from the build machine; this was checked with a generated 653-page, 39.6 MB manual served over HTTPS that stalls once and drops once during the download.

## D148 — Schedule grid follows the book and carries on; Now marker; warranty bar colours and miles without a date; phone manual opens in the PDF app (release 2.5.2)
Daniel, after reading the 2023 HR-V manual (600+ pages) successfully in 2.5.1.
- **Grid columns:** every milestone a service is actually due at, not a fixed step (the old grid used the shortest interval and blended a 20,000 mi service into the 15,000 mi columns). Milestones within 1% of each other share a column (a miles schedule on a km vehicle). The grid runs from the first milestone to the book's last and on until every service's next time after the vehicle's mileage is shown. A safety cap keeps the latest 400 columns.
- **Past the end of the book:** a "points" line (the book's listed mileages) carries on in the same pattern: the most common gap between its points (a tie goes to the later gap); a single point repeats at that distance (spark plugs at 105,000 → 210,000…). The Next due list follows the same rule, so a line no longer shows Complete after the book's last point. Shared: `schedule_grid.py` `points_period`, `schedule.js` `pointsPeriod`, `ScheduleGrid.kt`; cases in `catalog/schedule_grid_tests.json` (15k + 20k, a 700,000 mi vehicle) and `catalog/schedule_tests.json`.
- **Rule text:** evenly spaced points read "Every 7,500 mi"; others "At 30,000, 60,000 … 150,000 mi, then every 30,000 mi".
- **Now marker:** a line labelled Now with the vehicle's mileage, before the next milestone; the grid opens scrolled to it (phone: waits for the grid to be laid out, which is why it used to open at the start). Computer: grid items in `.stack` may shrink, so a long grid scrolls inside its card.
- **Warranty:** ended = full red bar; 15% or less left = orange (`NEAR`); otherwise green. Without an in-service date a coverage with a distance is counted by the miles (`needs_date`, the text says so); years only stays Unknown. A "Set the in-service date" card with a button sits at the top until the date is set. Shared cases in `catalog/warranty_tests.json`.
- **Phone Owner's Manual:** once imported it opens straight in the phone's PDF app (first time the screen opens), with Open PDF and Open the Link buttons; after saving specs the phone returns to Specs. The in-app page viewer stays on the computer.

## D149 — Carfax dealer report, Brake inspection, schedule details filled into History, short schedule text, document names (release 2.5.3)
Daniel, with a 15-page dealer-printed Carfax report for a 2015 Lexus RC 350 (the old import found 19 of its 36 service records, ignored the mileage and saved "Ramsey, NJ" as a service) and the 2015 RC 350 Warranty and Services Guide. He reviewed the import in a preview page first.
- **Carfax format 3, "dealer_report"** (`carfax.py`): the Date | Mileage | Source | Comments table read by position (columns from the heading). Shop name alone in the shop field; city, phone, website and title number in the notes. Lost "fi"/"fl" ligatures are put back ("Oil and elter changed"). A row carried over a page break is read once. A record without mileage takes the reading of another record the same day. An inspection station's "Passed emissions inspection" on the day a shop did the emissions test is that visit. Title and damage records: one record each, not pre-selected; build and sale records are left out. Formats 1 and 2 are unchanged.
- **Brake inspection** (`brake_inspection`, maintenance, new icon): "Brakes checked" is its own item (Daniel), not part of the Inspection. "Floor mats installed" → Carpet or floor mats.
- **Schedule details in History** (`service_fill.py`, Daniel): the Carfax import shows only what Carfax says. Once a vehicle has a record naming a milestone ("55,000 mile service") AND an accepted service schedule, in either order, the record's notes list every normal-duty line due at that milestone (same carry-on rule as the grid, D148), and lines with their own item type that are real work (replace, rotate, add, and a visual brake inspection → Brake inspection) become their own records with the same date, mileage and shop (fixed ids `name_uuid("ratchet-wrench:service-fill:<record>:<type>")`). Special-condition lines are left out. Runs on the computer after any record or schedule line is saved (including a phone's sync); the list is rewritten if the schedule changes, and what the owner wrote above it stays.
- **Schedule text:** a points line reads "Every 15,000 mi or 18 months" (its usual gap, D148), never the list of mileages; evenly spaced points that start later say so. A single point repeats at its own distance, as on the grid. Shared cases: `catalog/rule_text_tests.json`.
- **Schedule reader:** guides that print each chart's heading above its lines (2015 RC 350) are read heading-first; a heading repeated lower on a page is a running header; a footnote digit after "Miles" is allowed; an "Inspect the following" sub-list after a special-condition block is the normal list again (the text has moved to the second column). The guide is in the shared excerpts and `catalog/schedule_reads.json` (37 lines; server and phone agree).
- **Document names:** a PDF read from a link is captioned with what it was added as ("Service schedule (from host) url", "Warranty booklet (from …)"); before, every link was "Owner's manual (from …)", and a schedule's caption was replaced by the document's own title ("Warranty and Services Guide"), which Daniel found misleading. Files saved before are shown by what they are used for (`docName` / `Documents.name`, cases in `catalog/doc_name_tests.json`); no data is rewritten.
- **Owner's Manual contents:** computer only (Daniel: the phone opens the PDF in its own app). Two levels for any manual (chapters, then their sections, indented); when a PDF has one top bookmark (the manual's own title, as Lexus/Toyota build them) what is under it is shown instead (`manual-viewer.js`).

## D150 — Carfax import on the phone with no computer; no "service is coming up" card (release 2.5.4)
Daniel, from the phone: the card at the top of the Service Schedule ("175,000 mi service is coming up · 389 mi away", then every service joined in one long paragraph) took up most of the screen and repeated what Reminders already has. Removed on the phone (`ScheduleUi.kt` `RemindCard`) and the computer (`docs-hub.js` `remindCard`, `.remind` styles). Nothing else changes: from 3,000 mi (5,000 km) before a milestone its services are still added to Reminders by themselves (`add_due_reminders`, `Repository.addDueReminders`) and show on the Service Board under Coming up; the grid still highlights the next milestone.
- **Carfax on the phone** (Daniel: "Why can't I import my Carfax report through my Android device?"): the phone used to send the PDF to the computer to be read, against the offline rule. Now it is read and saved on the phone. Android's own PDF reader gives no positions (and only from Android 15), so the phone uses PdfBox (`com.tom-roush:pdfbox-android`, Apache 2.0) for every letter with its position, on every supported Android version; `domain/PdfLayout.kt` groups the letters into pieces like the computer's reader (a gap wider than a letter starts a new column), and `domain/CarfaxReader.kt` is a line-for-line copy of `carfax.py` (all three formats). Saving (`Repository.applyCarfax`) does what `/carfax/apply` does: skip records already in the History, one odometer reading per day, reminders brought up to date with typical intervals; the PDF is kept with the documents (category carfax) and everything syncs later. The computer then fills "N mile service" records from the schedule as usual (`service_fill.py`).
- **Parity:** `catalog/carfax_reads.json` + `catalog/carfax/*.pdf` (built by `catalog/build_carfax_reads.py`), checked by `server/tests/test_carfax_reads.py` and `CarfaxReaderTest.kt`. Daniel's 15-page dealer report gave the same 113 records on both (checked by hand, not committed: it is his own report). The dealer reader also takes a comment's "-" and its words as one piece, and "4.7 / 5.0" as one rating.

## D151 — Bug reports and suggestions go through the project's relay; no GitHub key in any app (release 2.5.5)
Daniel approved moving reports from the GitHub key built into the apps ("option 2") to the Cloudflare relay ("option 1"), for the phone and the Windows/Docker/Linux app, as a step toward Google Play.
- **Relay:** `relay/worker.js` (Cloudflare Worker `ratchet-wrench-reports`), the only holder of the GitHub key (secret `GITHUB_TOKEN`). It picks the labels from `kind`, defuses `@` and `<!--`, caps the text, and limits per install (1 a minute, 10 a day) and per network address (3 a minute, 30 a day), with KV (`REPORT_LIMITS`) when bound.
- **Phone:** `BugReports.kt` posts to `BuildConfig.REPORT_RELAY_URL` (release builds only; debug builds open GitHub) with a random install id (`SecureStore.reportClientId`). `ISSUE_TOKEN` is gone from the build. The relay's own limit message is shown when it refuses.
- **Desktop / Docker:** `routers/bugs.py` posts to `RW_REPORT_RELAY_URL` (default: the relay) with a one-way hash of the server and user. The bundled-key step in `desktop/build.py`, `_bundled_issue_token`, `RW_ISSUE_TOKEN` and the workflow secret lines are removed. The app's own limit (1 a minute, 10 a day) and text cleanup stay.
- **Owner's reminder** on the Report-a-bug screen (phone and web) removed: the move is done.
- **After release:** revoke the old GitHub token and delete the `RW_ISSUE_TOKEN` secret.
- The self-updater stays for now (Daniel: it comes out last, before Play).

## D152 — One-click updates for the Docker version, Settings → Updates (release 2.5.6)
Daniel: the Docker version should update from Settings ("click check updates and it just runs that request and begins updating") instead of typing `docker compose pull && docker compose up -d`. (D151 is taken by the bug-report relay work on another branch.)
- **Settings → Updates** (administrators, Docker only): shows the version and one button, **Check for updates**. Pressed, it checks and, when there is a new version, installs it at once; the wrench loader shows each step (checking, downloading, installing, restarting) and the page reloads itself on the new version. No new version: "You have the latest version (2.5.N)." Leaving Settings doesn't stop the update.
- **Who does the work:** a second small container from the same image, `ratchet-wrench-updater` (`server/app/updater.py`, standard library only), in `docker-compose.yml`. It alone has the Docker socket; the app keeps all its hardening (no Docker access, read-only, not root). It publishes no port; the app reaches it on the private compose network with a random key the updater writes into the `updater-key` volume (mounted read-only in the app). Router: `routers/updates.py` (`GET`/`POST /api/updates`).
- **How it updates:** pulls the tag the app runs (normally `:latest`), stops if the image is the same, otherwise makes a copy of the app container on the new image with every compose setting kept (volumes, ports, networks, limits; the old image's own defaults such as its version label are dropped) and waits up to 3 minutes for `/api/health`. If the new one doesn't start, the previous container is started again and the page says so. Then the updater moves itself to the new image and the old images are deleted.
- Not covered: the Windows desktop app (it has its own installer) and the NAS compose file (no socket path is the same on every NAS); both keep the by-hand update. A copy pinned with `RW_IMAGE=...@sha256:` says it can't update itself.

## D153 — Photos and Carfax reports open from Documents; job photos are named for the job; door sticker moves to Edit vehicle (release 2.5.7)
Daniel: a job photo and an imported Carfax report both failed to open from Documents with "Failed to find configured root that contains /data/data/com.ratchetwrench.app/files/photos/…". Photos should be named for the job ("oil change for that date on that mile"). The door sticker belongs with the VIN on Edit vehicle, not in More.
- **Opening:** the phone hands a file to the viewer app only from folders listed in `res/xml/shared_files.xml`. Only `manuals/` and `doc-cache/` were listed, so photos (`photos/`) and phone-read Carfax reports (`carfax/`) failed. Both are listed now; photos and reports saved before this open too (their files didn't move). `JobPhotoTest.everyDocumentFolderCanBeOpened` fails if a new document folder is added without listing it.
- **Photo names:** when a service record is saved, each of its photos (and PDF receipts) is renamed on the phone to "Job Date Mileage unit", e.g. `Oil Change 2026-12-13 85000 mi.jpg` (the job's name as the service list writes it; no mileage for an expense). Characters a file name can't hold become "-"; a second photo of the same job is `… (2).jpg`. The name goes with the photo to the computer. Photos saved earlier keep their files; Documents shows them with the job name instead of the code.
- **Door sticker:** removed from More (which keeps Import Carfax, Generate Report, Manufacturer Website). On Edit vehicle a full-width **Door sticker** button sits right under Scan barcode / Decode VIN. On a new vehicle it saves the vehicle first (the sticker's photos and values are kept with it), so it needs a make or nickname. A VIN approved on the sticker screen comes back into the VIN box.
- Phone only. The web still has Door Sticker under More.

## D154 — A walkthrough for new installs, a tour of a new vehicle, and a setup list in More
Daniel: a first-run walkthrough, "looking like a serious application now". Wording is Daniel's own (`docs/walkthrough/text.js`, edited in `editor.html`; the app copy is `domain/Walkthrough.kt`: change both together).
- **First launch only (new installs, never existing users):** seven full-screen cards (welcome, Garage, Vehicle, Service Board, Basket, Metrics, then "Add your first vehicle"). Skip on every card but the last; the last has "Add vehicle" and "Look around first". Replay: Settings > Help > Show walkthrough again.
- **First vehicle opened:** an eight-step tour over pictures of its tabs, with an orange ring on the tab being described (no dimming; the Metrics step rings Metrics and Sauron). No Frodo (a testing area) and no Door Sticker tile (moved to Edit vehicle, D153) in any picture.
- **Setup list (11 items, 3 groups):** lives in More as the first tile ("n of 11 done"), never on Reminders or as a card. Items tick themselves from the vehicle's records; reminder, and anything else, can be ticked by hand. "I'll do it later" shows "You can find this list any time in More." with a "Show me" button. Settings > Help > Getting started opens it (a picker when there are several vehicles).
- Everything works offline; no server. Pictures are drawn app screens bundled in the app (`res/drawable-nodpi/walk_*`), made by `docs/walkthrough/build_app_assets.cjs`. Drawn vehicles stay until Daniel supplies photos.

## D155 — A separate Google Play build with its own app ID and no self-updater (issue #120)
Daniel: split off the Play build with the ID `com.dsmlabs.ratchetwrench`, "so the self updater is not available". His own directly installed build keeps `com.ratchetwrench.app`.
- **Two builds from one codebase** (`productFlavors` in `android/app/build.gradle.kts`): **direct** (`com.ratchetwrench.app`, the GitHub APK, updates itself as before) and **play** (`com.dsmlabs.ratchetwrench`, the `.aab` for Google Play). Different IDs, so both install side by side on one phone. The Play ID can never change once uploaded to Play.
- **Play build:** no `REQUEST_INSTALL_PACKAGES`, no install-result receiver (`src/play/AndroidManifest.xml`), no updater code (`BuildConfig.SELF_UPDATE = false`; the shrinker drops it). No update banner on Garage; Settings > App updates shows the version and "Updates come from Google Play".
- **Release workflow:** builds both, tests the direct build, lints both, and `android/check_play_build.py` fails the build if the Play APK or bundle has the permission, the receiver, the updater code or the wrong ID, or if the direct build lost its updater. The Play bundle is a build download (30 days) for uploading in Play Console by hand; it is never attached to the GitHub Release.
- Gradle task names now carry the build: `testDirectDebugUnitTest`, `assembleDirectRelease`, `bundlePlayRelease`. Data on a phone with the direct build does not move to the Play app by itself (sync or the planned export).

## D156 — Crash reports in the Google Play build (Firebase Crashlytics), off until the user agrees
Daniel: Crashlytics for the Play build, with Google Analytics enabled in the Firebase project; chose "Allow it in the Play build" for the data channel below. His own direct build stays without it.
- **Play build only:** Firebase BoM 35.3.0 (`firebase-crashlytics` 21.1.1), Google services plugin 4.6.0, Crashlytics plugin 3.0.8 (uploads the code map with each release so reports are readable). `google-services.json` is in `android/app/src/play/` (Firebase project `ratchet-wrench-f1f4e`, app `com.dsmlabs.ratchetwrench`); its key is not a secret but can be limited to the app in Google Cloud. The direct build has no Firebase file, no Crashlytics library and uploads nothing (`CrashReporting` in `src/direct` does nothing).
- **Consent:** nothing is collected until the user agrees (`firebase_crashlytics_collection_enabled=false` in the Play manifest). After the walkthrough, Garage asks once: "Send crash reports?" (Send reports / Don't send). Settings > Crash reports has the switch; turning it off also drops unsent reports. A report holds the error, app version, phone model and Android version; the app adds no VIN, record, document or server address. The on-phone crash notice (CrashLog) still works in both builds.
- **Google's data channel:** Crashlytics sends through Google's "datatransport" (cct) channel, which the main manifest closes so ML Kit's anonymous usage counts never leave the phone. The Play build opens it again; ML Kit's counts then use it too. Declare both on the Data safety form. The direct build keeps it closed.
- `android/check_play_build.py` also checks: Play has Crashlytics, the channel, and collection off at start; direct has neither.
- Analytics is not in the app; adding it later needs its own consent and disclosure.

## D157 — Free and Pro split confirmed on the preview; Frodo is left out of the Google Play build
Daniel, after the phone preview: Pro is $4.99 once, phone only for launch. Metrics: the four totals and By category stay free; most frequent services by year and the records behind the numbers are Pro. Sauron, Pulse (shown as coming soon until he turns it on), Documents (owner's manual, warranty, service schedule; no size or page limit), photos and receipts on service records, manual and schedule reading, Generate Report and sync are Pro. The vehicle photo (camera or gallery) and record notes stay free, as do Carfax import, warranty, Basket and data export. Data export does not exist on the phone yet: Settings → Your data gets Back up (one file, restorable) and Export CSV, free, under "saved on this phone only" (to build before launch).
- **Frodo** (a test area) is not in the Play build: the tab list leaves it out when `BuildConfig.STORE == "play"`, and tabs are picked by name so the others still open. His direct build keeps Frodo for testing in the car. Pulse's note no longer names Frodo in the Play build.
- The Pro purchase and the PRO tags themselves are the next step (Play Billing).

## D158 — Back up, Restore and Erase everything on the phone (release 2.5.9, issues #126, #127)
- Daniel: the phone keeps everything on the phone (no account), so people need their own way to keep it. Back up and Restore only, no CSV on the phone; it must cover everything or it isn't offered.
- **Back up** (Settings > Your data) writes one `.rwbackup` file (a zip) wherever the user picks: the whole database copied as it is (every table, so a table added later is included without changes), every file the app saved (photos, receipts, manuals, Carfax, read documents; not the updater's downloads) and the app's settings as typed values. Copying the database while holding its write lock gives one consistent moment.
- **Restore** (Settings, and the welcome screen on a fresh install) unpacks to a staging folder and checks it first (a Ratchet Wrench backup, not damaged, not from a newer app); shows what is in it; replaces everything on the phone (it says so when the phone has data); keeps the phone's own data aside until the swap is done and puts it back if anything fails; points photo paths at this app's folder (they differ between the Play and direct apps); then restarts the app. A sign-in to a computer can't move to another phone (it is locked to that phone's keystore): such a backup starts as "this phone only".
- **Erase everything on this phone** (Settings > Danger zone): Back up first? (Back up now / I already have a backup) → Erase everything? with the counts, "Keep my data" first → "Whoa there, gearhead." → the breaker bar: drag the handle down around the nut; it resists, talks, ticks, springs back if let go early; pulled all the way it cracks loose and erasing starts (database, saved files, caches, settings, the sign-in key, scheduled work, notifications) → "Clean slate" → the app restarts at the welcome screen. With TalkBack, an "Erase everything" action replaces the drag.
- Tested by `BackupTest`: a row in every table, files in every folder, settings of every type; back up, erase (checked empty), restore, and everything compares equal; photos move to another app's folder; bad, hostile and newer files change nothing.

## D159 — Shop rate kept through app updates; door sticker works on a new vehicle (release 2.5.10)
Daniel: the shop labor rate disappeared after each app update (phone only, no computer), and Door sticker on Add vehicle did nothing.
- **Shop rate:** saved with `commit()` (on disk at once), and `SecureStore.flushToDisk()` runs before the in-app updater installs, because the installer replaces the app without the pause that normally writes queued settings. A sync no longer marks the rate, report name or Quick Log row as sent when it changed while being sent. Tests: `SyncCompatTest` (typed during a sync; kept after restart; on disk before an update), `ScreensTest.shopRateStaysAfterTheAppIsReopened`. The update fix shows on the first update after 2.5.10 (2.5.10 itself is installed by the old updater).
- **Door sticker:** always enabled. With no make or nickname yet it opens `sticker/new`; the read values and photos go back to the form and are saved with the vehicle; the sticker's VIN fills the VIN box. `ScreensTest.doorStickerOpensTheScannerOnANewVehicle`.
- **Disabled buttons** (`SecondaryButton`) are drawn greyed out.

## D160 — Pro in the walkthrough, the vehicle tour and the setup list (Google Play build; release 2.5.11)
Daniel reviewed and edited the preview boards 9a-11 ("push out"). Words in `domain/Walkthrough.kt` (and `docs/walkthrough/text.js`) carry marks: `{PRO}` / `{FREE}` draw a small tag, `[[...]]` is a sentence shown only without Pro (`ProText`, `TaggedText`). With Pro, and always in the direct build, every mark disappears (`Pro.has`: direct = true; Play = `SecureStore.proUnlocked`, set by the purchase check once Play Billing is in).
- **First-launch tour (Play):** a Ratchet Wrench Pro page between Metrics and the last card: "Most of what you've seen so far is free...", six lines (two or more vehicles; reads your owner's manual and service schedule; photos and receipts on service records; advanced metrics and analytics; generate reports; sync with your computer, Windows or Docker), Unlock Pro · $4.99 / Maybe later. With Pro it reads "Welcome to Pro! Thanks for backing an independent developer." Until Play Billing exists, Unlock Pro says buying opens with the Google Play release.
- **Tags:** Your Vehicle (service schedule), Metrics (Pro-only line about services by year and the records behind the numbers), last card (manual and schedule PRO, Carfax and warranty FREE); tour: Reminders, Parts, History (Pro-only line about photos and receipts), I Love Metrics, Specs, Documents (Pro, per Daniel), Rest of the Toolbox (Carfax FREE, report PRO), and "See what Pro adds" on the last step (route `pro`).
- **Setup list (Play):** the manual and schedule items are tagged, open the Pro page, and don't count until Pro is bought; the OBD-II item is hidden until Pulse is turned on. Tests: `WalkthroughWordsTest`, `WalkthroughScreensTest.playBuildShowsProInTheWalkthroughAndList`.


## D161 — A one-time "in active development" note in the Garage (release 2.5.12)
Daniel: after the welcome and the walkthrough, the Garage should say once that the app is still being built and where to send bugs and ideas.
- A new install (phone, both builds) shows a small card at the top of the Garage, after the walkthrough is finished or skipped: "Welcome to Ratchet Wrench. This app is in active development. If you find a bug or have an idea for a feature, go to Settings and add it there." Buttons: Got it, Open Settings (Settings has Report a Bug and Suggest a Feature).
- It stays until one of the buttons is tapped, then never shows again (`SecureStore.devNotePending`, set on a new install beside the walkthrough flag). Phones updating from an earlier version don't see it. The walkthrough itself is unchanged. The web app has no walkthrough, so it has no note.
- Tests: `WalkthroughScreensTest.garageShowsTheDevelopmentNoteOnce`, `developmentNoteOpensSettings`.
- **2.5.13 (Daniel's wording):** no title. Text: "This app is in active development with bugs and enhancements constantly being addressed and implemented. If you find a bug or have an idea for a feature you'd like to see, please share it by going to Settings and scrolling down to Feedback & Support." Buttons: Sounds Good, Open Settings.

## D162 — Ratchet Wrench is proprietary: all rights reserved (no release)

- Daniel does not want the code open source for anyone to use, including the desktop and Docker parts.
- The repository never had a license file, so it was never open source; this makes that explicit. `LICENSE` is now a proprietary "all rights reserved" license (© 2026 DSM Labs): no copying, changing, distributing, hosting or reuse without written permission. People who get a released build may install and run it for their own use.
- Third-party parts keep their own licenses and are listed in `LICENSE` (PDF.js, Swagger UI, the OFL fonts, three Lucide icons).
- The Docker image carries OCI labels (`org.opencontainers.image.licenses=LicenseRef-DSM-Labs-Proprietary`, vendor DSM Labs) and `/app/LICENSE`; the desktop build bundles `LICENSE`. README has a License section.
- The repository and the ghcr.io image are still public. Making either private is Daniel's decision (a private image would need a sign-in for `docker compose pull` and the Docker updater).

## D163 — The copyright line in About (release 2.5.14)

- Settings > About ends with "© 2026 DSM Labs. All rights reserved." on the phone and on the web page (the server, Docker and the desktop app all show the web page). Same words everywhere (`COPYRIGHT_LINE` in `AccountScreens.kt`, `web/js/views/settings.js`).
- The phone's About no longer says "Free and open source." (Daniel, with D162).
- Released together with D162's license change.

## D164 — Deleting a vehicle sends it to the crusher (release 2.5.15)

- Edit vehicle > Delete vehicle > Delete opens a crusher screen (`ui/screens/CrushScreen.kt`, route `crush/{id}`). The side walls squeeze the vehicle first; then the top platen drops between them and crushes it into a cube. The platen is one fixed size, the gap the walls close to, and never shrinks (Daniel). The left wall then shoves the cube off the side and the Garage comes back, with a short note of what was deleted (records and photos counted). About 4.3 seconds.
- Car and motorcycle each have their own drawing and cube. The crunch uses the breaker bar's shake and strong buzz; the squeeze ticks.
- The delete (`Repository.deleteVehicle`) starts when the screen opens and runs in the background; the animation only waits for it. If it fails, the show stops and the error is shown with a Back to the Garage button. Animations off on the phone: no show, straight to the Garage.
- Timing and positions are pure maths in `domain/CrushTimeline.kt`, tested by `CrushTimelineTest`.
- Delete vehicle is a red outline with a red trash can (Daniel picked option 1 of three), like Erase everything. Phone only; the web's delete is unchanged.
## D165 — Buying Pro through Google Play Billing (Google Play build; release 2.5.15)
Daniel approved the plan ("Approve, billing only"): buying and restoring Pro now, with no Pro feature locked yet (that is a separate step).
- **Library:** Play Billing `billing-ktx` 9.2.1, in the Play build only. The direct build has no billing code and always has Pro. `check_play_build.py` checks the Play build has `com.android.vending.BILLING` and no location permission (the library brings `play-services-location`), and that the direct build has no billing.
- **One product:** `pro_unlock` (`ProPurchase.PRODUCT_ID`), a one-time product at $4.99, never used up. A finished purchase is confirmed to Play at once (Play refunds an unconfirmed one after 3 days); a failed confirmation is retried the next time the app opens. A pending payment shows "Waiting for your payment to clear…" and turns Pro on by itself when Play confirms it.
- **Restore:** each time the app comes to the front the Play build asks Play what the Google account owns (`ProBilling.refresh`), so a reinstall or a new phone gets Pro back. The Pro screen also has **Restore purchase**. Only a full answer from Play can turn Pro off (a refund); offline or Play not answering never does (`ProPurchase.decide`, `ProPurchaseTest`).
- **Kept on the phone:** `SecureStore.proUnlocked`, set only from Play's answer (`Pro.set`). No server of ours sees the purchase (privacy policy, PR 132). It is left out of Back up and Restore (`Backup.NOT_BACKED_UP`), so a backup can't carry Pro to another phone.
- **Screens:** Unlock Pro opens Google Play's payment sheet from the walkthrough's Pro page and the Pro screen; the wrench loader shows while Play works; problems are a line of text under the buttons, never a crash. The Pro page turns into the thank-you the moment Pro lands (`hasPro()`).
- **Play Console (Daniel):** payments profile; upload a build with billing to Internal testing; create the one-time product `pro_unlock` at $4.99 and activate it; add license testers.

## D166 — Computer sync is "coming soon" in the Google Play build (release 2.5.15)
Daniel: launch the Play build phone only, with computer sync shown as coming soon ("Phone only, sync coming soon"); greyed out rather than hidden; leave the privacy policy as it is (it covers sync for later).
- **Play build (`Pro.syncSoon`):** the first-launch "Connect to my computer or home server" card and Settings → Sync are shown greyed out with a COMING SOON tag and a "Coming soon" button that can't be pressed. "Use on this phone only" says "Syncing with your computer is coming soon." The Pro page's sync line reads "Sync with your computer (coming soon)" (`Walkthrough.proLines(syncSoon)`).
- **Unchanged:** the direct build, the desktop app and Docker sync as before. Sync becomes a Pro feature when Daniel turns it on; people who bought Pro get it then.
- **Store listing text** (`store-listing/listing-text.md`): "Coming soon: sync with Ratchet Wrench on your own computer"; no other sync promise. Privacy policy untouched.
- Test: `WalkthroughScreensTest.playBuildShowsProInTheWalkthroughAndList` checks the greyed-out card and the Pro line.

## D167 — The Docker image runs on ARM as well as x86-64 (release 2.5.16)
Daniel's UGREEN NAS (ARM, arm64) couldn't pull `ghcr.io/dannyspace21/ratchet-wrench:latest` ("no matching manifest for linux/arm64/v8"): only an amd64 image was published.
- **Release workflow (`android.yml`):** the `docker` job builds the image twice, natively on GitHub's x86-64 runner and on its ARM runner (`ubuntu-24.04-arm`, no emulation), checks each was built for the right processor and smoke-tests each (`/api/health`). On main it pushes `X.Y.N-amd64` and `X.Y.N-arm64`; the new `docker-manifest` job joins them under `X.Y.N` and `latest` (`docker buildx imagetools create`) and fails if either processor is missing. The release waits for it.
- **Nothing changes for amd64 users:** same names, Docker picks the matching image. The Docker updater (Settings → Updates) and `install.sh` pull by name, so they get the right one too.
- The base image (`python:3.15.2-slim-trixie`, pinned digest) is multi-processor, and every Python package in `server/requirements.txt` has a hashed arm64 wheel, so the ARM build uses the same locked, hash-checked inputs.
- 32-bit ARM is not supported. `docs/DOCKER.md` says so.

## D168 — Phone and Docker release separately; Windows releases paused
Daniel: "the android and docker release be their own separate pipeline cause not every fix requires both items be updated. For windows I want to pause future release for now and just focus on docker and android."
- **Phone (`android.yml`, unchanged name so run numbers and version codes keep going up):** runs on pushes to `main` that touch `android/`, `catalog/`, `icons/`, `brand/`, the emulator scripts or the workflow. Builds, tests and publishes the APK as a GitHub Release (with the Play bundle as a build download, as before). Release notes are still required. Version from `.github/version-base`, as before.
- **Docker (`docker.yml`, new):** runs on pushes to `main` that touch `server/app`, `server/requirements.txt`, `server/Dockerfile`, `web/`, `catalog/`, `icons/`, `brand/`, `LICENSE` or the workflow. Web unit tests, then the amd64 + arm64 build and smoke test (D167), then `X.Y.N` and `latest`. **No GitHub Release**: the phone's self-updater reads the newest GitHub Release, so that stays the phone's. Version from `.github/docker-version-base` (series and base, N = run number - base; the first Docker-only release is 2.5.17).
- The two counters are independent, so a phone 2.5.N and a Docker 2.5.N can be different builds.
- **Windows desktop:** the `desktop` job is switched off (`if: false`) and no release includes the Windows zip. The code and `desktop/` stay; bringing it back is a two-line change.
- A shared file (`catalog/`, `icons/`, `brand/`) releases both.

## D169 — Signing in to a server always sends the phone's data up; a refused photo re-sends its vehicle
Daniel paired his phone with the new Docker server on his NAS: the phone said the sync went through, but nothing reached the server, and every photo upload got "404 Not Found".
- **Cause:** at sign-in the phone queued everything for upload only when it came from phone-only mode or the address was new. The address is saved before signing in, so a second try at the same address (after a failed one) queued nothing. The phone's vehicles never went up, and their photos were refused because the server had no such vehicle.
- **Fix 1 (`AccountScreens.kt`):** every sign-in queues everything for upload. Harmless for the same server: the newest copy of each record wins.
- **Fix 2 (`SyncEngine.uploadPhotos`):** when the server answers 404 to a photo, its vehicle and record are queued again, so the next sync sends them first and the photo after them. A phone already in this state heals itself after updating, with no new sign-in.

## D170 — Scanning the connect QR code signs in by itself again
Daniel scanned the web app's "Connect a phone" QR code with the app's Scan QR code button, and still had to type his password. The server never heard from the phone.
- **Cause:** the scanned code reached the Connect screen for one frame only. The next frame of the slide-back animation passed nothing, which cancelled the sign-in before it started.
- **Fix (`Navigation.kt`):** the Connect screen keeps the scanned code until it has been used. No password is needed, which is the design: the code works once, for 10 minutes, for the account that made it.

## D171 — Settings > Connected devices (web app)
Daniel approved the mock-up (without its intro paragraph): "connected device mock up looks good lets release it".
- **Web:** Settings > Connected devices lists every phone and browser signed in to the account, newest first with this browser on top: name, make and model, Android and app version, when it last synced, its address and when it connected. "This browser" and "Synced" (synced in the last 15 minutes) tags. **Rename** (up to 40 characters; empty goes back to the make and model) and **Disconnect** (signs it out; not for this browser) with a confirm. "Connect a phone" goes to the QR card.
- **Server:** `GET /api/auth/devices`, `PATCH /api/auth/devices/{id}`, `DELETE /api/auth/devices/{id}`; another account's device is a 404. Each login (`auth_tokens`) keeps `device_name`, `device_model`, `device_os`, `app_version`, `last_ip` (migration 10), noted at most once a minute with its last-used time. A browser is named from its User-Agent ("Edge on Windows").
- **Phone:** every request carries `X-RW-Device` (maker once, then model), `X-RW-OS` and `X-RW-App`, plain ASCII only (`Api.deviceName`, `DeviceHeaderTest`). A phone on an older version shows as "Android phone" until it updates.
- Dropped from the mock-up: the "Update available" tag (the server doesn't know the newest phone version).

## D172 — The Docker server uses less memory when idle
Daniel: 118 MB idle on a 3.8 GB NAS.
- The PDF report library (fpdf2 and fontTools) loads on the first report, and HEIC photo support on the first HEIC photo, not at start-up. Measured at start-up: 99 MB before, 77 MB after.
- The image sets `MALLOC_ARENA_MAX=2`, so the many request threads share two memory pools instead of one each, which keeps memory from creeping up over time.

## D173 — Phone releases run the tests, the code checks and the build at the same time
Daniel: "as long as it does not degrade performance and cause false builds to occur, yes."
- `android.yml` splits the old single phone job into three that start together after `check`: `android-tests` (unit and screen tests), `android-lint` (lint of both builds) and `android` (signed APK and Play bundle, then the APK checks). The emulator still waits for the APK, and **publish waits for all of them**: a failing test or lint still stops the release. Same checks as before, nothing skipped.
- Test builds of a branch run in their own queue (`concurrency: release-<branch>`), so they never hold up a release from `main`.

## D174 — A connected phone sends everything once after updating; Disconnect is a filled button
Daniel, after 2.5.17: the phone shows under Connected devices and says it synced, but nothing reaches the Garage on the server. The D169 fix only re-sent records at a new sign-in, or for a photo the server refused; a phone already connected, with no refused photo, still never sent its older records.
- **Phone (`SyncEngine.run`, `SecureStore.fullSendDone`):** the first sync after updating queues everything on the phone once, then remembers it did (`full_send_v1`, kept out of backups). Harmless for records the server already has: the newest copy wins.
- **Web:** Disconnect on Settings > Connected devices is a filled red button with white words in light mode and dark words in dark mode, like the other filled buttons (Daniel).

## D175 — A phone build retries once when Maven Central refuses a download
A phone test build failed with "429 Too Many Requests" from Maven Central (a download refusal, not the code). `scripts/gradle-retry.sh` runs each Gradle step and, only when the log shows a refused or timed-out download and no failing test, lint error or compile error, waits 90 seconds and tries once more. Every real failure still stops the release at once.

## D176 — Sync problems show up: the server logs what it got and refused; the phone says what was refused
Daniel, after 2.5.18: still nothing from the phone in the NAS Garage. The phone marked a record the server refused as sent, without a word, and the server log only showed "POST /api/sync 200".
- **Server (`routers/sync.py`):** each sync from a phone writes one line to the log ("Sync from admin: received 4 vehicles, 12 entries") and one line per kind of refusal with the server's reason.
- **Phone (`SyncEngine.applyResults`):** a refused record stays queued and is sent again next sync, and Settings shows "Your computer or server didn't accept N records: <reason>".

## D177 — Back up and Restore on the computer / Docker app
Daniel: "there should be a Back and restore like on Android for the docker".
- **Settings > Your data** (web, administrators only, because a backup holds every account): **Back up** and **Restore**, the same steps as the phone (D158). The phone's `.rwbackup` name is kept; the file is a zip with `manifest.json` (`"source": "server"`), the whole database copied with SQLite's own backup call (the app keeps running) and every file in the uploads folder.
- Back up runs in the background with the wrench loader, progress and Cancel, then the browser downloads the file. The finished file can be downloaded again for 6 hours.
- Restore is two steps: the file is uploaded and checked first (a server backup, a sound database, a layout this version can open; nothing changes yet), then the page shows what is in it. When the server already holds data there is a red warning and a box to tick before **Replace everything with this backup** works. An older backup is brought up to date by the usual upgrade on opening.
- The data from before a restore is moved (not copied) into `before-restore/` in the data folder, one copy, replaced by the next restore. If the swap fails, everything is put back.
- Accounts, passwords and connected phones come back as they were in the backup. A phone backup is refused with a message that says to restore it on the phone (its database is laid out differently); a phone's data reaches the server by connecting it.
- Code: `server/app/backup.py`, `server/app/routers/backup.py`, `web/js/views/your-data.js`, `web/js/backup.js`; tests `server/tests/test_backup.py`, `web/tests/backup.test.mjs`.

## D178 — A car with a photo reaches a new server
Daniel, NAS (brand new Docker server): the phone said it synced, a car added afterwards showed up, but none of the older cars did, and every photo upload got "not found". The server refused a vehicle whose photo it hadn't received yet, and the photo can only be uploaded once its vehicle is on the server, so a car with a photo (and with it every record of that car) never got in.
- **Server (`records.upsert`):** a vehicle's photo link is kept when the server doesn't have that photo yet; the phone's upload fills it in right after. A photo that belongs to another account is still refused.
- **Phone 2.5.19 (`SecureStore.fullSendDone`, now `full_send_v2`):** the phone had marked those refused cars as sent, so its first sync after updating sends everything once more.

## D179 — Delete and Disconnect in a confirm box are easy to read
Daniel: the Disconnect button was still hard to read. The confirm box's red button (Disconnect, Delete) had red words on the orange button. Every filled red button now has a red background with white words in light mode and dark words in dark mode, like the other filled buttons (`.btn.primary.danger`, `--on-brand`).

## D180 — An open web page moves to the new version by itself after an update
Daniel, after updating the NAS: he had to hard-refresh the browser to see the new version. Every API answer now says which web app the server runs (`X-RW-Web`, the `/w/<tag>/` fingerprint). When it differs from the page's own, the page reloads at the next safe moment: when you move to another screen, or come back to the tab, and no box is open. It reopens on the same screen.

## D181 — A forgotten password can be reset
Daniel: there has to be a way to reset a password when someone forgets it. The server has no email, so:
- **An administrator** resets anyone else's password in Settings > Account > Users ("Reset password"). The account is unlocked and signed out on every device (`POST /api/auth/users/{id}/password`).
- **The administrator's own password**: run `sudo docker exec -it ratchet-wrench python -m app.reset_password <username>` on the server (`server/app/reset_password.py`). It prints a new random password (three groups of four easy-to-read characters), unlocks the account and signs it out everywhere. Only someone who can run commands on the server can do it.
- **The web sign-in** has "Forgot password?", which explains both. Docker only: no phone release (Daniel).

## D182 — More Smart Shopping stores, matched to the vehicle
Daniel, from a mockup he approved:
- **Cars:** Advance Auto Parts, RockAuto, AutoZone, O'Reilly, NAPA. **Motorcycles:** RevZilla, Partzilla, Cycle Gear. **Both:** Amazon, Walmart, eBay. Cars never show motorcycle stores, nor the other way round. No Rocky Mountain ATV/MC (Daniel doesn't want it).
- A store's `kinds` in the catalog says which vehicles it is for (left out = both). An item for no vehicle shows every store.
- **Find Products** shows one thing to buy at a time, picked at the top, and its stores in groups, the specialists first. Settings lists the stores in the same groups.
- Partzilla sells by the maker's part number, so a known number is searched on its own there.
- Logos: AutoZone and eBay from Simple Icons; RevZilla, Partzilla and Cycle Gear from their own sites; O'Reilly (name part only) and NAPA from Wikimedia Commons. Same terms as D115: they identify the store, and the box says they belong to their owners. No affiliate links.
- AutoZone, O'Reilly, NAPA and RevZilla block automated visits, so Daniel checked their search addresses in a browser. NAPA needs `&referer=v2`; without it the search is dropped and its home page opens.
- The list is in the shared catalog, so the phone and the Docker app both change, each with its own release.

## D183 — Motorcycle owner's manuals are read in full, and a note about sites that block links
Daniel: the Ducati Monster 696 manual missed the fork, brake and clutch fluids, the brake pads and the chain. Motorcycle manuals had never been the focus; all of them have to read right.
- **Motorcycle reader:** `server/app/bike_specs.py`, copied on the phone in `BikeSpecs.kt`, used only when the vehicle is a motorcycle. What it finds replaces the general rules' guesses for the same item. Cars read as before. Change both together and rebuild `catalog/manual_tests.json` (`tools/make_manual_tests.py`).
- **Checked against real manuals:** Ducati Monster 696, Honda CBR500R 2019, Triumph Street Triple, Kawasaki Ninja 400, BMW S 1000 XR and R 1200 GS Adventure, Indian Challenger and Chief, Yamaha MT-10 (MTN1000), Suzuki GSX-R1000. KTM and Harley-Davidson only against sample text written in their style, because no manual could be downloaded.
- **22 new specs:** clutch fluid, fork oil amount and level, final drive and primary oil, battery, brake pads, calipers, discs and their limits, chain wear limit and lube, belt deflection, clutch and throttle play, minimum tread. Shown for motorcycles only.
- **5 new item types with icons:** drive belt, primary oil, cush drive, swingarm, side stand.
- **Links that a website refuses** (Daniel approved the words; every vehicle type, web and phone): a note under the link box, and an error that says to download the PDF and upload it.
- **Not read yet:** a motorcycle's maintenance schedule. Those are grids of drawn symbols, which aren't in the PDF's text. (Read since D187.)

## D184 — Car owner's manuals are read in full, and the owner's own model comes first
Daniel: improve the car side of manual reading, and check it against the manuals he gave.
- **Car reader:** `server/app/car_specs.py`, copied on the phone in `CarSpecs.kt`, used for every vehicle that isn't a motorcycle. What it finds replaces the general rules' guesses for the same item. Change both together and rebuild `catalog/manual_tests.json` (`tools/make_manual_tests.py`).
- **Checked against real manuals:** BMW 5 Series, 2024 Chevrolet Tahoe/Suburban, 2025 Toyota Corolla, 2026 Nissan Rogue Plug-in Hybrid, and the 2024 Chevrolet warranty booklet.
- **One book, several models:** the values for the owner's model and engine are listed first. A value the book gives only for another engine size is left out.
- **New specs:** engine oil specification, transfer case fluid capacity, rear wiper size, key fob battery, trailer tongue weight, overall length, width and height. The engine model and minimum tread depth are now read for cars too.
- **Not offered as values any more:** page numbers as bulb numbers, the sealant kit's pressure, high-speed tire pressures, the worked payload example, and the brake fluid standard's name.
- **Maintenance schedule:** GM's layout ("Every 36 000 km (22,500 mi)" with bullets under it) and Nissan's (one list of jobs per mileage) are read. Nissan's severe-use list only adds to the standard one, so a job on both is due at the points of both. BMW and Toyota manuals only point to another booklet, and the app says which one.
- **Warranty:** surface rust, major emissions parts and the two California emissions terms are read as coverages of their own, and a term may run on to the next line.
- **Not printed in the books, so not offered:** the Tahoe's tire pressures and towing capacity (they are on the door and trailering labels) and the 6.2L Tahoe's oil grade (it is on the oil fill cap).

## D185 — Pro features are locked in the Google Play build until Pro is bought (release 2.5.22)
Daniel: "Pro should unlock everything... if I download it and I don't have Pro, I should not be able to use the stuff that is marked Pro. But if I do buy it... I should be able to just use it as I currently do offline."
- **Locked without Pro (Play build only):** a second vehicle (the first is free); reading the owner's manual and the service schedule (`manual/`, `schedule/`, `share-manual`); Generate Report; the Sauron and Documents tabs; photos and receipts on service records (notes stay free); in Metrics, most frequent services, the by-year chart and the records behind the numbers (the totals and By category stay free).
- **How it looks:** a locked tab or section shows a small card with a key, PRO and one sentence on what is locked, and "See what Pro adds". A locked screen (second vehicle, report, manual, schedule) opens the Pro page with that sentence at the top, above Unlock Pro · $4.99, Maybe later and Restore purchase. Tabs and the Generate Report tile carry a PRO tag. Words are in `domain/ProLocks.kt`.
- **Buying Pro** opens everything at once, on the screen that is showing, with no restart; it works offline after that (Google Play's answer is kept on the phone).
- **Unchanged:** the direct build (always Pro), Carfax import, warranty, Basket, backup and restore, the vehicle photo, record notes.
- Tests: `ProLocksTest` (locked without Pro, open with Pro, opens in place on purchase, first vehicle free).

## D186 — Pulse is coming soon in the Google Play build (release 2.5.22)
Daniel: "pulse should also be behind the paywall for now or shown as coming soon for google play... but it is a pro feature"; "just for google play" (he still tests Pulse on the GitHub build).
- **Play build (`Pro.pulseSoon`), Pro or not:** the Pulse tab shows a grey card, COMING SOON (and PRO without Pro): "Pulse, live readings and trouble codes from an OBD-II adapter, is coming soon. It will be part of Pro." Settings → OBD-II adapter is greyed out and can't be opened; the adapter and trouble-code screens show the same card; no connection light on the vehicle.
- **Direct build:** Pulse unchanged.
- Test: `ProLocksTest.pulseIsComingSoonInThePlayBuild`.

## D187 — Motorcycle maintenance tables are read, and one import looks for everything (release 2.5.23 phone / Docker 2.5.27)
Daniel: the Ducati import "completely ignored the whole maintenance portion", as did his other motorcycle manuals; don't limit it to these brands or strict layouts; "don't ignore warranty information if it is found as well".
- **How a table is read:** from where the words, symbols and lines are on the page, not from the order of the text (`server/app/bike_schedule.py` = `BikeSchedule.kt`; the page itself comes from `pdf_worker.page_grid` / `PdfGridReader.kt`). Nothing in it names a maker: it looks for a row of mileages or months, a column of jobs, and marks explained by the page's own key. Other vehicles use it only when the text gives fewer than 3 lines.
- **Checked against real manuals:** Ducati Monster 696 (40 lines), Honda CBR500R (27), Yamaha MT-10 (45), Suzuki GSX-R1000 (30). All 142 lines were compared with the printed pages, and the phone's reader gives the same 142. Six made-up layouts cover other styles. No Triumph, Kawasaki, BMW, Indian, KTM or Harley-Davidson table has been read yet.
- **Points that also repeat by time:** a rule of `points` may carry `em` (also every N months, counted from when it was last done), as in "600, 7,500, 15,000 mi, or every 12 months".
- **Also in this document:** reading any one document (manual, schedule or warranty) also looks for the other two. A card says what was found, with Check Maintenance and Check Warranty, on Specs and the three document screens, web and phone. It stays until each part is checked or "Not now" is pressed.
- **Warranty in owner's manuals:** terms count only on pages about warranty, so a coolant interval isn't taken for a coverage. New coverage: noise control. When a manual only names its warranties and sends you to a booklet, the card says so and gives the page.
- **Protected PDFs** (Honda, Yamaha) open on the server: `cryptography` was missing.
- **Limits:** a table on a web page or in pasted text loses its columns, and a scan has no text.
- Tests: `test_bike_schedule.py`, `BikeScheduleTest`, `PdfGridReaderTest`, `AlsoFoundTest`, `catalog/bike_schedule_reads.json` (rebuild with `tools/make_bike_schedule_tests.py`), `catalog/warranty_tests.json`.

## D188 — Shorter wording, a sync message that clears, and Back that matches the arrow (release 2.5.24 phone / Docker 2.5.28)
Daniel, from a before/after preview he approved.
- **Settings (phone):** Reminders has one switch, "Enable reminders". "Your data" is "Backup and restore" with no first paragraph. The GitHub sentence under App updates, "You'll see everything before it's sent" and the privacy paragraph in About are gone. Smart Shopping says "Search stores using your specified part number from your Basket, Parts, and Reminders tab." The "Security and privacy details" button stays, because Google Play asks for a privacy link in the app.
- **Google Play build:** no App updates section; the version is in About.
- **Each answer shows in its own card.** "Synced." used to be printed between App updates and Smart Shopping; now the Sync now button itself says Synced for 3 seconds.
- **"Didn't accept N records: Unknown vehicle" after every sync:** deleting a vehicle left its history, specs, parts and more on the phone, and a server without that vehicle refused them each time. Nothing of a deleted vehicle is sent any more, and what is left of it is removed once its deletion is settled (`AppDatabase.removeLeftovers`; a new table with a `vehicle_id` must join `VEHICLE_TABLES`). Real problems still show.
- **Android's Back** does what the arrow does, with the same slide (`page()` in `Navigation.kt`). Swiping back slides when the swipe ends, instead of following the finger.
- **Setup checklist in More:** "Hide" (per vehicle, with Undo), and it goes away when everything is done. Settings > Help > Getting started still opens it.
- **Breaker bar:** ticks grow with the pull, a rumble, then a full-strength hit (`BarBuzz`, needs the VIBRATE permission, which Android never asks about). The last screen says "Torque spec: 0 ft-lb".
- **Walkthrough:** no PRO or FREE labels, nor sentences about Pro, on its cards and the vehicle tour (replaces that part of D160). The Pro page, the setup list's PRO tags and the tags on locked buttons stay.
- **Release notes from now on:** high level, one or two plain sentences for each change, under New and Fixed. Name the manufacturers when a change covers specific ones. No testing details.
- **Web and Docker:** Backup and restore, Smart Shopping and Feedback & Support changed the same way. The rest isn't on the web.

## D189 — Pulse reads everything it can, follows the mileage and warns while driving (phone 2.5.25, Docker 2.5.29)
Daniel, after the first test in his car (2015 Lexus RC 350, 14 values): other OBD2 apps show far more, such as transmission fluid temperature, voltages and every sensor. The goal he set: capture all the data, save it for Sauron, update the mileage and spot problems in real time.
- **Readings:** from 18 to 123 known ones (`Pids`), still only those the car reports: oxygen sensors (volts, lambda, current, trims), catalyst temperatures, both banks' fuel trims, pressures, throttle and pedal sensors, torque, fuel rate, EVAP, EGR, odometer. Shown under headings. psi, gal/h and lb-ft for a vehicle kept in miles. The list is shared with the web (`catalog/pulse_tests.json`).
- **Transmission fluid temperature** isn't a standard reading. Toyota, Lexus and Scion are asked for it their own way (`MakerPids.kt`: requests 2182, then 21D9), read from owners' reports on several forums that agree with each other. Not confirmed on an RC 350. Only requests that read are ever sent; `ObdTest` and `MakerScanTest` check this.
- **Manufacturer sensors for every make** come from OBDb, an open list (Daniel: "Add it now with credit", and not only for Toyota and Lexus: "as much as possible"). `tools/make_obd_makers.py` turns all of its vehicle files into `resources/obd/makers.tsv` and `names.tsv` (the web has the same names in `web/obd/`). These three files are under OBDb's CC BY-SA 4.0; the rest of the app is not. The credit is a line in the README and LICENSE; Daniel decides later how the app shows it and writes to OBDb himself. Nothing on the About screen for now.
- **How a car's sensors are found** (`MakerBook.kt`, `MakerScan.kt`): the list for the vehicle's make, model and year (the make's own list when the model isn't there) is tried 8 requests a round, only while the car stands still, and only with requests that read. What answered is remembered for the vehicle and read in turn on every later drive. A computer that stays silent three times is left alone. Computers with unusual addresses (BMW, tire sensors, VW group) need adapter settings that are undone before anything standard is asked; an adapter that can't do them only loses those sensors.
- **Most OBDb entries aren't confirmed for every model.** A value outside its limits isn't shown, two unconfirmed ways to read one thing are both left out, and an unconfirmed reading never moves the mileage or raises a warning. Pulse says so under the readings.
- **Saving:** the manufacturer's readings are saved each minute only when they changed, in as many snapshots as they need; the phone keeps 10,000 snapshots a vehicle (was 5,000).
- **Speed:** up to six readings go in one request where the car and adapter allow it, one at a time otherwise. Fast-moving readings refresh every round; the rest take turns.
- **Mileage:** few cars before 2019 report their odometer, so the mileage follows the car's "distance since codes were cleared" counter, paired once with the mileage in the app (`LiveMileage.kt`). Miles driven without the app are included at the next connection. It only goes up, adds one odometer entry for each connection ("Read by Pulse"), re-pairs when the owner changes the mileage or codes are cleared, and does nothing when the car's VIN isn't the vehicle's. The demo adapter never changes it.
- **Warnings while driving** (`LiveWatch.kt`): overheating, transmission fluid, oil and catalyst too hot, battery not charging, voltage too high, running lean or rich. The limit has to be passed for 10 to 60 seconds. On the Pulse tab only; notifications stay as decided in D141. The limits are general ones, to be tuned with real drives.
- **Frodo and Sauron are the same thing** (Daniel): Frodo is the area where Pulse data is tried out in Sauron's layout. Pulse Readings, Trouble Codes and the graph additions are therefore in Frodo only, on the phone and the web, and move to Sauron when he says so. New ideas for Pulse data go in Frodo first, never in both.
- A saved reading keeps three decimals, so a full snapshot fits the 1,000 characters a server accepts; no server change.

## D190 — Pulse's readings are tied to the parts they are about (phone 2.5.25, Docker 2.5.29)
Daniel asked how the car's readings connect to the history Frodo already has, and called it the most important thing. They meet at the part: every record belongs to one and has a date, every reading has a time.
- **Not every reading goes in the knowledge graph.** Thousands of numbers would bury it. They stay in the saved history (charts); the graph gets what they mean for a part. The "Saved readings" branch, with the latest value of each reading tied to nothing, is gone.
- **Health signs** (`HealthSigns.kt` = `web/js/health.js`): long fuel trim (air and fuel filters), battery with the engine off, charging (alternator), hottest coolant, coolant once warmed up (thermostat), hottest transmission fluid, hottest oil. Each counts only the driving it needs, over the newest two weeks and at least 10 readings, against a wide general limit. Shared cases: `catalog/health_tests.json`.
- **Before and after a service:** the two weeks before it against the newest two weeks since, never reaching past another service of the same part, and only when the change is worth telling. The record says "Since this service: Long fuel trim 12.0% before, 3.1% after". It states the two numbers and doesn't claim the service caused it.
- A part with no record joins the graph only when its sign is outside the healthy range.
- The vehicle's mileage is saved with every snapshot (`veh_km`, first in the row); it isn't shown as a reading.
- **Not yet:** the rear O2 sensor's swing. One reading a minute is too slow to judge it, so it needs a faster recording first.
- Clear Codes stays as it is (D141). The page for one code (meaning, causes, search online with year, make, model and code) is a mock-up only.

## D191 — Pulse has Live, Health, Trips and Codes, clears codes safely, and has widgets (phone 2.5.25, Docker 2.5.29)
Daniel, from mock-ups he went through round by round and approved for the phone. The computer's version is D192.
- **Four pages.** Live (readings, with the ones he pins at the top), Health (the signs of D190 as cards), Trips and Codes. Tapping a reading, a sign, a trip or a clear opens its graph or details. The graphs are drawn like Sauron's (`PulseCharts.kt`), so nothing looks out of place.
- **Trips** (`Trips.kt` = `web/js/trips.js`, cases in `catalog/trip_tests.json`): counted while driving and saved in every snapshot as `trip_km`, `trip_l`, `trip_idle`, `trip_top`, so they need no table of their own. Ten minutes with the engine off ends one. Fuel comes from the car's fuel rate, or from the air flow in a gasoline engine: close, not exact.
- **Rear O2 sensor sign:** its swing between low and high at a steady cruise, week by week, now that enough readings are saved. Once a minute is still slow, so its limit is wide.
- **Clear Codes** (`ClearCodes.kt`, `ClearCheck.kt`) sits beside Add Service on every Pulse page and works with no codes, for a clean baseline. It appears only when the car itself says the engine is off with the ignition on; the engine speed is asked once more right before. The check engine light goes out only when the car has confirmed. Short words on purpose (Daniel); nothing about inspections (Daniel).
- **A clear is kept in History > Diagnostics,** its own category: it repairs nothing, so it would throw off Repairs and Maintenance. Tapping it shows the codes, whether they came back and the work done since. A clear done by a scan tool or a dead battery is noticed by the car's own distance counter and saved as `outside`. A server older than this refuses that kind, so Docker goes out with the phone.
- **One code's page** (`CodeHelp.kt`): what it means, whether to keep driving, common causes beside the vehicle's own service history, and a search with the year, make, model, code and description. Nothing is sent until the button is tapped, and the words are shown first.
- **Frodo:** Trouble Codes has the graph of codes found, cleared and services (not in Pulse, and not in the Timeline; Daniel). Overview shows readings around a service, as two numbers and never as a cause.
- **Widgets** (`PulseWidgets.kt`): 1 by 4 and 1 by 1, one row high in every state (Daniel). Connect or stop; trip, average and coolant while recording, coolant red when overheating; "Clear check engine light" when the light is on, which opens the app's Clear Codes.
- **Recording with the app closed** needs a silent notification (`PulseService.kt`). Service, permissions and widgets are in the direct build's manifest only (`android/app/src/direct/AndroidManifest.xml`); `check_play_build.py` checks that the Play build has none of it.
- **Not built:** the front O2 sensor's reaction time, warm-up time and misfire counts from the mock-up. They need faster recording or readings Pulse doesn't ask for yet.

## D192 — Pulse on the computer is built from Metrics' parts, and Metrics has nothing from Pulse (phone 2.5.25, Docker 2.5.29)
Daniel turned down the first computer mock-up because it looked like a phone app, asked for the look Metrics and Sauron already have, and approved the second one.
- **Pulse tab** (`pulse-dash.js`): Metrics' time range, tiles, cards and table. Tiles for miles, fuel economy, signs to watch and codes; every health sign beside the graph of the chosen one; miles and fuel economy by week; then a table of readings, trips or codes whose rows open. Connecting and Clear Codes stay on the phone.
- **Sauron on the computer has the Pulse data** (Pulse Readings, Trouble Codes, the graph and the Overview cards), shown only when there is some. Frodo is only on the phone, as the place to try things.
- **Metrics has no Diagnostics card,** on the phone or the computer (Daniel: that is what Sauron is for). Don't add Pulse data there again.

## D193 — Every make's models are built into the app (phone 2.5.26, Docker 2.5.30)
Daniel: the model list only came live from NHTSA, so with no internet it was empty. "There should be a set list already built in."
- **`catalog/vehicle_models.json`** (about 90 KB, copied to the phone's assets): every model of the makes in `MAKE_NAMES`, with its years from 1981, from NHTSA's vPIC. `tools/make_vehicle_models.py` makes it, run in GitHub by `vehicle-list.yml`, then `unpack` the log. Run it again after adding a make, and before a release now and then.
- **The rule** (`VehicleModels.kt` = `built_in_models` in `server/app/catalog.py`, cases in `catalog/vehicle_models_tests.json`): the models of the typed year; every model of the make when the list has nothing for that year. The built-in list shows at once and NHTSA's live answer is added to it. When NHTSA can't be reached, the Model box says so.
- NHTSA has a few makes under another name ("Zero Motorcycles"), and Scion under Toyota: both are in the tool.
- The names are NHTSA's own (a Lexus RC 350 is "RC" there), because recalls are looked up by them.
- The phone's Make and Model lists stopped at 40 names; now they show all. VinFast, Ineos, Plymouth, Eagle, Geo and Daewoo were added.
- **No trims** (Daniel): NHTSA's list has none, and the free ones are partial. A VIN still fills the trim.

## D194 — No Pulse on motorcycles (phone 2.5.26, Docker 2.5.30)
Daniel: motorcycles have no standard OBD-II port, and one behaviour is simpler than a tab with a message. On a motorcycle there is no Pulse tab, no Clear Codes, no Frodo (Pulse's test area), no Pulse sections in Sauron, no OBD-II item on the setup list, and it can't be chosen for the adapter. Some newer bikes do have a standard system, and California requires one from model year 2028: look at it again after a test on a real one.

## D195 — Privacy policy and the in-app link (phone 2.5.27)
Daniel, for the Google Play listing (PR 132).
- **Policy:** `docs/privacy/index.html`, served by GitHub Pages at `https://dannyspace21.github.io/Ratchet-Wrench/privacy/`. It covers the Google Play app only (no GitHub updates, desktop or Docker). Contact dsm.develops@outlook.com, effective December 15, 2026. Every claim was checked against the code; keep it that way when a feature that sends data changes.
- **In the app:** Settings > About has "Privacy policy" (`PRIVACY_POLICY_URL`). The Play build's About shows only that link (no GitHub project or SECURITY.md links, since the repository may become private) and a privacy note naming Crashlytics (if agreed) and ML Kit's counts (`aboutPrivacyText`). The direct build keeps its links. `PrivacyLinkTest`.
- **Data safety answers:** `docs/play/DATA-SAFETY.md` (Daniel's answers: ML Kit counts declared as required Diagnostics; sync to the user's own computer is not collection; bug reports collected, not shared; NHTSA lookups not declared; encrypted in transit: yes).
- **Before the repository goes private:** GitHub Pages needs a paid plan for a private repository, so move the page first (Daniel: later).
- Phone-only release; the web Settings link is left out for now (release only the pipeline the problem is in).


## D196 — Pulse holds its connection during a drive (phone 2.5.28)

Daniel: the adapter kept disconnecting on a 20-minute drive. There was no record of why, so every fault found in the code that could cause it was fixed, and Pulse now keeps a record.

- **A missed answer isn't the ignition being off.** A quiet car is asked five more times over about ten seconds, with the adapter put back to normal each time.
- **It reconnects by itself** for about ten minutes, waiting longer each time (fewer tries when the car itself is silent). It stays the same trip and the same odometer entry. A first connection that fails still says so at once. Clear Codes tries again every second or so while its sheet is open.
- **Screen off:** the phone's processor stays awake while Pulse records, and is let go when it stops.
- **Late answers** are waited out before the next request, so an answer is never taken for another request's.
- **After a drop**, no new manufacturer sensors are looked for and computers with unusual addresses are left alone for the rest of that drive.
- **An unanswered code read** no longer closes the open codes as "cleared by the car".
- **Connection log** (last 60 lines: connected, dropped, why, what was being asked, screen on or off) on the OBD-II adapter screen with Copy, and in a bug report's details. It never holds the VIN.
- Phone-only release.

## D197 — Mileage goes up while driving, whatever the car reports (phone 2.5.29)

Daniel: the mileage didn't change as he drove. It depended entirely on the car's count of the distance since codes were cleared (or its odometer), and nothing said when that didn't work.

- **From the speed when needed:** when the car's own count is missing or hasn't moved the mileage for 5 km, the distance is worked out from the speed for the rest of the drive. The part of a mile left over is kept for the next drive. The car's count stays first choice, because it also covers miles driven without the app.
- A car that reports its odometer is still taken at its word: a mileage in the app above the car's odometer isn't raised.
- **VIN mismatch:** the mileage still isn't touched, and Pulse now says so.
- A problem while saving the mileage is written in the connection log and no longer ends the connection.
- The connection log says how the mileage is followed (odometer, count, speed or not at all).
- Phone-only release.

## D198 — Connection details page (phone 2.5.30)

Daniel: the connection log held nothing useful; he wants connection information he can copy and paste.

- **Settings > OBD-II adapter > Connection details** replaces the Connection log card. It is also linked from the Pulse tab when a connection fails.
- **"Copy all details"** copies everything: app and phone version, permissions and battery setting; adapter, voltage at its port, the car's connection type, VIN check (only whether it matches), readings the car lists and doesn't give; requests, answer speed, missed answers, adapter errors, drops this drive; how the mileage is followed; and the log.
- Kept after the drive, and filled by "Check adapter" too, so there is always something to copy.
- **Log:** 200 lines (was 60), a line every five minutes while connected, and the last six requests before a drop. The VIN and the adapter's address are never in it.
- Phone-only release.

## D199 — "Is this the right car?" instead of a silent stop (phone 2.5.31)

Daniel's mileage stood still because Pulse decided the car's VIN wasn't the saved one, and he was sure it was his car.

- **Both VINs are shown** on the Pulse tab, with "Yes, this is the car". The answer is remembered for that vehicle and the VIN the car gave, and the mileage follows at once. The saved VIN isn't changed.
- **Fewer wrong alarms:** the VIN is asked of the engine computer alone, and asked twice before Pulse says it is another car. A reading whose check digit is wrong counts as not read. A saved VIN with a wrong check digit that differs in at most three characters is taken as a typo.
- Connection details say how many characters differ, never the VIN.
- Phone-only release.

## D200 — The car's odometer wins (phone 2.5.32)

Daniel, on a drive: the mileage goes up now, but the app's number isn't the dash's. When the car's odometer can be read, it should overwrite what is in the app.

- **It replaces the mileage, up or down**, about every 30 seconds, and again after someone types another number.
- **How it is read:** the standard reading (cars from about 2019) first, then the manufacturer's requests from OBDb. Toyota, Lexus and Scion: the engine computer's copy, then the dash's own, which says whether it counts miles or km. (Toyota's dash reading was shown as km even on a car that counts miles; fixed.)
- **Safeguard:** a manufacturer's request isn't certain for every model, so the value has to be read twice, and it is used without asking only when it is within 2% (or 200) of the app's mileage. Otherwise Pulse shows both numbers and asks once: "Use the car's mileage" or "That's not what the dash shows". The answer is remembered; "Not right?" undoes it.
- **When the car doesn't give it:** the car's distance count and then the speed, as before (D197). The starting number is then the owner's to set. Connection details list what each request answered.
- This changes D189's rule that an unconfirmed reading never moves the mileage: it may, once it matches or the owner says so.
- Phone-only release.

## D201 — The last clear before Pulse goes in History (phone 2.5.33)

Daniel: the car knows how far it was driven since its codes were cleared, so why isn't that clear in History? Pulse only noticed a clear when the car's count went back to zero while it was already following it.

- **On the first connection** a "Codes cleared, outside the app" is added to History > Diagnostics, at the vehicle's mileage less the car's count. The car doesn't keep the date or the codes, so the date is the day it was noticed.
- Its mileage is corrected when the vehicle's is (by the car's odometer or by the owner). It is added once; deleting it is final. Not added when a clear is already there at about that mileage, when the VIN is another car's, or when the count is at its highest.
- Phone-only release.

## D202 — What is behind a health sign, and text that can be copied (phone 2.5.34)

Daniel: "Rear O2 sensor swing, keep an eye on it" showed a number and no history of what the sensor did or what the car was doing. And text couldn't be selected almost anywhere.

- **A sign's page** (Pulse > Health) shows how many readings it is based on, the range most of them were in, a graph of the drive where they lay furthest apart, and the highest and the lowest reading with their time, speed, engine speed, load and coolant temperature. It uses the readings already saved once a minute, so drives from before this release show too.
- **The minute a rear O2 sensor moved most** is kept from now on, reading by reading (one a day, the last 7, on the phone only). While cruising, those sensors are read every round.
- The rule itself didn't change, so the web is unchanged.
- **Every screen's text can be held, selected and copied.** Words on buttons, chips and menus can't: holding one is a press. A pop-up is a window of its own and must start its own selection, or Android closes the app, so pop-ups come from `ui/CopyText.kt` and a test refuses Material's own.
- Phone-only release.

## D203 — Frodo's graphs open (phone 2.5.35)

Daniel: tapping a line graph in Frodo did nothing, and digging into the values is the whole purpose of Frodo.

- **Tapping a reading** in Pulse Readings, or "See every reading" on an overview card, opens its own page.
- **One drive:** the graph, high, low and average with their times, and every saved value as a list. Touching the graph or a value shows everything the car said at that moment, with the mileage. Another reading (speed, engine speed, load ...) can be put under it on the same times. Arrows go to the drive before and after.
- **All drives:** the average of each drive on one graph, and a list with each drive's low, average and high; tapping one opens it.
- Readings are saved about once a minute, so faster changes between two of them don't show.
- Frodo only, on the phone; Sauron and Metrics are unchanged. Phone-only release.
- **Graphs say what they show:** the unit up the side and the time along the bottom are named, and holding or sliding on any Pulse graph shows the value and its moment in a bubble (Daniel).

## D204 — Finding a reading in Frodo (phone 2.5.35)

Daniel: a car gives so many readings that the list meant scrolling all the way down. Daniel picked "A. Groups that fold" from three examples.

- A search box stays at the top; every word counts, in any order, in the name or the group.
- Pinned readings come first. They are the same pins as on Pulse's Live page.
- Every group starts folded, with how many readings it has. Each reading is one line: name, small graph, newest value, star. Low, average and high are on its own page.

## D205 — How long Pulse's readings are kept (phone 2.5.36)

Daniel asked for the sweet spot between storage and comparing with 1,000 miles ago.

- **Every value, once a minute:** the newest 10,000 saves of each car, as before (about 2,000 to 5,000 miles, at most about 14 MB). The computer keeps all of them when syncing.
- **A summary of every drive, kept for good:** low, average, high and count of each reading, with the mileage (about 3 KB a drive). Made when Pulse connects, for every finished drive. On the phone only, and part of its backup.
- **Now and before**, on a reading's All drives page: the last 100 miles next to about 500, 1,000, 5,000, 10,000, 25,000 and 50,000 miles ago, each within a quarter of that distance. Only those with readings show. It gives numbers and never says why they changed.
- A corrected mileage doesn't count as distance: a step no car could have driven in that time is replaced by the drive's own length.
- Phone-only release.

## D206 — The new Pulse > Live, and what comes with it (phone 2.6.0)

Daniel picked the parts from HTML mockups, asked that Live not mean a lot of scrolling, and set the order: All readings, Engine map, Tires.

- **Live is three pages behind a switch.** Warnings share one line that opens them; a reading past a safe limit still shows as a full card. While connected the connection is behind the green light, and its card only comes back with a question (another VIN, the odometer).
- **All readings:** rows with a bar instead of tiles. It opens on Main, with anything outside normal and the pinned ones; the rest is under All or a group. A reading is pinned from its own sheet, so the stars are gone (Frodo keeps its own). Normal ranges are general, depend on what the engine is doing (`LiveRange.kt`), and never raise a warning: `LiveWatch` still does that.
- **Engine map:** drawn from the specs (`EngineShape.kt`): rows, cylinder numbers by make, and only the sensors the car lists, so a V6 with one rear sensor has one catalyst. When the specs don't say, the owner picks the layout once. A make without a known numbering says to check it.
- **Misfires by cylinder** come from the car's own test results (service 06, read only), one cylinder every few seconds, not after a drop in the drive. They are saved with the trip as `trip_mf1` to `trip_mf12`. A code such as P0303 marks its cylinder on any car.
- **Tires:** pressures come from the manufacturer's sensors. Unless they are confirmed for the model and named by wheel, nothing is called low until the owner checks once with a gauge; that also puts each sensor on its wheel. Low is a quarter under the door sticker, like the dash light. The trend uses the first reading of each day and compares a tire with the other three, so cold weather isn't a leak. Gauge readings work for any car.
- **Air leak test** (`LeakTest.kt`): fuel trim at idle against 2,500 rpm. The driver holds the pedal; the app only reads. Results are kept on the phone under Codes.
- **Trips** keep everything they had. Where the fuel went is worked out from the saved minutes, so it is close, not exact. Costs show once a fuel price is entered.
- **Health** and **Codes** keep everything too; a misfire or a low tire shows on top of Health.
- Not tried on a real car yet. Nothing about inspections in Pulse, nothing from Pulse in Metrics, no Pulse on motorcycles. Phone-only release.

## D207 — Kia's books are read (phone 2.6.1, Docker 2.5.31)

Daniel sent three 2014 Forte books (owner's manual, warranty booklet, Features & Functions Guide) that gave little or wrong data. The rules go by layout, not by the name Kia, except the ones for its specification pages.

- **Checkbox lists by mileage** (owner's manual): a job is due where it is listed, unless it prints its own interval, which wins. Turbo and non-turbo jobs are separate lines. "(Continued)" lists are followed to the next column or page.
- **Severe use table:** a printed interval replaces the everyday one. Where the book only says "more frequently", the everyday interval stays with a note; the app never makes up a number.
- **Letter chart** (Features guide): the letters are matched to their key. The guide gives mostly miles only, so no months are added. The owner's manual is the fuller source.
- **Warranty booklets in sections:** a length belongs to the section and bullet it is printed under. Coverages for a second owner, for one state, or for some California cars say so in their name, and the owner removes what doesn't apply.
- **Specs** are read for each engine size; the vehicle's engine decides which comes first. Pump octane ("87") is used, not the research number (91).
- The phone and the server give the same result on all three whole books. Shared cases: `kia_forte_2014`, `kia_forte_guide_2014`, and the Kia cases in `warranty_tests.json` and `manual_tests.json`.

## D208 — OBD-II Settings cleaned up, and capitalized buttons (phone 2.6.2)
Daniel, 2026-12-29.
- **No demo adapter on the screen.** `DemoLink` stays in the code for the tests, which set it in `SecureStore`. A phone that still had it chosen goes back to choosing its own adapter (`dropDemoAdapter`).
- **"OBD-II adapter" is "OBD-II Settings"; "Connection details" is "Connection Logs"**, with no explanation under it.
- **The check for new codes is always on**, with no switch, also for a phone that had it off. It still runs only with a chosen adapter and a vehicle, and only a new code sends a notification.
- **Buttons are in title case** on the phone: every word starts with a capital except articles and short joining words (a, an, the, and, or, of, to, for, as, in, on, at, from, with, by), which do when they come first or last. Headings, filters, hints and messages stay in sentence case. The web is not changed.
