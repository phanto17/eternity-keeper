# Code Signing Policy

Free code signing provided by [SignPath.io](https://signpath.io), certificate by [SignPath Foundation](https://signpath.org).

Signed Windows releases of **Eternity Keeper** carry an Authenticode signature displaying **SignPath Foundation** as the publisher.

## What gets signed

Only official Windows release binaries built from a `v*` release tag in `https://github.com/phanto17/eternity-keeper` are signed:

- `Eternity Keeper.exe` — the Launch4j application launcher
- `gamedata/extract_gamedata.exe` — the PyInstaller-frozen game-data reader built from `tools/gamedata/extract_gamedata.py`
- `EternityKeeper-<version>-win64-setup.exe` — the Inno Setup 6 installer

The following are never signed:

- Local developer builds
- Untagged branch or pull-request builds
- Debug builds
- Third-party or upstream binaries bundled with the release, including the Eclipse Temurin Java 8 runtime (`jre/`), JCEF/Chromium native libraries (`lib/native/win64/`), and upstream Python runtime or extension DLLs

## Build pipeline & provenance

Signed releases are built exclusively on GitHub-hosted Windows runners by the public [`.github/workflows/package.yml`](.github/workflows/package.yml) workflow when triggered by a `v*` tag whose version matches `pom.xml`:

1. Before signing, the workflow runs the Java test suite (`mvn test -Pwin64`), runs the frozen game-data reader self-test and verifies that proprietary FMOD libraries are absent, and validates the installer end-to-end with [`tools/release/test-installer.ps1`](tools/release/test-installer.ps1).
2. Unsigned artifacts are uploaded via `actions/upload-artifact` and submitted to SignPath through `signpath/github-action-submit-signing-request` so SignPath verifies build provenance directly against GitHub Actions.
3. Every production signing request requires explicit manual approval in SignPath before signed binaries are returned and attached to a draft GitHub Release alongside SHA-256 checksums.

## Team roles

- **Authors:** `@phanto17`
- **Reviewers:** `@phanto17` (reviews all pull requests before merging to `main`)
- **Approvers:** `@phanto17` (manually reviews and approves every production signing request)

This repository is maintained by a solo maintainer (`@phanto17`), who holds all three roles above and enforces multi-factor authentication (MFA) on both GitHub and SignPath. Any future maintainer granted repository write access or signing approval access must enable MFA on both platforms and be added to this policy before exercising those privileges.

## Privacy policy

Eternity Keeper is a fully offline desktop application:

- It makes no network connections, collects no telemetry, analytics, or crash reports, and transmits no save files, game files, or personal data to any server.
- It reads local *Pillars of Eternity* game files (read-only) to extract item and ability names, icons, and portraits.
- It reads and writes save files only in the user's configured saves folder, writing edits to a new save file and backing up existing files before replacing or deleting them.
- It stores local settings, logs, backups, and extracted game data under `%APPDATA%\Eternity Keeper`.

## Reporting security issues

If you suspect tampering, pipeline compromise, or any security issue with a release binary, please open an issue at [https://github.com/phanto17/eternity-keeper/issues](https://github.com/phanto17/eternity-keeper/issues) or report it privately via GitHub Security Advisories on `phanto17/eternity-keeper`.
