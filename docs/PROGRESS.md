# Progress / decisions

## 2026-12-05

* Read the supplied requirements; confirmed that the workspace had no existing source or Git history. Initialized a new repository and preserved the requirements.
* Downloaded TikTok only from the official website's APK URL; verified its APK signature and pinned its exact original bytes.
* Implemented backend, real-data admin panel, signed rule/release protocol, native companion, scoped rootless module and recovery journal.
* Backend automated tests pass for authentication, CSRF/Origin, tampering, replay/conflicts, exact-core compatibility, artifact integrity/publication/revocation, consent/deletion and retention.
* JVM tests pass for signature tampering, interrupted trials, rollback, fallback without a good package and replay prevention.
* Browser tests captured and inspected desktop/mobile layouts, login, empty data, filtering/search, invalid-signature and network-error states. Fixed mobile chart label scaling.
* Native release build and Android lint passed. On-device launch testing caught a missing network-state permission and an API-level compatibility issue; both were fixed. Visual review caught invisible dark status-bar icons and a tinted monochrome logo; both were corrected.
* Deployed an isolated backend on the provided server. Verified HTTPS health with a publicly trusted IP certificate and configured the dedicated renewal timer without editing existing nginx routing.
* Verified actual module loading and `KEEP_SCREEN_ON` in the pinned TikTok on an Android 16 emulator. Upstream LSPatch 0.8 had a class initialization failure during investigation; locked modern build 492 instead, explicitly preserving its prerelease status.

* Split executable behavior into a self-contained 9,480-byte runtime container and stable bootstrap ABI. Verified actual versions 2/3/4 loading while the installed bootstrap remained version 1. The full TikTok APK stayed unchanged.
* Verified trial recovery in the real TikTok process: runtime/rules 4 returned to confirmed 3. Cold startup can persist pending before reporting final health; evidence records that timing explicitly. Unit tests verify exact interruption counters and anti-replay behavior.
* Fixed a final journal edge case: confirmed packages no longer start a new trial on ordinary restarts. All four JVM tests pass, including quick repeated restarts.
* Verified Stable runtime 2 and rules-1 with foreground confirmation. Real Android consent created one installation and one daily event; withdrawal erased both. No test installation remains in the backend.
* Rebuilt the final bootstrap, repeated native theme/font/search QA, and visually reviewed the real screenshots. Waited for the Android 16 IME transition before capturing final large-font search pixels.
* Rechecked the server on Node 22.23.5, successful certificate renewal, public HTTPS health and final browser flows. Revoked test-only candidate releases after recovery testing.
* Created an explicit installation bundle with signature/hash checks and a Russian installation guide. Final requirement/evidence matrix and coverage limits are in `docs/VERIFICATION.ru.md`.

## Single-APK delivery requested by the user

* Replaced the three-package installation with `artifacts/FoxTok-0.1.0.apk`: embedded loader/bootstrap, native launcher/settings, private provider/job and bundled signed runtime 5/rules.
* Added settings-process isolation from TikTok SDK initialization and retained the original SplashActivity alias for entering TikTok.
* Kept shared ZIP ranges during signing: the final APK is 434,439,417 bytes and preserves the pinned nested original. Package metadata/hashes are in `artifacts/single-apk.json`.
* Verified a clean emulator installation with no manager/companion. Installed the single APK on the connected Android 16 phone without removing another user app. The user confirmed that launch now works.
* Updated README and installation instructions for one APK. Physical phone data and user analytics consent were preserved.

Remaining coverage limits are broader OEM/account-dependent flows and long-duration field battery/performance measurements. The pinned loader remains an upstream prerelease; no mass-market certification is claimed.

## Feature expansion and analytics v2

