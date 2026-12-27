# FoxTok documentation

Start with the [project README](../README.md)
([по-русски](../README.ru.md)). This folder holds the deeper notes, the
per-version verification matrices and the compatibility lock files.

## Current version: 0.2.11 (engine 48, API 2, TikTok core 48.1.3)

| Document | What it covers |
| --- | --- |
| [0.2.11-MATRIX.ru.md](0.2.11-MATRIX.ru.md) | Feature/verification matrix for the current version: what was checked, where, and what is still unconfirmed |
| [INSTALL.ru.md](INSTALL.ru.md) | Installing a locally built package, signature caveats, drafts warning |
| [UPDATE.ru.md](UPDATE.ru.md) | Signed updates: rules vs. engine packages, channels, rollback, release and revoke flow |
| [PRIVACY-NOTICE.ru.txt](PRIVACY-NOTICE.ru.txt) | What the optional, consent-based analytics collect and what they never collect |
| [CACHE-RECOVERY.md](CACHE-RECOVERY.md) | Safe-loader design: atomic repair of the LSPatch extraction cache |
| [core-48.1.3.json](core-48.1.3.json) | Pinned TikTok core: package, versionCode, SHA-256 and certificate fingerprints |
| [loader-lock.json](loader-lock.json) | Pinned LSPatch loader: upstream commit and SHA-256 of the external tool |

## History and research

| Document | What it covers |
| --- | --- |
| [PROGRESS.md](PROGRESS.md) | Development log across versions |
| [FEATURE-EXPANSION.ru.md](FEATURE-EXPANSION.ru.md) | Research notes and the studied projects; a scope study, **not** a feature list — check the current matrix for what actually shipped |
| [ARCHITECTURE.md](ARCHITECTURE.md) | Architecture notes written around 0.2.5; the module split still applies, version numbers and the old companion-app design are historical |
| [VERIFICATION.ru.md](VERIFICATION.ru.md) | Archived verification notes from the 0.1 era |
| Matrices `0.2.4` … `0.2.10` (`*.MATRIX.ru.md`) | Per-version verification history; only the newest matrix describes the current build |
| [core-lock.json](core-lock.json) | Legacy core lock (38.3.3) kept for old clients and publisher checks; the current build does not use it as its core |

## License

FoxTok source code is [MIT](../LICENSE). Third-party components keep their
own licenses — see [third-party/README.md](../third-party/README.md) and
[NOTICE](../NOTICE). No TikTok application, code or assets are included in
this repository.
