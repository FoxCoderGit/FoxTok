# FoxTok architecture

## Boundaries and versions

FoxTok is delivered as one installable APK containing the pinned TikTok core, embedded legacy Xposed bootstrap and Kotlin/Compose settings, with a JVM verification/rollback library and a Node.js/SQLite administration backend. No TikTok modification source was copied from another mod.

FoxTok 0.2.5 uses the universal TikTok 48.1.3 APK described in [core-48.1.3.json](core-48.1.3.json). The build verifies its package, version, original signing certificate and SHA-256. The old [core-lock.json](core-lock.json) remains available for 38.3.3 clients. The original bytes remain nested in the one-time rootless APK. The module verifies the original bytes off the main thread and never enables hooks on a different core.

`loader-lock.json` fixes JingMatrix/LSPatch 1.2 build 492 to a commit and asset hashes. This is an upstream **prerelease**. The v0.8 investigation hit a class initialization failure on Android 16; the newer fixed build was selected for direct integration testing. No unattended canary updates are allowed. Source and upstream license: https://github.com/JingMatrix/LSPatch (GPL-3.0).

The user's one-APK requirement supersedes the earlier manager-mode installation. LSPatch now embeds the bootstrap inside the outer APK with `useManager=false`. No separate manager, companion, root or Shizuku is required. The outer manifest registers the FoxTok launcher/settings, private provider and update job in an isolated `:foxtok` process. TikTok SDK initialization is suppressed only in that settings process. The original main process and original SplashActivity alias remain the TikTok entry. Module resources are loaded from the embedded APK without merging its resource IDs into TikTok's table.

Three independent version axes exist: TikTok core, executable runtime APK/versionCode, and rule package sequence. The embedded bootstrap supplies the stable engine API. Rule and executable manifests require the exact core hash and version. The bundled runtime 39 is 96,161 bytes. It contains the Java implementations and declarative settings schema for API 2. The settings process merges the schema with the verified capability list. New groups use their first supported settings as a description. It has no Kotlin/Compose dependency or separately installed Android component. The [release guide](UPDATE.ru.md) covers compact updates and changes that require a new full APK.

## Signed protocol

An envelope has exactly `keyId`, `payload` and `signature`. `payload` is canonical base64 of the original UTF-8 JSON bytes; `signature` is ASN.1 DER ECDSA P-256/SHA-256 over those bytes. JSON is not reserialized for verification. Public keys are compiled into the signed companion. The release private key remains on the build computer and is never uploaded to the backend.

The backend verifies signatures before import and again before publication. Clients independently verify signature, schema, kind, channel, expiry, sequence and exact compatibility. Unknown rule IDs and executable content are rejected. Rules can enable only the built-in `screen-awake` and `immersive` capabilities; user switches independently opt into their effects. They do not execute downloaded code. Executable releases are signed APK containers. After checking signed size/hash, package name, versionCode and the existing signing certificate, the bootstrap loads only the `dev.foxtok.runtime` namespace child-first through a dedicated classloader. The stable parent ABI and verifier are never overridden by the candidate. No code is resolved before verification. Executable updates activate on the next TikTok launch; no Android APK downgrade or root privilege is needed.

High-water marks are separate for rules/engine and Stable/Beta channels. A user-requested channel switch selects that channel's own cache and journal. Within a channel, a previously seen sequence cannot be replayed from the network. Local recovery may select a previously verified good package.

## Activation and recovery

The settings process writes complete signed packages atomically. The scoped TikTok main process reads them through a non-exported provider under the same app UID. That provider exposes no tokens or analytics identifiers. Other apps and the ADB shell are rejected. Initial signed rules/runtime are bundled for first startup. Applying pending updates restarts only the app's own TikTok main process when the user opens TikTok from FoxTok settings.

Rules and executable runtimes have separate pending-launch journals, persisted before activation. A foreground interval of 15 seconds confirms health. Two interrupted launches restore the last confirmed package. When a rule package is unavailable, the affected rules remain disabled. When an executable cannot be recovered, the bootstrap revalidates the signed factory APK from the matching channel. If the rejected ID is the factory release itself, its hooks remain disabled until a newer candidate is staged. Cached executable files are immutable/read-only and their signature, size, hash, version, certificate, issue time and compatibility are checked again before class loading. Interrupted trials can include force-stops, not only crashes. The network high-water mark is retained after rollback. Expiry limits first acceptance from the network. A previously accepted package remains usable offline. The global switch gives users a separate way to disable effects.

