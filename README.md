<p align="center"><img src="assets/banner.svg" alt="FoxTok banner" width="100%"></p>

<p align="center">🌐 <a href="README.md">English</a> · <a href="README.ru.md">Русский</a></p>

<h1 align="center">FoxTok</h1>

<p align="center"><strong>Experimental rootless TikTok mod for Android — feed filters, player controls, downloads and privacy switches in a single APK, with a signed, separately updatable engine.</strong></p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-blue?style=flat-square&labelColor=1a1b27" alt="License: MIT"></a> <img src="https://img.shields.io/badge/Android-9%2B-3DDC84?style=flat-square&labelColor=1a1b27" alt="Android 9+"> <img src="https://img.shields.io/badge/TikTok-48.1.3%20pinned-FF0050?style=flat-square&labelColor=1a1b27" alt="TikTok 48.1.3 pinned"> <img src="https://img.shields.io/badge/engine-48%20%2F%20API%202-8A2BE2?style=flat-square&labelColor=1a1b27" alt="Engine 48 / API 2"> <img src="https://img.shields.io/badge/status-experimental-orange?style=flat-square&labelColor=1a1b27" alt="Status: experimental"> <a href="https://github.com/FoxCoderGit/FoxTok/stargazers"><img src="https://img.shields.io/github/stars/FoxCoderGit/FoxTok?style=flat-square&labelColor=1a1b27&color=e3b341" alt="GitHub stars"></a>
</p>

<p align="center">
  <a href="docs/"><strong>Documentation</strong></a> · <a href="#build-from-source">Build from source</a> · <a href="https://github.com/FoxCoderGit/FoxTok/issues">Issues</a> · <a href="SECURITY.md">Security policy</a> · <a href="LICENSE">License</a>
</p>

