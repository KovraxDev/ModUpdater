# PROGRESS.md — what's done and what isn't

Rules: tick `[x]` only when built **and** tested **and** committed. Keep **Now** to 1–3 items. Move, don't delete.

## Now
- [ ] `LoaderAdvisor`: update loader / older compatible mod version / hold back (installed loader version is already read per launcher — check the milestone item "Read installed Fabric loader version" is really done first)

## Next

## Done
- [x] Conflicts shown + held back: `InstanceCheckResult.conflicts` → card at the top of the mod list (blocking red, warnings amber, wrong-MC left to rows); `Updater` checks the planned folder after verify (`UpdateConflicts.holdBack`) and holds back updates that add a blocking conflict (`UpdateStage.CONFLICT`, "held back: …" in the summary). Preview render checked; **not yet seen in the real app** (`core/conflict/`, `core/update/`, `app/mods/`)
- [x] `ConflictChecker` (`core/conflict/`): duplicates (id + `provides`), wrong MC, missing / wrong-version deps (incl. `fabricloader`), `breaks` (blocking), `conflicts` (warning); `ModReader` now reads `provides`, `conflicts` and jar-in-jar mods (nested, flattened); CLI `conflicts <n>`. Real run on 4 instances: only true hit = duplicate Dynamic FPS on MAIN (`cyemer-1.21.11.jar` is a renamed 4.3.5 next to 3.11.6)
- [x] No-fit prompt (James chose Keep + Link a source): row buttons Keep / Undo keep / Link a source (inline paste box, `SourceLink.parse`) / Unlink; choices saved in `user-choices.json` (`UserChoices`), user links win identification; also on Unknown and incompatible-without-fix rows. **Not yet clicked in the real app** (`core/identify/`, `app/mods/`)
- [x] Source order Modrinth → GitHub fallback (GitHub only when Modrinth has nothing newer) + "discontinued" note (`ModCheck.newestMinecraft`: "Moved on to MC 26.3 — no 26.2 build", "Newer builds are for MC 26.3 only"); no-fit rows explain why. Real `check 3` (26.2): all mods from Modrinth, Odin flagged moved on to 26.3 (`core/check/`, `core/source/ModrinthSource`, `app/mods/`, `cli/`)
- [x] Bug (James 2026-11-28): Update all put Odin 0.4.1 (26.3-only) on 26.2 → jar metadata decides MC fit: `VersionRange` + `supportsMinecraft`, `Updater` verify refuses wrong-MC jars, `JarProbe` checks MC-less GitHub picks, new `INCOMPATIBLE` status ("Needs MC 26.3") offering any fitting version. Real `check 3` (26.2): Odin no longer offered 0.4.1 (`core/mod/`, `core/check/`, `core/update/`, `app/mods/`, `cli/`)
- [x] Running game: detected per instance (real Prism game found), "Close Minecraft" (graceful) + auto-continue, "Launch again" for Prism/MultiMC; CLI `running` (`core/game/`, `app/mods/`). Close + relaunch **not yet tried on a real game**
- [x] Summary + Roll back last update: inline summary (old → new, failures), header/summary "Roll back" with confirm, last snapshot found per instance (`app/mods/UpdatePanel.kt`, `ModListModel`)
- [x] Update all: core `Updater` (download to `mods-backup/.download`, verify hash/size/mod id, snapshot, safe swap, prune) + inline confirm/progress/result card; **not yet run on a real instance** (`core/update/`, `app/mods/UpdatePanel.kt`)
- [x] `BackupManager`: snapshot touched jars to `mods-backup/<time>/` + manifest, record added jars, safe rollback, prune keep-last-3 (`core/backup/`)
- [x] Stable/Beta toggle: header switch + per-mod chip (Follow global / Always Stable / Always Beta); core `ChannelChoice`, one hash batch per channel (`core/check/`, `app/mods/ChannelControls.kt`)
- [x] Mod list rows: icon from jar, installed → latest, source badge, status; per-instance cache + Check again; pipeline moved to core `InstanceChecker` (CLI uses it too) (`app/mods/`, `core/check/`)
- [x] Sidebar: instances grouped by launcher, selection kept across Refresh, loading/empty/error states, non-Fabric greyed out (`app/instances/`)
- [x] Theme: `Theme.kt` (palette, M3 dark scheme, shapes, 200 ms ease-out), Inter 4.1 bundled, placeholder screen + offscreen render test (`app/`)
- [x] CLI `instances` / `check <n>` (`cli/`) + `UpdateChecker` (GitHub → Modrinth, batched, no downgrades) (`core/check/`); tried on a real Modrinth App instance
- [x] Known-mods list `known-mods.json` (10 Skyblock mods) + `KnownModsList` loader, bundled fallback (`core/identify/`)
- [x] `ModIdentifier` pipeline: known list → Modrinth hash (batched) → GitHub link → user link → Unknown (`core/identify/`)
- [x] GitHub source: latest release + correct jar asset, ETag + freshness cache (`core/source/`)
- [x] Modrinth source: hash lookup + latest version by MC version/loader/channel (`core/source/`)
- [x] `InstanceScanner`: Modrinth App (SQLite), CurseForge, ATLauncher auto-found; MultiMC via added folder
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
- [x] `InstanceScanner`: Modrinth App, CurseForge App, MultiMC, ATLauncher
- [x] Modrinth source: hash lookup + latest version by MC version/loader/channel
- [x] GitHub source: latest release + correct jar asset, with caching
- [x] `ModIdentifier` pipeline (metadata → known list → Modrinth → GitHub → Unknown)
- [x] Known-mods list `known-mods.json` with first 10 Skyblock mods
- [x] CLI command: scan an instance and print current vs latest

