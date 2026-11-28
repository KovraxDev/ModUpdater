# HANDOVER.md — overwritten at the end of every session

## Last session
- **Date:** 2026-11-28 (side session started from the 2026-11-27 session, then driven by James)
- **Context used:** ~170k
- **Did:**
  - **Odin wrong-MC bug:** the jar's own `fabric.mod.json` now decides MC fit. `core/mod/VersionRange` (Fabric predicates) + `FabricModMetadata.supportsMinecraft`; `Updater.apply(modsDir, minecraftVersion, …)` refuses wrong-MC jars; `JarProbe`/`CachingJarProbe` downloads MC-less GitHub picks to `cacheDir()/jars` and only offers them if they fit; new `CheckStatus.INCOMPATIBLE` ("Needs MC 26.3") offers any fitting version, even older.
  - **Modrinth-first:** `UpdateChecker` asks Modrinth first, GitHub only when Modrinth has nothing newer. `ModCheck.newestMinecraft` (any-MC hash batch) → row notes "Moved on to MC 26.3 — no 26.2 build" etc.
  - **No-fit prompt (James chose Keep + Link a source):** `core/identify/UserChoices` (`user-choices.json`, links + kept mods), `SourceLink.parse`, user links win in `ModIdentifier`; row buttons Keep / Undo keep / Link a source (inline box) / Unlink.
  - Real read-only `check 3` (Prism "26.2") confirmed the first two. Keep/Link **not clicked in the real app yet**.
- **Build state:** passing, pushed.

## Exact next step
Top of **Now**: `ConflictChecker` (duplicates, MC version, deps, breaks) in `core/` — reuse `VersionRange` for `depends`/`breaks` (`FabricModMetadata.depends` is mod id → ranges). Flow chart first in `docs/flows/`.

## Watch out for
- Ask James to try Keep and Link a source once in the real app (and Close Minecraft / Launch again, still untried).
- `ModListModel` is big (check + channels + update/rollback + game gate + choices). Split update/rollback/game into its own model before adding more.
- Channel choices are still memory-only — could move into `UserChoices`' file.
- Windows PowerShell 5.1: `git commit -m @'…'@` with quotes/parentheses breaks; use `git commit -F <scratchpad file>`.
- Bash heredocs through the rtk hook are unreliable; never `cat >` without input (it hangs).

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
