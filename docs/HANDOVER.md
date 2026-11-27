# HANDOVER.md — overwritten at the end of every session

## Last session
- **Date:** 2026-11-27
- **Context used:** ~150k
- **Did:**
  - `known-mods.json` at repo root: 10 Skyblock mods, mod ids read from real jars; `KnownModsList` loader (lenient, bad entries skipped as problems); copied into core resources by `processResources` as the offline fallback.
  - `core/check/UpdateChecker`: per mod GitHub → Modrinth, one batched Modrinth hash call, statuses UP_TO_DATE / UPDATE_AVAILABLE / NO_COMPATIBLE_VERSION / UNKNOWN / FAILED. Never offers downgrades; GitHub jars without an MC version only as last resort. Flow: `docs/flows/update-check.md`.
  - `Hashing` now computes SHA-256 too.
  - New `cli` module: `./gradlew :cli:run --args="instances"` and `--args="check <n|name> [--beta]"`. Ran it on James's real `skyblock fiyr` Modrinth App instance (50 mods) — that run found the downgrade and Odin bugs, both fixed.
  - **v0.1 milestone is complete.**
- **Build state:** passing (85 tests), pushed.

## Exact next step
Start **Theme** (top of Now in PROGRESS.md), the first v0.2 item:
1. `app/src/main/kotlin/dev/kovrax/modupdater/app/Theme.kt` — palette from BRAIN.md → Design (only place hex colours are allowed), 12 px card radius, 200 ms ease-out motion constants, Material 3 dark colour scheme mapped to it.
2. Bundle the Inter font (check its licence — OFL — and add it under `app/src/main/resources/font/`), set it as the typography.
3. Apply it in `Main.kt` with a placeholder screen; run `./gradlew :app:run` to see it.

## Watch out for
- GitHub costs one request per mod (60/hour unauthenticated); a big folder can hit the limit on first run. Backlog item proposes Modrinth-first for Modrinth-installed jars — that changes the GitHub-first decision, so ask James first.
- A wrong GitHub link shows "HTTP 404" in the CLI even when Modrinth answered (Backlog).
- CLI output shows `—`/`·` as `?` on Windows consoles (Backlog).
- `compose.material3` accessor is deprecated (Backlog) — good moment to switch while doing Theme.
- Modrinth App may re-sync jars we swap — check before v0.2 "Update all".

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
