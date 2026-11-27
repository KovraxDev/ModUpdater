# PROGRESS.md — what's done and what isn't

Rules: tick `[x]` only when built **and** tested **and** committed. Keep **Now** to 1–3 items. Move, don't delete.

## Now
- [ ] `InstanceScanner`: Modrinth App, CurseForge App, MultiMC, ATLauncher (verify paths first)

## Next
- [ ] Modrinth source: hash lookup + latest version by MC version/loader/channel
- [ ] v0.1 core — see milestone below

## Done
- [x] `InstanceScanner`: vanilla + Prism, paths verified on a real install (`core/instance/`)
- [x] `ModReader`: read `fabric.mod.json` from a jar, compute SHA-1/SHA-512 (`core/mod/`)
- [x] GitHub Actions: build + test on push, windows-latest (`.github/workflows/build.yml`)
- [x] Set up Gradle multi-module project (`core`, `app`) with Kotlin, Compose Desktop, tests running

## Milestones

### v0.1 — Core (no UI, prints to console)
- [x] Gradle project
- [x] GitHub Actions build on push
- [x] `ModReader`: read `fabric.mod.json` from a jar, compute hashes
- [x] `InstanceScanner`: vanilla + Prism (verify paths first)
- [ ] `InstanceScanner`: Modrinth App, CurseForge App, MultiMC, ATLauncher
- [ ] Modrinth source: hash lookup + latest version by MC version/loader/channel
- [ ] GitHub source: latest release + correct jar asset, with caching
- [ ] `ModIdentifier` pipeline (metadata → known list → Modrinth → GitHub → Unknown)
- [ ] Known-mods list `known-mods.json` with first 10 Skyblock mods
- [ ] CLI command: scan an instance and print current vs latest

### v0.2 — App
- [ ] Theme (`Theme.kt`, palette, Inter font)
- [ ] Sidebar with instances
- [ ] Mod list rows (icon, versions, source badge, status)
- [ ] Stable/Beta toggle (global + per-mod)
- [ ] `BackupManager` + snapshots + keep-last-N
- [ ] Update all → download, verify hash, swap
- [ ] Summary screen + Roll back last update

### v0.3 — Safety
- [ ] `ConflictChecker` (duplicates, MC version, deps, breaks)
- [ ] Read installed Fabric loader version per launcher
- [ ] `LoaderAdvisor`: update loader / older compatible mod version / hold back
- [ ] Loader recommendation banner + per-launcher manual instructions
- [ ] Review sheet with changelogs before updating
- [ ] Unknown mods: "Link source" + "Suggest for the list"
- [ ] Manual "Add folder"

### v1.0 — Public release
- [ ] jpackage installer (.msi) + portable zip
- [ ] Self-update (installer + portable)
- [ ] CurseForge check-only
- [ ] README with screenshots, release on GitHub

### v1.x — Automatic loader updates (toggle, off by default)
- [ ] Prism / MultiMC: edit `mmc-pack.json`
- [ ] Modrinth App: edit profile loader version
- [ ] CurseForge App: edit `minecraftinstance.json`
- [ ] Vanilla: run official Fabric installer
- [ ] Back up instance file into the update snapshot; rollback restores it

### v2 — macOS + Linux
### v3 — Fabric mod (in-game button, staged updates applied on next launch)

## Blocked / open questions
- [ ] ~~Is MC 26.2 out?~~ Yes (Fabric loader 0.20.1 seen 2026-11-27). Which versions do the main Skyblock mods support?
- [ ] Lunar / Feather — can external mods be swapped? In or out of scope?
- [x] Project name + GitHub repo name → repo `KovraxDev/ModUpdater`, app name "Skyblock Mod Updater"
- [ ] CurseForge: apply for an API key or stay check-only?

## Backlog (ideas and bugs not being worked on)
- Install new mods from the known list (post-v1)
- Show disabled mods (`*.jar.disabled`, Prism/Modrinth App) in the list — `ModReader.readFolder` skips them for now
- Prism portable / Scoop installs aren't found by default — covered by manual "Add folder" for now
- Read nested jars (`META-INF/jars/`, jar-in-jar) for conflict checks in v0.3

## Session log
Newest at the top. One line each: date — what got done — context used.
- 2026-11-27 — First commit of planning files; Gradle multi-module setup (`core`, `app`), build + 1 test passing; GitHub Actions CI green; `ModReader` + hashing; `InstanceScanner` vanilla + Prism (15 tests) — ~85k
- 2026-11-27 — Planning: spec doc, BRAIN/PROGRESS/CLAUDE files, flow charts — n/a