* User authorized a newer pinned core if necessary. Candidate 48.0.4 has documented hash/certificate, but sources currently block binary downloads; 38.3.3 remains pinned until a new binary is actually obtained and verified.
* Added explicit versioned consent, per-day cumulative active time, online presence, last activity, DAU/WAU/MAU, version distribution and privacy-preserving server error aggregates. Existing consent and real installations are preserved.
* Deployed the backward-compatible backend with a consistent SQLite backup. Eight HTTP integration tests pass. Browser QA passed for empty/populated data, usage chart/tooltip, periods/channels, desktop/mobile; screenshots reviewed.
* Built/installed an isolated single-APK development build on Android 16. Real-server tests verify active time in both processes, zero background/locked-screen time, authenticated erasure of only the test record; baseline real installation retained. Themes and large-font QA passed.
* ABI2 now loads hooks and a settings catalog from the verified runtime, initializes before Application.onCreate, scopes journals/high-water marks by API/core, and separates bootstrap/runtime versions. Twelve actual in-process model/framework checks pass for feed/SIM/privacy controls; server-dependent functions remain unverified.
* A QEMU host crash exposed upstream's non-atomic module extraction. Added a minimal outer cache pre-loader with hashing, fsync, atomic replacement and process locking; zero-byte/equal-size corruption regressions pass, followed by successful Android startup. No account/settings/draft paths are touched.
* Built `FoxTok-0.2.2.apk` (434,488,701 bytes; SHA-256 `44eef8009c27cf82f6aac378f621467bb9b1192c18e2559d6c9b1be37c1b1824`), installed over the user's existing app and verified the exact installed bytes. After the owner unlocked the phone, native settings and TikTok opened; the screen shows FoxTok 0.2.2 and runtime 22/API2. Phone consent/system settings/data were preserved.
* The damaged emulator instance was retained for investigation; a new isolated `FoxTok_API36_clean` runs on port 5558. Current native themes/font/search QA passes there. API1 production packages are still retained for legacy compatibility.

## FoxTok 0.2.3 settings

* Replaced the single settings list with named sections and a search field available throughout the settings screens. Search handles multiple words, common synonyms, Russian and English terms. It identifies the matching section and supports returning directly to it after clearing the search.
* Fresh installs enable feed ad filtering and restrict TikTok's access to contacts and the installed-app list. Upgrades retain the previous values, including the previous defaults for settings the user never edited. Analytics uses the existing explicit consent screen.
* Signed one APK with runtime 23 and checked the menu on Android 16 at normal and 150% font scales in Eclipse, Monet and AMOLED. The fresh emulator encountered a timeout in TikTok's original onboarding during its first launch. Restarting restored the settings flow.
* Release artifact: `artifacts/FoxTok-0.2.3.apk` (434,496,893 bytes). SHA-256: `f4ea9ae7f6d576db17f88b3469a8f696c4b88754ccb1dd30b4620aee22103542`.

## FoxTok 0.2.4 and core migration

* 0.2.4 shipped on TikTok 38.3.3 with ABI 2, runtime 29, signed settings schemas, external links, tracking cleanup and display rate preference. Phone installation and Download copy are recorded in `artifacts/phone-0.2.4-install-evidence.json`.
* 48.0.4 provided a signed split-package baseline. The 48.1.3 universal APK includes both ARM ABIs, targets SDK 36 and matches the pinned publisher and the reference digest. The build now takes an explicit core lock and validates the embedded manifests for both channels, original identity, signature and hash. The separate 38.3.3 lock preserves older releases.
* On an Android 16 emulator, 0.2.5-rc1 installed over 0.2.4. AMOLED, screen-awake and the analytics decision survived. First launch hit a startup ANR, then reached TikTok onboarding. Three missing methods in 48.1.3 disabled the feed hooks in runtime 29. RC1 is a diagnostic build. Screenshots are in `artifacts/screenshots/upgrade-*.png`.


## 0.2.5 on the pinned 48.1.3 universal core