### v0.2 — App
- [x] Theme (`Theme.kt`, palette, Inter font)
- [x] Sidebar with instances
- [x] Mod list rows (icon, versions, source badge, status)
- [x] Stable/Beta toggle (global + per-mod)
- [x] `BackupManager` + snapshots + keep-last-N
- [x] Update all → download, verify hash, swap
- [x] Summary screen + Roll back last update

### v0.3 — Safety
- [x] `ConflictChecker` (duplicates, MC version, deps, breaks)
- [x] Show conflicts in the app + hold back in `Updater`
- [ ] Read installed Fabric loader version per launcher
- [ ] `LoaderAdvisor`: update loader / older compatible mod version / hold back
- [ ] Loader recommendation banner + per-launcher manual instructions
- [ ] Review sheet with changelogs before updating
- [ ] Unknown mods: ~~"Link source"~~ (done 2026-11-28) + "Suggest for the list"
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
- [ ] ~~Is MC 26.2 out?~~ Yes (Fabric loader 0.20.1 seen 2026-11-27). Which versions do the main Skyblock mods support? → checked 2026-11-27: all 10 on the list have 26.2 builds except Firmament (newest 26.1.2); SkyOcean, SkyBlock PV, SBO, Odin, Catharsis, SkyblockAddons already on 26.3.
- [ ] Lunar / Feather — can external mods be swapped? In or out of scope?
- [x] Project name + GitHub repo name → repo `KovraxDev/ModUpdater`, app name "Skyblock Mod Updater"
- [ ] CurseForge: apply for an API key or stay check-only?

