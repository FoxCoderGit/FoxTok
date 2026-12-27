# Security Policy

FoxTok is an experimental project. The most security-sensitive parts are the
signed update mechanism (engine/rules envelopes, ECDSA P-256 verification,
rollback journal), the update server and its admin panel, and the local
build/signing tools.

## Reporting a vulnerability

Please do **not** open a public issue for a vulnerability in update signing,
package verification, the admin panel or the telemetry endpoints.

Instead, contact the maintainer privately through GitHub:
[FoxCoderGit](https://github.com/FoxCoderGit). If private vulnerability
reporting is enabled for this repository, prefer the
**Security → Report a vulnerability** form.

Include:

- the affected component and version (shell, engine, server or tools);
- a minimal reproduction that does not require anyone else's keys, server or
  account;
- the impact you believe it has (for example: unsigned package accepted,
  rollback bypassed, admin session forged).

Never send real private keys, admin passwords, server addresses of third
parties, or TikTok account data in a report. Test against your own instance
with your own keys.

## Scope notes

- Each FoxTok instance is built with its own release keys, Android keystore
  and update-server origin. Keys from one instance cannot sign updates for
  another instance; a report that only works with the reporter's own keys is
  not a vulnerability in someone else's installation.
- Modifying the TikTok client may violate TikTok's Terms of Service and may
  result in account restrictions. That risk is documented in the
  [README disclaimer](README.md#disclaimer) and is out of scope here.
- Third-party components (LSPatch, Xposed API, Gradle, AndroidX) keep their
  own licenses and security processes; see
  [third-party/README.md](third-party/README.md).