* Repaired the feed model adapters, player track selection and seek bar. The native speed callback is installed. Confirming speed on decoded footage still requires a live feed.
* Added temporary publication details, profile country, exact counters, session duplicate filtering, comment filters, panel sizing and session playback positions. The signed runtime and Android probe test the model and layout paths separately.
* Installed the single APK with runtime 37, API 2 and sequence 126 on Android 16. SHA-256 `3f8ab65b3669218eb295e618b72c3aed2a115f697d5daf8f730563caad79b0bf`. The installed package had one APK and matched the build hash. The production-configured artifact passed 34 native diagnostics. No production release was published.
* App, journal and runtime tests passed (9 + 9 + 2), along with twelve backend and release tests. Android lint reported 45 bootstrap and four runtime warnings, no errors. After the source move the incremental compiler initially omitted runtime classes. A clean rebuild produced the identical DEX and schema. Release verification now requires the entry point and rejects a duplicate copy in the bootstrap.
* The original publisher-signed APK and the modified QA package both occasionally crashed in libTTMachineCore and the Android x86_64 ARM translation layer. See `docs/0.2.5-MATRIX.ru.md` for reproduction evidence, the isolated update cycles, recovery tests and outstanding device/account tests.
* Engine 37 adds comment copying without author prefixes and opt-in PiP. Android diagnostics exercised the original clipboard factory in both modes. A separate VideoView probe verified actual playback across a PiP transition. The TikTok onboarding screen prevents a live feed check.
* The local Beta promotion tool retains the exact tested engine artifact. The public APK and the installed Android 16 package match. See [update instructions](UPDATE.ru.md).

* Engines 38–39 added background menu preferences, the TTM reporting control, separate video and live relay settings, a feed refresh preference and an HD upload request. All 43 checks passed on the isolated QA shell. Two consecutive HTTPS deliveries to this shell left the installed APK digest unchanged. The original ARM translation crash still occurred after both tests.
* Bundled engine 39 with sequence 129. Signed APK SHA-256 `fb75eab3c29e962e7eec9dc5f7477b25b39b69b3ae449f974729ce168bbcde8c` matched the installed Android 16 package. The Beta promotion tool now compares against historical signed bundle identity while enforcing the current expiration of distributable releases.

* A clean Android 16 QPR emulator exposed a misleading confirmation when loop protection rejected the first engine without any prior working version. The settings shell now separates the actual loaded state from the update version floor. Old rollback data and a new live report both showed the inactive state, with stale diagnostics removed. The final single APK SHA-256 is `695ad329ac0bc5247cbc223956bc90b7bc4654f1ec20ecc14f60420291834ea1`. Its unchanged engine passed 43 checks in airplane mode with no available IP route. See `artifacts/rejected-health.json` and `artifacts/runtime-39-offline-final.json`.

* Offline UI testing of the final APK retained 720p and captured three themes and 150% font. The test failed because TikTok crashed at 197 s while the independent settings process stayed responsive. This build is for evaluation only. Stable promotion rejects mismatched source filenames and preserves pre-existing releases on file collisions.

* A fresh BE4B.251210.005 AVD with Android Emulator 37.3.10 reached the TikTok welcome screen, confirmed 39/API 2, and passed the same 43 diagnostics. No TikTok terms or account actions were accepted. The physical-device verification script now checks actual release metadata and writes separate emulator evidence. No phone was connected.

## 0.2.6 and 0.2.7 on 48.1.3

* Engine 39 survived a 335.5 s run on BE4B.251210.005. Engines 40 and 41 added opt-in MediaStore exports after native saves and per-tab navigation filters. The media test compared MP4 and PNG bytes, 88 AAC packets and a decoded JPEG. Version 42 added search and voice comment client flags plus HTTP and SOCKS5 settings. The proxy sink recorded nine HTTP attempts and one SOCKS handshake. No traffic was forwarded. The single 0.2.6 APK was installed and its Download copy verified on Android 17 ARM64. The later 336.3 s emulator run survived. See [0.2.6](0.2.6-MATRIX.ru.md).
* Engine 43 scopes clean video selection to TikTok's save request, checks the selected download ACL and source, and leaves ordinary sharing untouched. The signed local update from 42 was rejected when damaged and accepted intact. The identical module is bundled in 0.2.7. Both emulators passed 64 checks and a separate native request-builder test. All three themes and 150% text were checked. The first 5572 trial remained pending during onboarding and confirmed after reopening in the same process. The BP22 ARM translation crash recurred. No live video transfer, production rollout or 0.2.7 phone install was verified. See [0.2.7](0.2.7-MATRIX.ru.md).