> **Status — read this first.** FoxTok 0.2.11 is an **experimental** rootless single-APK mod built for **exactly one TikTok version: 48.1.3** (`com.zhiliaoapp.musically`, versionCode 2024801030, pinned by SHA-256). This repository contains **no ready-made APK and no TikTok** — you build locally from your own legally obtained copy of that APK. **Root, LSPosed, Shizuku and a separate manager app are not required.** The result is signed with a FoxTok key, so it **will not install over the official TikTok** (different signature), and the official app will not update over it. Version 0.2.11 has **not been tested on a physical phone** yet; verification so far is emulator- and model-based (see [Verification & limitations](#verification--limitations)).

## How it works

FoxTok is not a smali/dex patch of TikTok and not a module for an installed LSPosed. It uses an *embedded environment*:

```mermaid
flowchart LR
    A[Your original<br/>TikTok 48.1.3 APK<br/>nested unchanged] --> B[LSPatch embed<br/>no manager]
    B --> C[Legacy Xposed API hooks<br/>FoxTokModule]
    C --> D[Signed engine 48<br/>API 2 · features]
    D --> E[Native settings<br/>Kotlin / Jetpack Compose]
    F[Update server<br/>Node.js + SQLite] -->|signed rules / engine| D
```

1. **Original bytes stay untouched.** The packager (`tools/package-single.py`) runs the external [LSPatch](docs/loader-lock.json) tool in embed mode with the FoxTok module. The original TikTok APK is nested as-is (`assets/lspatch/origin.apk`, hash-checked against [docs/core-48.1.3.json](docs/core-48.1.3.json)); only the outer manifest, launcher and icon are FoxTok's, plus a small safe-loader dex.
2. **Xposed is the hook API, not a requirement.** The module declares itself as a legacy Xposed module (API 82, scope: only `com.zhiliaoapp.musically`), but it is started by the embedded LSPatch loader inside the same APK — nothing extra to install on the device.
3. **Core is verified before hooks.** The module checks the package versionCode and the hash of the original bytes; on any other TikTok build the hooks simply do not enable. Hooks resolve TikTok 48.1.3 methods (including obfuscated names) by reflection through a stable `HookBridge`; if a method is missing, that one setting is marked unsupported instead of crashing the app.
4. **Features live in a signed engine.** Engine 48 is a separate signed runtime (API/ABI 2) loaded by the shell, with its own settings catalogue overlaid by the declarative schema `android/runtime/src/main/assets/foxtok-settings.json`. New features can therefore arrive as a small signed engine update, without a new full APK.
5. **Settings run in their own process.** The `:foxtok` process shows the native Jetpack Compose settings UI (search, themes, update channel) and exchanges a settings snapshot with the TikTok process through a non-exported provider under the same UID.
6. **Safe cache recovery.** A small `SafeComponentFactory` atomically restores the two extracted-APK cache files before LSPatch starts, fixing a known upstream failure where an interrupted extraction left a 0-byte cache — see [docs/CACHE-RECOVERY.md](docs/CACHE-RECOVERY.md).

Three version axes, do not mix them up: the **TikTok core** (48.1.3), the
**engine** (48, API 2) and the **update sequence** of signed rules/engine packages.

## Features

About 82 engine settings plus shell options. Defaults below are for a clean install. Anything marked *unverified* is implemented and locally tested, but not confirmed in a live, signed-in feed.

### Feed filters

| Setting | What it does |
| --- | --- |
| Hide ads | Feed ad entries and the ad preload list (on by default). Other ad surfaces such as splash screens are **not** covered |
| Hide LIVE / Stories / Photo Mode / products / Tako | Per-type feed filters |
| Hide AI-labelled content | Only by TikTok's own AIGC label — not video recognition |
| Text filters | Words in the description, blocked authors (ID/@name), sounds (numeric ID), description languages, author regions |
| Ranges | Duration, views and likes, min/max (0 = no limit) |
| Hide seen | Repeats of the last 500 IDs, in memory only |
| No auto-refresh | Stop the feed from refreshing itself |
| Video info overlay | Publish date, author country, exact (unrounded) counters, shown 2–15 s |

### Player

| Setting | What it does |
| --- | --- |
| Speed | 0.5×–2×, applied on the first frame of a regular feed video |
| End of video | TikTok default / pause instead of repeat / next video (main feed only) |
| Seek bar & preview | Seek bar also on short videos; native thumbnail preview while scrubbing (uses traffic) |
| Resume position | Up to 100 positions, session only |
| Picture-in-picture | PiP request when leaving to the home screen (Android PiP permission required) |
| Background playback | Drives TikTok's existing long-press action; availability depends on video/screen |
| Quality / codec / bitrate | Choose only among tracks TikTok already offered (up to 1080p, H.264/ByteVC1, bitrate cap); if none fits, TikTok decides |
| Refresh rate | Preferred window mode 60–120 Hz; Android may still choose another |
| Screen-awake / immersive | Shell options, additionally gated by signed server rules |

### Downloads & export

| Setting | What it does |
| --- | --- |
| Download without watermark | On the standard *Share → Save video*, asks the core for the separate no-logo variant **if it exists and the author allowed downloads** (on by default). No URL rewriting; burned-in captions, mandatory labels, DRM and audio restrictions stay; if there is no suitable source, a normal save happens. *Unverified in a live feed* |
| Export copies | After a standard save (Android 10+): video copy to `Movies/FoxTok`, photos to `Pictures`, AAC audio extracted to M4A in `Music`, JPEG cover from the first keyframe (up to 1920 px). Folder and naming rules are configurable; the original stays in place |

### Comments

| Setting | What it does |
| --- | --- |
| Full-screen comments, copy without author name | UI conveniences |
| Find / block filters | Search loaded pages and replies; hide by words or authors |
| Comment length | auto / 4000 / 10000 in the vertical editor; the server may still reject |
| Photo / sticker buttons | auto/show/hide; real availability depends on region, account and server |
| Voice comments | **Experimental**; needs microphone and account support |

### Navigation, language & links

| Setting | What it does |
| --- | --- |
| Hide tabs | Shop/GoDeals, Friends, LIVE, Following, Nearby, STEM, the “+” publish button, Inbox (set depends on account/region; Android notifications still arrive) |
| TikTok language | auto/ru/en/uk/de/es/fr/tr, independent of Android, SIM and the FoxTok menu; applies after restart. *Translation completeness of every screen is unverified* |
| External browser | Open sites outside TikTok (login/OAuth and internal pages are not intercepted) |
| Clean copied links | Strip tracking marks from copied links; unknown parameters and signatures are kept |

### Region, proxy & search

| Setting | What it does |
| --- | --- |
| SIM spoofing | Changes only client-side `TelephonyManager` answers (country, MCC/MNC, carrier). **Your IP and the server-side account region do not change** |
| Proxy | HTTP/SOCKS5 without authentication for TTNet and the Java `ProxySelector`; some traffic may still go direct. System network settings and TLS are untouched |
| Private search | Requests non-personalised search; results still depend on the server |
| Request HD upload | HD in the client decision regardless of network; the outcome depends on source and server |

### Privacy switches

Targeted switches, **not** a block of all TikTok telemetry:

| Setting | What it does |
| --- | --- |
| Disable TTM reports | Clears one `reportEnable` flag at startup (on by default) |
| No P2P/PCDN upload | For video and, separately, for LIVE |
| Block clipboard reads | Also blocks pasting inside TikTok |
| Do not share contacts | Address-book queries get an empty cursor (on for clean installs) |
| Limit app list | Shared package lists contain only TikTok; the share-target picker still works (on for clean installs) |
| Disable AppLog events | Blocks this SDK's `onEvent*`; may affect personalisation |

### Shell

Global mod on/off switch, search across all settings (Russian and English terms and synonyms), Eclipse/Monet/AMOLED themes, Stable/Beta update channel, and a “check patches” diagnostics screen (81 local model/framework checks in 0.2.11 — these are **not** a check of your account, feed or ad surfaces).

## Compatibility & requirements

| | |
| --- | --- |
| TikTok core | **Exactly 48.1.3 universal**, `com.zhiliaoapp.musically`, versionCode 2024801030, exact SHA-256 in [docs/core-48.1.3.json](docs/core-48.1.3.json). Hooks are tied to this build's obfuscated names; another core will not enable |
| Android | minSdk 28 (Android 9+), target/compile SDK 36. Export copies need Android 10+. Actually verified mainly on Android 16 emulators; 0.2.11 is **not verified on a physical phone**, OEM firmware, battery and long-run behaviour are unmeasured |
| Root / LSPosed | Not required. One APK installs like a normal app |
| Signature | FoxTok's own key — it will not install over official TikTok, and removing the old app can destroy local drafts; back them up first (see [docs/INSTALL.ru.md](docs/INSTALL.ru.md), in Russian) |
| CPU | The universal core contains ARM32+ARM64. On an x86_64 emulator with ARM64 translation an intermittent native crash is known (also on unmodified TikTok) — x86 is **not** a supported target |
| Account | Sign-in, age checks and server restrictions are TikTok's own; FoxTok does not bypass them |

## Build from source

The verified build environment is **Windows + PowerShell**. A Linux/macOS build is not documented or promised. There are three levels; most people only need the first.

**You supply your own:** JDK 17, Android SDK 36 with Build Tools 36.0.0 in the standard directory, Python 3.11+ with the `cryptography` package, Node.js 22.15+. For video-recording checks also FFmpeg and a separate emulator; SSH operations use `paramiko`. Your keys, keystore and admin password are generated locally by `init`/`configure` — back up `data/` separately: packages signed with new keys are a new instance, and losing the keys means installed copies can no longer be updated.

### Level 1 — modules, without TikTok

Development starts without TikTok. In the root of a fresh clone, run in order; on error, stop and fix the cause:

```powershell
python tools/bootstrap-build.py
npm.cmd ci --ignore-scripts
node tools/init.mjs
python tools/configure.py
Set-Location android
.\gradlew.bat :engine:test :runtime:testReleaseUnitTest :runtime:assembleRelease --max-workers=2
Set-Location ..
python tools/bundle-runtime.py --api 2 --version 48 --sequence 1
Set-Location android
.\gradlew.bat :app:testReleaseUnitTest :app:assembleRelease --max-workers=2
Set-Location ..
python tools/verify-module-assets.py android/app/build/outputs/apk/release/app-release.apk
npm.cmd test
npm.cmd run check
```

The bootstrap script downloads only the Gradle Wrapper and the Xposed API, both SHA-256-checked. `init.mjs` is only for creating your own instance; sequence `1` is the initial bundle of a new instance — when updating an existing instance, keep the keys and increase version/sequence numbers. The result is the internal module with the bundled signed engine, **not** a ready FoxTok APK.

### Level 2 — full single APK with your own original

Additionally you need: **JDK 25**, your own legally obtained original TikTok 48.1.3 APK at `.local/tiktok-4813.apk` (exact hash/certificate from [docs/core-48.1.3.json](docs/core-48.1.3.json); where to obtain it is your responsibility — this repository does not provide it), and the external LSPatch tool at `third-party/lspatch-v1.2-492-release.jar` (pinned by SHA-256 in [docs/loader-lock.json](docs/loader-lock.json); check [third-party/README.md](third-party/README.md) for component restrictions). Use separate output names for an isolated build:

```powershell
python tools/package-single.py --qa --output artifacts/FoxTok-local.apk --metadata artifacts/local.json
```

### Level 3 — your own update server

The server is Node.js with no runtime dependencies beyond built-in modules (HTTPS, crypto, SQLite) plus a static admin panel. Honest warning: there is
**no one-command local quick-start yet**. By default the local Android configuration points at `https://10.0.2.2:18090` (the emulator host address) with a pinned development certificate, while `node tools/init.mjs` creates a plain-HTTP local server config — bringing up a local HTTPS endpoint that matches the app default is not documented as a single step, and the deployment tools (`FOXTOK_DEPLOY_IP`, `FOXTOK_SSH_PIN`) modify a remote server over SSH and are not needed for local tests. For your own server, set your address and verifiable TLS in the service configuration **before** building the shell, and remember your keys only update your own instance. Details: [docs/UPDATE.ru.md](docs/UPDATE.ru.md) (in Russian) and [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) (note: it still describes an older version in places).

## Signed updates

Two package kinds, both delivered as a signed envelope `{keyId, payload, signature}` with **ECDSA P-256/SHA-256** over the exact manifest bytes; public keys are baked into the shell, the private release key never goes to the server:

| Kind | Contents | Effect |
| --- | --- | --- |
| Rules | Signed JSON | Can only enable/disable two built-in shell options (`screen-awake`, `immersive`). No downloaded code runs |
| Engine | Signed runtime APK (~160 KB) | Feature code + settings schema; activates on the next TikTok start, no Android install, no root |

The client independently verifies signature, schema, kind, channel (**Stable/Beta**, separate caches and journals), expiry, sequence (anti-replay high-water marks), exact core/API compatibility, and for the engine APK also size, SHA-256, package, versionCode and certificate. A new engine is on trial: 15 seconds of focused foreground confirm it; two interrupted starts roll back to the last confirmed package, with the factory-bundled engine as the final fallback. Rollout cohorts (5%/25%/100%), drafts and revoke (stops further delivery, never forces a downgrade) are supported server-side. A new TikTok core, loader, trust certificate or manifest permission still requires a new full APK. Full protocol: [docs/UPDATE.ru.md](docs/UPDATE.ru.md) (in Russian).

## Privacy

FoxTok analytics are **opt-in only** and off by default; updates and features work without them. With consent v1 the server receives a random installation ID, a deletion token, Android/core/rules/engine versions, channel and state. Consent v2 (separate; old consent never silently expands) adds foreground presence, last activity and daily foreground time totals. There is **no** TikTok account ID, history, media, geolocation, contacts or hardware ID; IPs and request URLs are not written to the analytics log. Analytics are kept 90 days, release audit 365 days; withdrawing consent stops collection immediately and deletes the server record. See [docs/PRIVACY-NOTICE.ru.txt](docs/PRIVACY-NOTICE.ru.txt) (in Russian).

The privacy switches in [Features](#privacy-switches) are targeted client-side measures against specific TikTok SDK behaviours. They do **not** block all TikTok telemetry, and FoxTok makes no claim that using it is safe for your account.

## Repository layout

| Path | Contents |
| --- | --- |
| `android/app` | Shell/bootstrap (Kotlin, Jetpack Compose): settings UI and themes, search, `FoxTokModule` Xposed entry, embedded environment, engine loader/verifier, settings provider, update client, consent analytics |
| `android/engine` | Stable ABI (Java): `FeatureRuntime`, `FeatureHost`, `HookBridge`, `WindowRuntime`, envelope verification, update journal |
| `android/runtime` | Engine 48 (Java): `FeatureController` catalogue, hooks and diagnostics, plus focused feature classes and the `foxtok-settings.json` schema |
| `android/safe-loader` | Atomic recovery of extracted-APK cache files before LSPatch starts |
| `server/` | Node.js update/telemetry server (`server/src`) and admin panel (`server/public`) |
| `tools/` | Build, packaging, signing, publishing and QA scripts (mostly Windows-oriented) |
| `tests/` | Backend tests (auth/CSRF, signatures, publish/revoke, consent/deletion, retention); JVM tests live in the Android modules |
| `docs/` | Architecture, update protocol, install notes, privacy notice, version matrices, core/loader locks |
| `third-party/`, `LICENSES/` | Third-party component notes and license texts |

## Adding a feature

There is no dedicated contributor guide yet; the working recipe in the current code is:

1. Add the runtime setting and its hook in `android/runtime/src/main/java/dev/foxtok/runtime/FeatureController.java` (or a focused class next to it). Resolve TikTok methods by reflection through `HookBridge`, verify descriptors/signatures first, and mark the setting unsupported with a reason when the core lacks the methods — never fail the whole app. Unknown or broken feed entries must be skipped, not wipe the feed.
2. Describe the setting in `android/runtime/src/main/assets/foxtok-settings.json` (type choice/slider, search keywords in Russian and English, dependencies), so the shell can render it without a new APK.
3. Add a local diagnostic for it in `FeatureController` (the “check patches” screen) and, where the logic is model-testable, a JVM test in the runtime module.
4. If the feature needs a new shell capability, extend the stable ABI in `android/engine` — that means an API bump and a new full APK, not just an engine update.
5. Before committing, run `python tools/check-source.py` and review `git diff --cached` (see [Contributing](#contributing)).

Studying how other mods solve a problem is fine; copying their code is not — implementations here are written independently against the 48.1.3 core.

## Verification & limitations

What was checked, and what was not, is recorded per version in [docs/0.2.11-MATRIX.ru.md](docs/0.2.11-MATRIX.ru.md) (in Russian). In short:

- **Checked locally:** module builds and unit tests, settings schema and search, update signing/rollback/journal flows on an isolated service, download-source selection and export copies on local MP4/PNG/AAC/JPEG files, privacy switches, navigation and language values on Android 16 emulators, the 81 in-app diagnostics.
- **Not confirmed:** downloading from a live feed, player behaviour on real decoded live video, PiP/background in real scenarios, sign-in and all account scenarios (messages, publishing, comment photo/stickers/voice, HD upload), regional results after SIM/language/proxy changes, OEM firmware, battery and performance in the field.
- **Known crash:** intermittent native crash under ARM64 translation on an x86_64 Android 16 emulator, reproduced on unmodified TikTok as well.
- **0.2.11 on a physical phone: not tested.** Treat every build as a test build.

## FAQ

**Do I need root, LSPosed or Shizuku?** No. One APK, the loader is embedded; Xposed here is only the hook API.

**Why is there no ready APK in this repository?** A ready package would have to contain TikTok itself, which cannot be redistributed here. Build locally from your own copy (Level 2 above).

**Which TikTok version do I need, and where do I get it?** Exactly 48.1.3 universal with the SHA-256 in [docs/core-48.1.3.json](docs/core-48.1.3.json). Obtaining it legally is your responsibility; the repository does not provide it.

**Why won't FoxTok install over the official TikTok?** Different signing key. Uninstalling the old app can delete local drafts — save them first.

**What are engine 48 and API 2?** 48 is the version of the feature runtime; API 2 is the version of the stable shell↔engine ABI. The engine updates without reinstalling the APK.

**Rules vs engine — what's the difference?** Rules are signed JSON that can only toggle `screen-awake`/`immersive`. Features themselves ship in the signed engine.

**What if an engine update breaks?** It runs on trial: two interrupted starts roll back to the last confirmed engine, then to the factory-bundled one. A rejected factory release disables hooks until a newer candidate arrives.

**Does FoxTok collect my data?** Only with explicit consent, and only the fields listed in [Privacy](#privacy). Without consent — nothing; features and updates work.

**Does FoxTok stop all TikTok tracking?** No. The privacy switches are targeted; see the honest list above.

**Download without watermark didn't work — why?** The author disallowed downloads, no no-logo variant exists for that video, or mandatory labelling applies. You get a normal save instead.

**I changed language/SIM and the feed is the same — why?** Those change client-side answers only. Your IP and the server-side account region are unchanged, and recommendations are server-driven.

**How do I add my own feature?** Runtime setting + `foxtok-settings.json` schema + diagnostic — see [Adding a feature](#adding-a-feature).

**How do I run my own update server?** Generate your own instance (`init`), arrange verifiable TLS, put your service address into the configuration before building the shell. Your server updates only installs built with your keys; there is no one-command local quick-start yet (see Level 3).

**I lost the `data/` folder. Now what?** Installed copies can no longer be updated — the release and signing keys are gone. Start a new instance and reinstall.

**It crashes on the emulator. Is that FoxTok?** Probably the known ARM64-translation native crash, which also happens on unmodified TikTok. Test on an ARM device or ARM emulator image.

## Contributing

Issues and pull requests are welcome — see [CONTRIBUTING.md](CONTRIBUTING.md). Before committing run `python tools/check-source.py` and review `git diff --cached`; it filters out binaries, generated settings and common secret formats. Never commit APKs, keys, `data/` or server addresses. Security reports: [SECURITY.md](SECURITY.md).

## Disclaimer

FoxTok is an independent, unofficial research project. It is not affiliated with, endorsed by, or sponsored by TikTok or ByteDance. TikTok is a trademark of its respective owner.

This repository contains only the FoxTok module source code, build tools and documentation. It does **not** contain or distribute the TikTok application, any modified APK, or any TikTok code, resources or assets. To build a patched package locally you must supply your own legally obtained copy of the target APK; what you do with it is your responsibility.

Modifying the TikTok client may violate TikTok's Terms of Service and may result in restrictions or a ban of your account. Use at your own risk. The authors provide no warranty and accept no liability, as stated in the [MIT License](LICENSE).

Third-party components (Gradle Wrapper, AndroidX, Xposed API, LSPatch and others) remain under their own licenses — see [third-party/README.md](third-party/README.md). In particular, LSPatch is GPL-3.0: if you distribute a combined package built with it, the GPL obligations for that package are yours to satisfy.

## License

The FoxTok source code in this repository is licensed under the [MIT License](LICENSE). Third-party components are licensed under their own terms; see [third-party/README.md](third-party/README.md) and [LICENSES/](LICENSES/). See also [NOTICE](NOTICE).
