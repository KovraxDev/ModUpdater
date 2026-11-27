# HANDOVER.md — overwritten at the end of every session

## Last session
- **Date:** 2026-11-27
- **Context used:** ~125k
- **Did:**
  - First commit of the planning files, on top of the README commit already on GitHub (`KovraxDev/ModUpdater`).
  - Gradle multi-module project (`core`, `app`), version catalog, wrapper 9.9.3, JDK 21.
  - GitHub Actions build on `windows-latest` (`.github/workflows/build.yml`). Green.
  - `core/mod/`: `ModReader` (reads `fabric.mod.json`, lenient JSON) + `Hashing` (SHA-1/SHA-512).
  - `core/instance/`: `InstanceScanner` with Vanilla, Prism, Modrinth App (SQLite), CurseForge and ATLauncher scanners, plus MultiMC through a user-added folder. Vanilla and Prism checked on James's real install; the others checked against source code and docs.
- **Build state:** passing (34 tests, CI green).

## Exact next step
Start **Modrinth source** (top of Now in PROGRESS.md): create `core/src/main/kotlin/dev/kovrax/modupdater/core/source/` with an `UpdateSource` interface and a `ModrinthSource`. It needs:
- One shared Ktor `HttpClient` that sends `AppInfo.userAgent`.
- `POST /v2/version_files` to look up versions by SHA-1.
- `POST /v2/version_files/update` for the latest version by `loaders` + `game_versions`. The Stable/Beta channel maps to `version_type`.

Check the current Modrinth API docs before writing it. Test with `ktor-client-mock` (it's already in the test dependencies), with no real network calls in tests.

## Watch out for
- Modrinth App tracks the mod files in each instance by SHA-1 (`instance_files` table). Check whether it puts back jars we swap before building "Update all" (in the Backlog).
- `compose.material3` is deprecated (the build shows a warning). Small fix, in the Backlog.
- Open question still pending: which MC versions the main Skyblock mods support (needed for `known-mods.json`).

---
### Template (copy above the line each session)
```
## Last session
- Date:
- Context used:
- Did:
- Build state: passing / failing (why)

## Exact next step
<one concrete action, with file names>

## Watch out for
- <half-finished work, weird bugs, decisions pending>
```
