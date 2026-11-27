# HANDOVER.md — overwritten at the end of every session

## Last session
- **Date:** 2026-11-27
- **Context used:** ~150k (stopped before the next task on purpose)
- **Did:**
  - **Stable/Beta toggle:** core `check/ChannelChoice` (global default + per-mod overrides), one Modrinth hash batch per channel; header switch + per-row chip (`app/mods/ChannelControls.kt`).
  - **BackupManager** (`core/backup/`): snapshots of only the replaced jars in `<game>/mods-backup/<time>/` + `snapshot.json`, safe rollback, prune keep 3.
  - **Updater** (`core/update/`): download to `mods-backup/.download` → verify (hashes, size, same mod id) → snapshot → swap → prune. Download happens *before* the snapshot (flow chart updated). James tested "Update all" on a real instance: worked.
  - **Summary + Roll back** in the inline card (`app/mods/UpdatePanel.kt`); header "Roll back" finds the last snapshot even after restart.
  - **Running game** (James's request): `core/game/RunningGames` finds Minecraft per instance by command line (verified on a real Prism game, pid found + `prismlauncher.exe -l 26.2`). Card: "Close Minecraft" (taskkill without /F, wait 60 s) or close it yourself (2 s polling) → continues; "Launch again" for Prism/MultiMC. CLI `running`.
- **Build state:** passing (140 tests), pushed.

## Exact next step
Top of **Now** — James's request (2026-11-27), verbatim intent: *"default download Modrinth unless there isn't one, in which case check a GitHub version for the correct one, if not prompt the user; warn when a mod discontinued a certain version."*
1. Log in BRAIN: source order changes from GitHub → Modrinth to **Modrinth → GitHub (fallback) → prompt**. This also settles the GitHub rate-limit backlog item.
2. `core/check/UpdateChecker.checkOne`: try Modrinth (batch/project) first; only ask GitHub when Modrinth has no fitting version (or no Modrinth project). Keep the no-downgrade and "GitHub jar with no MC version is unverified" rules. Update `UpdateCheckerTest` (first test asserts GitHub first) and `docs/flows/update-check.md`.
3. "Prompt the user": when neither source fits → status stays `NO_COMPATIBLE_VERSION`; in the app make that row clickable/explain ("No build for 26.2 on Modrinth or GitHub — keep current / link a source"). Ask James what the prompt should offer if unclear.
4. "Discontinued" warning: when the project has newer versions for *other* MC versions but the newest fit for this MC version is old (or none), add a `ModCheck` flag/field (e.g. `discontinuedFor: String?` with the newest MC the mod supports) and show a warn-coloured note in the row. Needs the Modrinth project version list without the game-version filter (one extra call per affected mod — only for those).
5. Tests, offscreen renders, tick, commit.

## Watch out for
- **Close Minecraft / Launch again not tried on a real game yet** — ask James to try once (Prism instance).
- Modrinth App re-sync of swapped jars: James's test worked, but he didn't say whether he checked the Modrinth App afterwards — ask.
- `ModListModel` is getting big (check + channels + update/rollback + game gate). If the next task adds much to it, split the update/rollback/game part into its own model.
- Bash heredocs through the rtk hook break on some content (and ate a `$` this session): write edit scripts to the scratchpad with the Write tool and run them with `python <file>`.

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