## Backlog (ideas and bugs not being worked on)
- Running game: relaunch for ATLauncher (`--launch <instance>`?) — verify its CLI first
- Running game: macOS/Linux process listing (v2)
- Update: show download progress in bytes, not just mod count
- Backups: keep-last-N is fixed at 3 — make it a setting with the settings store
- Backups: v1.x loader updates must add the launcher's instance file to the same snapshot (manifest has no field for it yet; bump `schema`)
- Channels: persist global + per-mod choices (needs a settings store in app data)
- Channels: a channel change rechecks the whole instance — could recheck only the changed mod
- Mod list: "Check failed" / rate-limited rows don't show *why* — add a tooltip or detail with `ModRow.errors`
- Mod list: GitHub rate limit already hit on James's 50-mod instance after a few checks ("retry in 1457s") — the Modrinth-first backlog item matters before v0.2 ships
- App: GitHub token sign-in — app reads `GITHUB_TOKEN` env only for now
- Sidebar: "N folders couldn't be read" has no detail view yet — show paths + reasons on click
- Sidebar: use real icons (refresh, launcher logos) — no icon library yet; text button for now
- Check: a wrong GitHub link (404) shows as an error even when Modrinth answered — hide errors from sources that were skipped past
- ~~Check: GitHub calls one per mod~~ → settled by Modrinth-first (2026-11-28)
- CLI: console shows `—`/`·` as `?` on Windows code pages — set UTF-8 output or use ASCII
- Known list could drop `github` for Odin (jar name has no MC version) — checker already prefers Modrinth there
- Known list: fetch `known-mods.json` from the repo at launch (cache + fall back to `KnownModsList.bundled()`)
- Known list: add CurseForge ids (Modrinth API doesn't give them; CurseForge API needs a key)
- Known list: maybe add Modern Warp Menu, PackCore, Hypixel Mod API, more mods
- SkyHanni: GitHub has 9.5.0 but Modrinth's newest *release* is 9.0.0 — check how they mark versions there
- ~~User links: save/load store~~ → `UserChoices` (2026-11-28); channel choices could move into the same file
- GitHub: only the newest 30 releases are checked — page further if a mod spams releases for other MC versions
- GitHub: download verify must check SHA-256 against the asset `digest` (`Hashing` now computes SHA-256)
- Modrinth: chunk very large hash batches (no documented limit; fine for normal mods folders)
- Modrinth: check `version_types` filtering against a live response once (docs don't spell out semantics)
- Install new mods from the known list (post-v1)
- Incompatible: GitHub picks *with* an MC version in the name aren't probed at check time (only refused at verify) — could probe all GitHub picks if names turn out to lie often
- Incompatible: `INCOMPATIBLE` row with no fix could offer "Roll back" / "Disable jar" inline
- Updater could reuse the `JarProbe` cache instead of downloading the same jar again
- Show disabled mods (`*.jar.disabled`, Prism/Modrinth App) in the list — `ModReader.readFolder` skips them for now
- Prism portable / Scoop installs aren't found by default — covered by manual "Add folder" for now
- CurseForge custom modding folder (moved in app settings) isn't read — only the default path. Find where the app stores it
- MultiMC has no default location — needs "Add folder" (v0.3) to be usable
- Modrinth App: check whether it re-syncs/overwrites jars we swap (it tracks `instance_files` by SHA-1) before v0.2 "Update all"
- ~~Read nested jars for conflict checks~~ → done 2026-11-28 (`NestedMod`)
- Conflicts: `recommends`/`suggests` ignored — could show as hints
- Conflicts: James's MAIN instance has two Dynamic FPS jars (`cyemer-1.21.11.jar` = 4.3.5, plus 3.11.6) — tell James

## Session log
Newest at the top. One line each: date — what got done — context used.
- 2026-11-28 — Conflicts card in the mod list + Updater holds back updates that add blocking conflicts — ~95k
- 2026-11-28 — `ConflictChecker` + nested-jar/provides reading + CLI `conflicts`; real run on 4 instances, mixinextras false alarm fixed — ~45k
- 2026-11-28 — Side session: no-fit prompt (Keep / Link a source), `UserChoices` store, user links win identification — ~165k
- 2026-11-28 — Side session: Modrinth-first source order + newest-MC "discontinued" note; live-verified on 26.2 — ~120k
- 2026-11-28 — Side session: Odin wrong-MC bug fixed (VersionRange, verify check, JarProbe, INCOMPATIBLE status); real check on 26.2 confirms — ~75k
- 2026-11-27 — Stable/Beta toggle, BackupManager, Updater + Update all (James tested: works), summary + Roll back, running-game detect/close/relaunch (real Prism game detected); queued Modrinth-first + discontinued warning; 140 tests — ~150k
- 2026-11-27 — v0.2 start: Theme (palette, Inter 4.1, offscreen render tests), instance Sidebar, mod list rows; read→identify→check moved to core `InstanceChecker`; 109 tests — ~130k
- 2026-11-27 — CLI + `UpdateChecker`; real run on `skyblock fiyr` found + fixed GitHub downgrades and Odin's MC-less jar; SHA-256 hashing; 85 tests — ~150k
- 2026-11-27 — `known-mods.json` (10 mods, ids read from real jars) + `KnownModsList` loader, bundled via processResources; 78 tests — ~90k
- 2026-11-27 — Modrinth source (hash lookup, latest by channel), GitHub source (jar picking, ETag + freshness cache), `ModIdentifier` pipeline; 73 tests — ~95k
- 2026-11-27 — First commit of planning files; Gradle multi-module setup (`core`, `app`), build + 1 test passing; GitHub Actions CI green; `ModReader` + hashing; `InstanceScanner` for all 6 launchers (34 tests total) — ~125k
- 2026-11-27 — Planning: spec doc, BRAIN/PROGRESS/CLAUDE files, flow charts — n/a
