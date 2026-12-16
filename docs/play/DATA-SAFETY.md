# Google Play Data safety answers (Ratchet Wrench, Play build `com.dsmlabs.ratchetwrench`)

Draft for Daniel to review before filling in Play Console > App content > Data safety.
Based on the code at release 2.5.14 (Play flavor). Items marked **Q** need Daniel's answer.

Privacy policy URL (once GitHub Pages is on, served from `main` /docs):
`https://dannyspace21.github.io/Ratchet-Wrench/privacy/`

## What the Play build sends off the phone

| Data flow | Code | Goes to | When |
|---|---|---|---|
| Crash reports | `src/play/.../CrashReporting.kt`, Play manifest | Google Firebase Crashlytics | Only after the user taps Send reports (off at start) |
| ML Kit usage counts | Play manifest re-opens the `datatransport` cct backend (D156) | Google | Whenever the scanner is used. **Not gated by the crash report choice** |
| Bug reports and suggestions | `data/BugReports.kt`, `relay/worker.js` | Cloudflare Worker, then a public GitHub issue | Only when the user presses Send |
| VIN decode, model list | `data/Nhtsa.kt` | NHTSA vPIC | User presses Decode VIN / picks a make |
| Recalls | `data/Nhtsa.kt` | NHTSA api.nhtsa.gov | Vehicle history opened / Check for new (year, make, model only) |
| Owner's manual links | `data/ManualFetch.kt` | The website the user pasted | User presses Read |
| Sync | `data/Api.kt` | The user's own computer or Docker server | User connected one |
| Links opened in the browser | Smart Shopping, NHTSA, Carfax, Google search | Retailer / website | User taps the link (affiliate tags are all off, `catalog/affiliates.json`) |

Nothing else: no analytics SDK (D156 says Analytics is not in the app), no ads SDK, no advertising ID, no location. Backups (`.rwbackup`) go only where the user picks. Android cloud backup is off (`allowBackup=false`).

## Section 1: Data collection and security

| Question | Answer |
|---|---|
| Does your app collect or share any of the required user data types? | **Yes** (crash logs, diagnostics, device IDs, bug report text) |
| Is all of the user data collected by your app encrypted in transit? | **Yes** (Crashlytics, ML Kit, relay are HTTPS). See Q2 about sync |
| Which of the following methods of account creation does your app support? | **My app does not allow users to create an account.** (Signing in to the user's own server is not an account with DSM Labs.) |
| Do you provide a way for users to request that their data is deleted? | **Yes**, by email (policy section "Keeping and deleting your data"). Optional when there is no account, but it reads better |

## Section 2: Data types

"Collected" = leaves the phone to DSM Labs or a service working for DSM Labs. Google and Cloudflare act as service providers, so they are not "sharing".

| Play category > data type | Collected | Shared | Processed ephemerally | Required or optional | Purposes | Source |
|---|---|---|---|---|---|---|
| App info and performance > **Crash logs** | Yes | No | No | **Optional** (user consents first) | Analytics | Crashlytics; also the "first lines of the last crash" in a bug report |
| App info and performance > **Diagnostics** | Yes | No | No | **Required** (ML Kit counts can't be turned off, see Q1) | Analytics | ML Kit usage counts; Crashlytics device state; bug report details |
| Device or other IDs > **Device or other IDs** | Yes | No | No | Optional | Analytics, Fraud prevention, security and compliance | Crashlytics / Firebase installation IDs; random install id sent with bug reports (rate limit) |
| App activity > **Other user-generated content** | Yes | No (user-initiated, see Q3) | No | Optional | App functionality | Bug report and suggestion text (public GitHub issue) |
| Personal info (name, email, address, phone, other) | No | No | | | | No field asks for it. A user could type it into a bug report: the form warns it is public |
| Location (approximate, precise) | No | No | | | | The relay sees the IP address only for rate limiting, kept 2 days, never turned into a location |
| Financial info > Purchase history | No (see Q4) | No | | | | Play Billing is not built yet; Google handles payment |
| Financial info > Other financial info | No | No | | | | Service costs stay on the phone |
| Photos and videos | No | No | | | | Stay on the phone; sync only to the user's own server (Q2) |
| Files and docs | No | No | | | | Manuals, receipts, Carfax stay on the phone (Q2) |
| App activity > App interactions, in-app search, installed apps | No | No | | | | No analytics |
| Web browsing history | No | No | | | | |
| Messages, Audio, Calendar, Contacts, Health and fitness | No | No | | | | Not accessed |

### Vehicle data sent to NHTSA

Not declared. The VIN (or year, make and model) goes straight from the phone to a government database at the user's request, DSM Labs never receives it, and Play's sharing exemption covers transfers the user starts and expects. Covered in the policy (section 5). See Q5.

## Decisions (Daniel, 2026-12-15)

1. **ML Kit counts:** declare them as they are. Diagnostics is "collected, required" (ML Kit's anonymous counts go to Google in the Play build whether or not crash reports are on).
2. **Sync to the user's own computer:** not collected (DSM Labs never receives it; the user runs the server).
3. **Bug reports:** collected, not shared (the user presses Send on a form that says the report is public).
4. **NHTSA lookups:** not on the form (user-initiated, straight from the phone to the government database).
5. **Contact:** dsm.develops@outlook.com. Policy effective December 15, 2026.
6. **In-app link:** Settings > About has "Privacy policy" (phone and web), pointing at the Pages address above.

**Encrypted in transit: Yes.** Everything the app collects goes over HTTPS: Crashlytics and ML Kit (Google's HTTPS endpoints), and bug reports (`https://ratchet-wrench-reports.dsm-develops.workers.dev/`, set in `build.gradle.kts`; the relay calls GitHub over HTTPS). The only plain-HTTP traffic the app can make is sync to the user's own computer on a home network, when the user turns that on, and sync is not collection (decision 2).

## Still to do

- **Before making the repository private:** GitHub Pages on a private repository needs a paid GitHub plan (Pro, Team or Enterprise). On the free plan the policy page goes offline when the repository goes private, and Play needs it live. Move the page to its own small public repository (only `index.html`, no code), pay for GitHub Pro, or host it elsewhere, and update `PRIVACY_POLICY_URL` (phone) and `settings.js` (web) if the address changes.
- Turn on GitHub Pages: Settings > Pages > Deploy from a branch > `main` / `/docs`. The page goes live once this is on `main`. This also makes the other `docs/` pages browsable on the site (they are already public in the repo).
- The policy describes Pro as sold through Google Play with the purchase status kept on the phone. Build Play Billing that way (no server of ours sees purchases); if a server ever verifies purchases, add Financial info > Purchase history and update the policy.