## 0.2.8 · engine 44

* Added native, pause and next modes for ordinary foreground feed videos. The runtime rechecks the current clip, page, adapter, scroll and focus after completion. Native behavior is the default. Loopback delivery from 43 preserved the QA shell hash. The signed 145,525-byte engine is embedded unchanged in 0.2.8.
* The 0.2.7 to 0.2.8 emulator upgrade confirmed the runtime. Both emulators passed 67 diagnostics. Two local VideoView clips exercised end behavior with a test feed. Real settings passed theme, font, search and selection checks. The final APK also passed the native download builder test with synthetic items. Live playback and media transfers, physical installation and production distribution remain unverified. See [0.2.8](0.2.8-MATRIX.ru.md).

## 0.2.9 · engine 45

* Added independent native, show and hide choices for comment photo and sticker availability and optional 4,000 and 10,000 character minimums for the portrait editor limit. All three default to TikTok behavior. A detached native keyboard and input filter accepted 2,200 → 4,000 → 10,000 → 2,200 characters. The two client flags restored their original values. Checked Eclipse, AMOLED, Monet and 150% type. No posts were sent.
* Loopback update 44 → 45 kept the QA shell unchanged. The same signed 150,469-byte module ships in [0.2.9](0.2.9-MATRIX.ru.md). The BP22 emulator recorded a native crash after confirmation. Diagnostics passed on retry. The 0.2.8 → 0.2.9 upgrade on the second emulator confirmed and passed all 73 checks.
* On the installed 0.2.9 APK the native save request builder selected the clean, ordinary and clean sources across three UI settings and fresh processes. Seven excluded cases retained the ordinary source. MediaStore tests independently verified MP4, PNG, AAC and JPEG. Live feed transfers, the production rollout and this version on physical hardware remain unverified.

## 0.2.10 · engine 46

* Added a native, show or hide choice for seek thumbnails in the portrait feed. The override is scoped to the controller's scene check. Native device restrictions remain in force. The detached controller recognized valid metadata and skipped missing, malformed and stale fixtures. Progress events at 25%, 25%, 75% and 10% of a 12-second item requested seconds 3, 9 and 1. The native decoder read two distinct tiles from a local image. The settings screen was checked in three themes and at 150% font scale.
* The local service delivered an intentionally damaged package, then the signed 157,409-byte module. Version 45 survived rejection and version 46 was confirmed. The new offline test requires a successful cold launch, stable PID and fresh Binder results with the service stopped. All 78 checks passed on the updated QA shell, after an offline restart and on the single APK.
* The 0.2.9 → 0.2.10 emulator install retained its data. Trial confirmation remained pending on the initial TikTok popup and succeeded after reopening in the same process. Native video save requests followed the on/off/on setting and all seven restricted fixtures kept the standard source. No live CDN test, account action, physical installation or production release. See [0.2.10](0.2.10-MATRIX.ru.md).

## 0.2.11 · engine 48

* The native locale readers resolve seven language choices independently of SIM settings. Engine 47 exposed partial translation tables. Engine 48 loads regional tables where required. The Russian onboarding screen was visible, while a separate terms popup remained English.
* The isolated 46 → 47 → 48 update retained the language choice. All 81 local checks passed on the updated shell, after an offline restart and on the new single APK. A native crash recurred on the BP22 emulator after confirmation. Trial on the second emulator required reopening in the same process.
* Native save request selection and gallery writes were tested with two local MP4 files. All three toggle states produced the expected bytes. Twelve restricted cases retained the standard choice. Network delivery remains unverified. See [0.2.11](0.2.11-MATRIX.ru.md).
