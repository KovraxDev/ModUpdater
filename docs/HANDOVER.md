# HANDOVER.md — overwritten at the end of every session

## Last session
- **Date:** 2026-11-27
- **Context used:** ~95k
- **Did:**
  - `core/CoreHttp.kt`: one shared Ktor client (UserAgent, JSON, timeouts); tests use `CoreHttp.create(MockEngine)`.
  - `core/source/`: `UpdateSource` interface, shared `ModVersion`/`VersionFile` models, `SourceResult`/`SourceError`.
  - `ModrinthSource`: `identify` (SHA-1 → version), `latestByHash` (batched), `latest(project)` with client-side channel filter.
  - `GitHubSource` + `AssetPicker` (choose jar by MC version/loader from file names) + `ResponseCache` (memory/file, 30 min fresh, then ETag).
  - `core/identify/`: `ModIdentifier` (known list → Modrinth hash → GitHub link → user link → Unknown), `KnownMods`/`UserLinks` interfaces. Flow chart updated.
- **Build state:** passing (73 tests). Nothing tried against the live APIs yet (mock tests only).

## Exact next step
Start **known-mods.json** (top of Now in PROGRESS.md):
1. Research the first 10 Skyblock mods (e.g. Skyblocker, Firmament, SkyHanni, Skytils/successor, NEU-Fabric, Odin, etc.) — for each: `fabric.mod.json` id, GitHub `owner/repo`, Modrinth project id, CurseForge id, supported MC versions. This also answers the open question in PROGRESS → Blocked.
2. Put the file at repo root `known-mods.json` (fetched at launch per BRAIN decision) and add a loader in `core/identify/` that parses it into `KnownMods.of(...)` (lenient, errors as values). Test with a temp file + a bundled fallback copy in resources.

## Watch out for
- `AssetPicker` can mistake a mod version like `1.20.3` in a tag for an MC version — known list entries could later override jar matching.
- Modrinth `version_types` behaviour on `/version_files/update` not verified live (Backlog).
- GitHub download check must hash SHA-256 (`Hashing` only does SHA-1/512).
- Modrinth App may re-sync jars we swap (Backlog) — check before v0.2 "Update all".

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
