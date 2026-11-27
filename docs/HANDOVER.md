# HANDOVER.md — overwritten at the end of every session

## Last session
- **Date:** 2026-11-27
- **Context used:** ~130k
- **Did:**
  - **Theme** (`app/Theme.kt`): `Palette` (only place for hex), M3 dark scheme, `AppTheme.colors` (good/warn/bad/secondary), `Design.CardShape` + `Design.motion()`. Inter 4.1 static TTFs + OFL licence in `app/src/main/resources/font/`. Material 3 now via direct coordinate (1.9.0).
  - **Sidebar** (`app/instances/`): `InstancesModel` (scan on IO, keeps selection across Refresh, exceptions → Failed), grouped by launcher, non-Fabric greyed out.
  - **Mod list** (`app/mods/`): `ModListModel` (per-instance cache, Check again, Stable only), rows with jar icon, installed → latest, source badge, status; counts line in header.
  - **Core:** pipeline moved from CLI into `core/check/InstanceChecker` (+ `create()`); `AppPaths.cacheDir()`; `FabricModMetadata.icon` + `ModReader.readIcon`. CLI re-run on `skyblock fiyr`: 50 mods, 32 updates — works.
  - UI is checked by **offscreen renders** (`RenderPreviewTest` → `app/build/preview/*.png`), not by opening a window — James is often in-game; don't steal focus.
- **Build state:** passing (109 tests), pushed.

## Exact next step
Start **Stable/Beta toggle** (top of Now in PROGRESS.md):
1. `ModListModel`: hold a global `channel` (default Stable) + per-mod overrides (map modId → Channel); pass it to `check` instead of the hard-coded `Channel.STABLE`; cache key must include the channel.
2. Header: segmented Stable | Beta control next to "Check again"; per-mod override in the row (small menu or toggle) — keep it quiet visually.
3. Per-mod channel needs core support: `UpdateChecker.check` takes one channel today → add a per-mod channel lookup (e.g. `(ModFile) -> Channel`) with tests; persist choices later (settings store doesn't exist yet — log a decision).
4. Offscreen renders for both states, tests, tick, commit.

## Watch out for
- **GitHub rate limit** hit on the real 50-mod instance after a few checks today ("retry in 1457s"). Backlog proposes Modrinth-first for Modrinth-installed jars — changes the GitHub-first decision, so **ask James** before doing it. Do it before v0.2 ships.
- Rows don't show *why* a check failed (`ModRow.errors` unused) — Backlog.
- App reads GitHub token only from `GITHUB_TOKEN` env — no sign-in yet.
- Modrinth App may re-sync jars we swap — check before "Update all".
- Bash heredocs containing Kotlin sometimes fail through the rtk hook ("unexpected EOF") — use the Write tool for Kotlin files.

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