Window changes are foreground-scoped. The engine preserves pre-existing keep-awake flags and records which system bars were visible before hiding them. It restores only its own changes on pause. Original TikTok class names or account internals are not modified.

Only an unconfirmed candidate persists a pending trial across launches. A confirmed package remains confirmed on ordinary quick restarts; closing it twice does not discard it. The unit suite specifically covers this invariant.

## Backend and operations

Runtime dependencies are Node built-ins only: HTTPS, crypto and SQLite. Administrator passwords use scrypt with per-password salt. Sessions store token hashes, use HttpOnly/Secure/SameSite cookies, expire after eight hours, and require session CSRF tokens plus the configured Origin for mutations. The service limits request sizes and request rates. The panel uses a strict same-origin CSP and renders untrusted text with escaping.

Releases start as drafts. APKs cannot be published until their signed hash and size match uploaded bytes. Publication supports deterministic rollout cohorts; revocation stops future delivery. Revocation is not an instruction to execute a client downgrade. A replacement rule release uses a new signed sequence. Audit entries record actual release operations.

FoxTok lives under `/opt/foxtok` in its own Docker container, non-root, read-only application mount, dropped capabilities and bounded resources. Port 18090 does not replace existing server listeners. Node and certificate client images are pinned by repository digest in deployment evidence. Existing nginx routing and other app configurations are not edited.

Let's Encrypt issues an IP certificate via the existing port-80 webroot. FoxTok has its own isolated Certbot state and renewal timer. See https://letsencrypt.org/2026/03/11/shorter-certs-certbot for the IP/shortlived profile. Android release traffic uses normal system CA and hostname verification; package authenticity is independently pinned to release signing keys. Self-signed trust is reserved for the local bootstrap mode.

## Privacy

Updates work without telemetry. A first-run dialog proposes analytics, but no collection or transmission starts before explicit consent. Consent version 1 retains only random installation ID, deletion token, engine/core/rules/Android versions, channel and health state. Version 2 additionally permits foreground presence, last activity and cumulative daily usage; existing consent never expands automatically. There are no TikTok account IDs, viewing history, media, location, contacts or hardware IDs in FoxTok analytics.

Usage is accumulated in the settings process using monotonic time, UTC day buckets and ephemeral Binder tokens from foreground activities. Background and locked-screen intervals are excluded. Binder death ends host activity; heartbeats recover from missed lifecycle notifications. Concurrent windows do not add overlapping time twice. Only daily totals persist locally; the server merges totals with MAX so retries/offline delivery are idempotent. Online means a foreground heartbeat within 120 seconds, not a background update check. Day-based DAU/WAU/MAU combine reported activity and uploaded offline usage.

The service does not log request IPs or URLs. Unexpected errors retain only daily counts by generic exception type and fixed route group, for 30 days. The rollout seed is random and used only in memory for a deterministic cohort. Analytics records expire after 90 days. Revoking consent disables collection immediately, clears local usage, deletes the installation and all related consent/event/presence/usage rows, and retries deletion after an offline failure before allowing more telemetry. Release audit retention is 365 days.

## Verification limits

Emulator integration establishes that the single APK boots without manager/companion, native settings open, the module loads and the provider reports runtime state on Android 16. The same single APK was installed on the user's Android 16 phone; the user confirmed successful launch. This does not establish all OEM/account-dependent flows or long-duration battery behavior. Testing creates no account and does not bypass age verification.


## Executable isolation in 0.2.5

Only `android/runtime` compiles the feature implementations. The app carries their signed APK as an asset and exposes the stable interfaces in `android/engine`. Both the normal launch and recovery load the schema from the executable that passed verification. The factory copy has its own path. The settings provider never loads feature code. Preparing a future runtime does not alter the factory schema or compile future classes into the bootstrap.

A trial restart, a verified download and a successful local model test are separate events. A diagnostic result requires a fresh timestamp from the native process. It is not evidence of server acceptance. The emulator tests cover the embedded runtime plus independent signed updates on an isolated HTTPS service. See [0.2.5 verification](0.2.5-MATRIX.ru.md).
