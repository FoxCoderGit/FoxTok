# Contributing to FoxTok

Thanks for your interest. FoxTok is an experimental, rootless single-APK mod
pinned to one TikTok core (48.1.3). Please read the
[README](README.md) first — especially *Compatibility*, *Verification &
limitations* and the *Disclaimer* — before opening an issue or a pull request.

## Before you start

- **No TikTok APKs, keys or secrets in issues, pull requests or commits.**
  Do not attach original or patched APKs, keystores, `data/` contents,
  `service.json`, `trusted-keys.json`, server addresses or account data.
- **One core version.** Hooks are bound to the obfuscated names of TikTok
  48.1.3 and are signature-checked. A different TikTok version is a new
  porting effort, not a settings change; say so explicitly in your proposal.
- **Honest status.** If a feature was only checked on models, local files or
  an emulator without an account, say exactly that. Do not claim live-feed,
  account or physical-device verification you did not do.

## Reporting bugs

Include:

- FoxTok shell version and engine version (Settings → Updates);
- Android version, device or emulator, CPU architecture;
- the exact setting(s) involved and whether a TikTok process restart was done;
- what happened vs. what you expected, and whether it also happens with the
  global FoxTok switch off;
- logs only after removing account names, tokens, URLs with signatures and
  other personal data.

## Adding a feature

Features live in the signed engine, not in the shell:

1. Add the setting to the engine catalogue in
   `android/runtime/src/main/java/dev/foxtok/runtime/FeatureController.java`
   and to the declarative schema in
   `android/runtime/src/main/assets/foxtok-settings.json`.
2. Implement the hook defensively: resolve by signature, and make a missing
   or changed target method mark the setting *unsupported* instead of
   crashing the host app.
3. Add a local diagnostic next to the existing ones in `FeatureController`
   and, where possible, a JVM test under `android/runtime/src/test/`.
4. Document the feature and its verification level in the current matrix
   under `docs/` and in both READMEs.

## Checks before committing

Run the source check and review what you are about to commit:

```powershell
python tools/check-source.py
git diff --cached
```

The check rejects binaries, generated configuration and common secret
formats. It is a safety net, not a substitute for reading your own diff.

## License of contributions

By contributing, you agree that your contribution is licensed under the
[MIT License](LICENSE), the same license as the FoxTok source code.
Third-party components keep their own licenses; see
[third-party/README.md](third-party/README.md) and [NOTICE](NOTICE).
Do not copy code from other TikTok mods into this repository.
