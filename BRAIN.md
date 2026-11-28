# BRAIN.md — the project's long-term memory

Everything a fresh session needs to understand this project without asking. Keep it current; keep it tight. Full spec: **Skyblock Mod Updater — App Spec** (Claude Doc) → https://claude.ai/artifact/63hrTZSXUa4JLjg1yQWPaG

## What it is
A free, open-source Windows app that finds every mod in a player's Minecraft instances and updates them with one button. Built for the Hypixel Skyblock community, works for any Fabric mod. Runs while the game is closed (no locked jars).

**v1 non-goals:** installing new mods, macOS/Linux, running inside Minecraft.

## Target
- Minecraft 1.21+ / 26.x, Fabric loader. Aim for 26.2 when it's out.
- Windows first → macOS/Linux in v2 → Fabric mod in v3.

## Architecture
```
core/   pure Kotlin, no UI — detection, identification, sources, conflicts, backups
app/    Compose Desktop UI, depends on core
cli/    dev/debug command line (`instances`, `check`), depends on core
mod/    (v3) Fabric mod, depends on core
```
Rule: **all logic lives in `core`**. `app` only displays and calls core. This is what makes the mod cheap later.

Core components:
| Component | Job |
|---|---|
| `InstanceScanner` | Finds launcher instances + their `mods` folders, MC version, loader |
| `ModReader` | Reads `fabric.mod.json` from each jar, computes SHA-1/SHA-512 |
| `ModIdentifier` | metadata → known list → Modrinth hash → GitHub link → Unknown |
| `UpdateSource` (GitHub / Modrinth / CurseForge) | Latest version for an MC version + channel |
| `UpdateChecker` | Current vs latest per mod, Modrinth → GitHub, no downgrades, jar metadata decides MC fit (`docs/flows/update-check.md`) |
| `ConflictChecker` | Duplicates, wrong MC version, missing deps, `breaks` |
| `LoaderAdvisor` | Fabric loader mismatches: update loader vs older mod version vs hold back |
| `BackupManager` | Snapshots to `mods-backup/<timestamp>/`, rollback, keep last N |
| `Updater` | Runs the flow in `docs/flows/update-flow.md` |

## Stack
Kotlin (JVM) · Compose Multiplatform Desktop · Ktor client · kotlinx.serialization · kotlinx.coroutines · JUnit 5 + kotlin.test · Gradle (Kotlin DSL) · jpackage via Compose Gradle plugin · GitHub Actions for builds.

## Decision log
Newest at the bottom. Format: `YYYY-MM-DD — decision — why`.
- 2026-11-27 — Desktop app before mod — no jar locking, no MC-version dependency, simpler to ship.
- 2026-11-27 — Kotlin + Compose Desktop — same language as the future Fabric mod, so `core` is reused.
- 2026-11-27 — Source order GitHub → Modrinth → CurseForge — James's preference; Modrinth API is the most reliable fallback.
- 2026-11-27 — CurseForge is check-only in v1 — its API key can't be hidden in a public app.
- 2026-11-27 — Backups outside `mods/`, keep last 3 snapshots — the game would load jars left inside `mods/`.
- 2026-11-27 — Known-mods list is a JSON file in the repo, fetched at launch — new mods without an app release.
- 2026-11-27 — Distribution: GitHub Releases, installer (.msi) + portable (.zip), self-update.
- 2026-11-27 — Fabric loader mismatches: recommend in v1 (update loader → else older compatible mod version → else hold back); automatic loader updates in a later build, off by default, instance file backed up into the same snapshot.
- 2026-11-27 — Repo `github.com/KovraxDev/ModUpdater`, package `dev.kovrax.modupdater.{core,app}` — matches the GitHub owner.
- 2026-11-27 — Versions in `gradle/libs.versions.toml` (Gradle 9.9.3, Kotlin 2.4.21, Compose MP 1.12.2, Ktor 3.6.2 CIO, JUnit 6.1.3), JDK 21 toolchain — latest stables; one place to bump.
- 2026-11-27 — CI runs on `windows-latest` (push to main, PRs, manual) — Windows is the v1 target and Compose's `currentOs` follows the runner.
- 2026-11-27 — `fabric.mod.json` parsed by hand from `JsonElement` (lenient: comments, trailing commas, BOM), not a `@Serializable` class — real mods mix string/array/object shapes for `authors` and `depends`.
- 2026-11-27 — `ModReader` returns `ModReadResult` (Success / NotFabricMod / Failed) per jar — one broken jar must not stop a scan.
- 2026-11-27 — One `LauncherScanner` per launcher, combined by `InstanceScanner`; scanners take their root path (tests use temp dirs) and return `ScanResult(instances, problems)`.
- 2026-11-27 — Vanilla: one instance per game folder, not per profile — profiles share `.minecraft/mods`; version from the most recently used Fabric/Quilt profile there.
- 2026-11-27 — Added `org.xerial:sqlite-jdbc` (~12 MB, all-platform natives) — Modrinth App keeps instance metadata only in SQLite `app.db`. We read a temp copy of the DB, never the app's own file.
- 2026-11-27 — MultiMC isn't auto-scanned (portable, no default folder); `InstanceScanner.multiMc(root)` reuses `PrismScanner` for a user-added folder.
- 2026-11-27 — App identity (name, version, User-Agent) lives in `core/AppInfo.kt` — shared by app and future mod.
- 2026-11-27 — One HTTP setup in `core/CoreHttp.kt` (UserAgent, JSON, timeouts); sources take an `HttpClient` so tests pass `CoreHttp.create(MockEngine)` — one place for headers, no real network in tests.
- 2026-11-27 — Sources return `SourceResult` (Ok / Err with `SourceError`: Network, RateLimited, Http, BadResponse, Unsupported) and a shared `ModVersion` model — same shape for GitHub/Modrinth/CurseForge.
- 2026-11-27 — Channels: Stable = `release`, Beta = `release`+`beta`; alphas never offered — alphas are often broken dev builds.
- 2026-11-27 — Modrinth: hash calls are batched (one request per folder); Quilt instances query `quilt`+`fabric`; project list endpoint can't filter by type, so we filter client-side.
- 2026-11-27 — GitHub: list endpoint (newest 30 releases), not `/releases/latest` — `latest` skips pre-releases, which the Beta channel needs.
- 2026-11-27 — GitHub cache: `ResponseCache` (memory or one JSON file per URL); answers < 30 min old reused with no request, older ones revalidated by ETag — an unauthenticated 304 still costs one of the 60/hour.
- 2026-11-27 — GitHub jar picked by file name (`AssetPicker`): skip `-sources`/`-dev`/`-javadoc` and other loaders; exact MC version > `1.21.x` > `1.21` > no version; tag/title used when file names have none.
- 2026-11-27 — `VersionFile.sha256` added — GitHub asset `digest` is `sha256:<hex>`; download check will hash SHA-256 for GitHub files.
- 2026-11-27 — `ModIdentifier` hashes *every* jar in one Modrinth call before the steps (known mods too) — one request per folder, and the hash match gives the exact installed version.
- 2026-11-27 — Identification keeps every source it found (`ModSources` github/modrinth/curseforge), plus `IdentifiedBy` for the step that hit — the updater applies the GitHub → Modrinth → CurseForge order later.
- 2026-11-27 — GitHub link step reads `contact.sources`, then `homepage`, then `issues` — many mods only set one of them.
- 2026-11-27 — `known-mods.json` format: `{schema, mods:[{modId, name, github, modrinth, curseforge}]}`; `modrinth` is the project **id** (slugs change); `github` only set when that repo's Releases carry the jar. Loaded by `KnownModsList` (lenient, bad entries skipped as problems, newer schema = Failed).
- 2026-11-27 — Repo-root `known-mods.json` is copied into core's resources by `processResources` — one file, bundled as the offline fallback.
- 2026-11-27 — CLI is its own `cli` module (Gradle `application`, `./gradlew :cli:run --args="check 1"`), not a mode of `app` — no Compose on the classpath, same core calls the UI will make.
- 2026-11-27 — `UpdateChecker` never offers a downgrade: a source's newest fit that's older than the installed jar is skipped and the next source tried — GitHub's newest 26.1 build was older than Modrinth's (Skyblocker, Dynamic FPS on a real instance).
- 2026-11-27 — A GitHub jar with no MC version in its name/tag is only used when Modrinth has nothing — Odin ships `Odin-0.4.1.jar` for 26.3 only; it was offered for 26.1.2.
- 2026-11-27 — "Same version" = any positive match (hash, version id, file name, version string); a hash mismatch alone isn't "different" — GitHub and Modrinth builds of one release can differ byte-for-byte.
- 2026-11-27 — `Hashing` computes SHA-256 too (`FileHashes.sha256`) — GitHub only gives SHA-256 digests.
- 2026-11-27 — `cli` adds `slf4j-nop` at runtime — Ktor logs via SLF4J and printed a "no provider" warning.
- 2026-11-27 — Known list and user links are `fun interface`s (`KnownMods`, `UserLinks`) — loading/saving comes in later tasks; tests use plain maps.
- 2026-11-27 — Material 3 via direct coordinate `org.jetbrains.compose.material3:material3` 1.9.0 in the version catalog — the `compose.material3` accessor is deprecated.
- 2026-11-27 — Inter 4.1 (OFL, `rsms/inter` release) bundled as 4 static TTFs (Regular/Medium/SemiBold/Bold) in `app/src/main/resources/font/` with its licence; loaded from bytes, falls back to the system font if missing — variable font not used, static weights are simpler in Compose.
- 2026-11-27 — Theme: `Palette` (only hex colours), M3 dark scheme mapped onto it, extra `AppTheme.colors` (good/warn/bad/secondary text), `Design.CardShape` + `Design.motion()` (200 ms ease-out).
- 2026-11-27 — UI is checked by rendering offscreen (`ImageComposeScene` test → `app/build/preview/*.png`), not by opening a window — James may be in-game; no focus stealing.
- 2026-11-27 — `AppInfo.DISPLAY_NAME` ("Skyblock Mod Updater") for UI; `NAME` stays the User-Agent token.
- 2026-11-27 — App state lives in plain classes holding Compose `mutableStateOf` (e.g. `InstancesModel`), scan runs on an injectable IO dispatcher — testable with `runTest`, no window; composables take state + callbacks only.
- 2026-11-27 — Sidebar lists every instance found; only Fabric/Quilt (and unknown loader) are selectable as supported — others shown greyed out with "not supported", so users see why a pack is missing.
- 2026-11-27 — Read → identify → check pipeline lives in core `InstanceChecker` (`create()` wires the bundled known list, Modrinth, GitHub with file cache under `AppPaths.cacheDir()`); CLI and app both call it — it was in the CLI's `main`, which broke "all logic in core".
- 2026-11-27 — `FabricModMetadata.icon` (string or size map; map → smallest ≥ 64 px, else largest) + `ModReader.readIcon` (≤ 1 MB, null on any problem); app decodes with Skia and caches per jar+path.
- 2026-11-27 — Mod list: rows sorted update → failed → no fit → unknown → up to date, then name; badge = source of the latest version, else first known source (GitHub → Modrinth → CurseForge), else "No source". Status colours: update = accent, up to date = good, no fit = warn, failed = bad, unknown = secondary.
- 2026-11-27 — Check results cached per instance (by game folder) for the app session; failures aren't cached; "Check again" forces a new check. Channel fixed to Stable until the toggle task.
- 2026-11-27 — Backups: `core/backup/BackupManager` copies only the jars an update replaces into `<game>/mods-backup/<yyyy-MM-dd_HH-mm-ss>/` (local time, `-2` on clash) with `snapshot.json` (originals + SHA-1, `added` jars the updater records after each swap, `rolledBackAt`). Not whole-folder copies — 50 mods × 3 snapshots would be hundreds of MB. Rollback refuses if any backup is damaged; removes added jars only while their hash matches; never overwrites a different same-named file (reports it instead); marks done only when nothing was skipped. Prune keeps newest 3 and only touches folders with a valid manifest.
- 2026-11-27 — `core/update/Updater` order: download + verify **before** the snapshot (flow chart changed from backup-first) — an offline or all-bad run then leaves `mods/` and `mods-backup/` untouched. Downloads go to `mods-backup/.download/` (same drive as `mods/`, so the move in is atomic), 4 in parallel, 256 MB cap. Verify = published hashes (SHA-512, SHA-1, SHA-256; unpublished skipped) + size + the jar reads as a Fabric mod with the *same mod id* — the id check covers GitHub assets with no digest. Swap = move new in, then delete old; if the old can't be deleted the new one is taken out again. Same file name → atomic replace. Unsafe names (`/`, `..`, not `.jar`) and name clashes refused before downloading.
- 2026-11-27 — "Update all" confirm/progress/result is an inline card above the list (`app/mods/UpdatePanel.kt`), not a dialog window — no pop-up over the game. While a run is going, instance switching, channel changes and rechecks are blocked; afterwards that instance's cache is dropped and it's checked again. The full Review sheet (changelogs) stays v0.3.
- 2026-11-27 — Summary + rollback live in the same inline card (`UpdatePanel`): update summary lists each mod old → new plus failures, with "Roll back"; header "Roll back" shows whenever `BackupManager.latest()` finds an un-rolled-back snapshot for the instance (so it works after an app restart). Both rollback entry points go through a confirm. `UpdateRun.busy` (update or rollback running) blocks instance switching, channel changes and rechecks.
- 2026-11-27 — Running game (James's request): `core/game/RunningGames` matches Java command lines against the instance folder (`--gameDir`, or Prism/MultiMC's `<instance>/natives` in `-Djava.library.path`), path-boundary aware so `26.2` ≠ `26.2-test`. Process list via PowerShell CIM with `-EncodedCommand` (Java's `ProcessHandle` has no args on Windows). Before any update/rollback the app checks; if running: card with "Close Minecraft" = `taskkill /PID` **without** `/F` (window close, game saves) + wait 60 s; never a force kill. Polls every 2 s so closing it yourself also continues. "Launch again" only for Prism/MultiMC (`<launcher>.exe -l <instance folder>`, exe found from `jars/NewLaunch.jar` on the game's classpath); others say "start it again". CLI `running` lists running instances.
- 2026-11-27 — Channels: `core/check/ChannelChoice` (global default + overrides by Fabric mod id); `UpdateChecker`/`InstanceChecker` take it (single-`Channel` overloads kept for the CLI); one Modrinth hash batch per channel in use; `ModCheck.channel` records what each mod used. Overrides are global across instances and survive a default change ("Always Stable"). In memory for the app session only — no settings store yet. App cache key = game folder + choice; a channel change on the shown instance keeps the old rows with a thin progress bar (`Loaded.refreshing`).
- 2026-11-28 — **A jar's own `fabric.mod.json` is the source of truth for its MC version; file names and tags can't be trusted** — Update all installed `Odin-0.4.1.jar` (`depends.minecraft` `>=26.3- <26.4-`) on 26.2 and the game crashed. `core/mod/VersionRange` implements Fabric predicates (space = AND, array = OR, `>= <= > < = ~ ^`, `x`/`*`, trailing `-` = lowest pre-release); `FabricModMetadata.supportsMinecraft(mc)` (null = no dependency / unparseable, treated as "allowed").
- 2026-11-28 — Check stage: a GitHub pick with no MC version in name/tag is downloaded by `JarProbe` (`CachingJarProbe`: `AppPaths.cacheDir()/jars/<sha256(url)>.jar`, 64 MB per jar, 256 MB LRU cap) and only offered when its metadata fits (same mod id too). Replaces the "only when Modrinth has nothing" trust rule — it's still tried last. Probe skipped when the pick is the installed version or older (no download needed). `UpdateChecker(probe = null)` keeps the old trust behaviour for tests.
- 2026-11-28 — New `CheckStatus.INCOMPATIBLE`: installed jar's `depends.minecraft` excludes the instance ("Needs MC 26.3", bad colour, sorted first). Any fitting version is offered as `latest` **even if older** — no-downgrade must not block fixing a broken jar; `planUpdates` includes it. Unknown mods can be INCOMPATIBLE too.
- 2026-11-28 — `Updater.apply(modsDir, minecraftVersion, updates)`: verify refuses a downloaded jar whose range excludes the instance ("built for Minecraft 26.3, not 26.2") — last line of defence for picks whose name lied.
- 2026-11-28 — **Source order changed: Modrinth → GitHub (fallback)**, replacing GitHub → Modrinth (James 2026-11-27). GitHub is only asked when Modrinth has nothing newer that fits (nothing, error, or older than installed); Modrinth wins even when GitHub has a newer release. Cuts GitHub calls to the few Modrinth-less mods (60/hour limit). On James's 26.2 instance every identified mod now resolves from Modrinth.
- 2026-11-28 — "Discontinued" warning = `ModCheck.newestMinecraft`: the newest Modrinth build for this loader + channel on **any** MC version (`version_files/update` without `game_versions` — verified live it's accepted; one batch per channel; a project-list call only for no-fit mods not matched by hash). Set when that build doesn't support this MC. Up-to-date rows only when it's ≥ 14 days newer than the fitting build **and** for a newer MC — mods releasing 26.2 + 26.3 together, and backports (ImmediatelyFast 1.21.1), aren't flagged. App note in the row; CLI "(newest build: MC x)".
- 2026-11-28 — "Prompt the user when neither fits" = row buttons **Keep** and **Link a source** (James chose these; no "disable jar"). Keep = `UserChoices.keep(modId, installed version, MC)`: grey "Kept" row sorted with up to date, "N kept" in the counts line, no recheck; stops applying once another version is installed or on another MC. Link = paste a Modrinth (`modrinth.com/mod/<slug|id>`) or GitHub (`github.com/owner/repo`) link (`SourceLink.parse`), saved by mod id for every instance, all cached instances rechecked. Incompatible-without-fix and Unknown rows get Link only.
- 2026-11-28 — `UserChoices` (core/identify) is the first settings file: `%LOCALAPPDATA%/SkyblockModUpdater/user-choices.json` `{schema, links:{modId:{github,modrinth}}, kept:[{modId,version,minecraft}]}`, written atomically on every change; a broken/newer file is reported and ignored, never fatal. Implements `UserLinks`; the app passes the same object to `InstanceChecker.create(userLinks = …)` and `ModListModel`.
- 2026-11-28 — User links now **win** in `ModIdentifier` (were only a last step for Unknown mods): user fields replace the steps', gaps filled from them; the Modrinth hash match is kept only for the same project. A Modrinth slug from a link is used as-is (the API takes slugs; slug changes would break it — fine for hand links).
- 2026-11-28 — `core/conflict/ConflictChecker` is pure (`check(mods, minecraft, fabricLoader)` → `List<Conflict>`), flow in `docs/flows/conflict-check.md`. Blocking: duplicate top-level id/`provides`, wrong MC, missing dep, wrong dep version, `breaks`. Warning: `conflicts`. Anything `VersionRange` can't decide is never reported (no false alarms); null MC / loader skips those ids; Quilt passes loader null.
- 2026-11-28 — `ModReader` reads jar-in-jar (`jars[].file`, up to 4 levels, 64 MB cap, in memory via `ZipInputStream`) into `FabricModMetadata.nested` (id, version, provides) — Fabric API and most mods bundle their deps, so without it nearly every mod looked like it had missing deps. Nested copies satisfy deps but are never duplicates (Fabric picks one itself). A broken nested jar never fails the outer one.
- 2026-11-28 — `mixinextras` and `java` are never checked: Fabric Loader 0.15+ bundles MixinExtras as a built-in mod whose version we can't read (Lithium on FO showed a false "needs ≥0.5.5, found 0.5.4").
- 2026-11-28 — Update hold-back (`core/conflict/UpdateConflicts.holdBack`): after verify, check installed-minus-replaced-plus-new; only **new** blocking conflicts count (compared by kind + files mapped back to the jars they replace + dependency/other id, versions ignored — a still-wrong dep isn't new). Blame = the update whose new jar is in the conflict, or whose old/new mod id/provides/nested ids is what the conflict is about; can't tell → hold back all remaining. Repeats until stable, so a dep update in the same run can rescue a mod that needs it. Held back = `Failed(UpdateStage.CONFLICT, "held back: …")`, never swapped. Mod list shows existing conflicts in a card above the rows (not a blocker on Update all).
- 2026-11-28 — `Updater.apply(..., fabricLoader, onProgress)`: `fabricLoader` sits before `onProgress` so trailing-lambda calls keep working. `Instance.fabricLoaderVersion` = loader version only for Fabric (Quilt → null).

## Conventions
- Commits: `type: summary` — `feat`, `fix`, `refactor`, `test`, `docs`, `chore`, `session`.
- Every core class gets unit tests; anything touching files is tested in a temp dir.
- Network calls go through one `HttpClient` with a proper User-Agent: `SkyblockModUpdater/<version> (github.com/KovraxDev/ModUpdater)` — use `AppInfo.userAgent`.
- Errors are values (`Result`/sealed classes) in core, never swallowed. The UI decides how to show them.
- No hex colours in UI code outside `Theme.kt`.

## Design
Apple-inspired, dark blue. Inter font, 12 px card radius, 200 ms ease-out.
| Role | Colour |
|---|---|
| Background | `#0B1426` |
| Surface | `#14223D` |
| Accent | `#3D7BFF` |
| Text / secondary | `#F2F5FA` / `#9AA8C2` |
| Good / warn / bad | `#34C77B` / `#F5B544` / `#FF5C5C` |

## Gotchas
- `compose.desktop.currentOs` doesn't pull Material 3 — add `libs.compose.material3` explicitly.
- Compose `Text` outside a `Surface` renders black — put screens inside `Surface(color = background)` so content colour is set.
- Build prints a Gradle-11 deprecation (`Configuration.setVisible`) — it's from the Kotlin/Compose plugins, not our scripts. Ignore until they update.
- GitHub API: ~60 requests/hour unauthenticated → cache responses, batch checks, optional sign-in.
- GitHub releases often have several jars → match MC version in the filename, skip `-sources`/`-dev`.
- Prism instances may use `minecraft/` or `.minecraft/` — Prism uses `.minecraft/` if it exists, else `minecraft/`. We do the same.
- **Verified paths (2026-11-27, real install):** vanilla + MS Store launcher → `%APPDATA%/.minecraft`, `launcher_profiles.json` (`lastVersionId`, `gameDir`, `lastUsed`), `versions/<id>/<id>.json` (`inheritsFrom`, lib `net.fabricmc:fabric-loader:<v>`). Prism → `%APPDATA%/PrismLauncher/instances/<dir>/` with `instance.cfg` (`name=`), `mmc-pack.json` (uids `net.minecraft`, `net.fabricmc.fabric-loader`); `InstanceDir` in `prismlauncher.cfg` can move the instances folder.
- **Verified from source (2026-11-27, not on a real install):** Modrinth App → `%APPDATA%/ModrinthApp` (or `THESEUS_CONFIG_DIR`), `app.db`: new `instances`(path,name,applied_content_set_id) + `instance_content_sets`(game_version, loader, loader_version), legacy `profiles`(path,name,game_version,mod_loader,mod_loader_version); `settings.custom_dir` moves `profiles/`; instance = `profiles/<path>/`. ATLauncher → installer dir `%APPDATA%/ATLauncher`, `instances/<dir>/instance.json` (`id` = MC version, `launcher.name`, `launcher.loaderVersion.{type,version}`). CurseForge (no public source; from support docs + 3rd-party parsers) → `%USERPROFILE%/curseforge/minecraft/Instances/<dir>/minecraftinstance.json` (`name`, `gameVersion`, `baseModLoader{name "fabric-<v>-<mc>", forgeVersion, minecraftVersion}`, null for vanilla).
- Modrinth App's schema changes often (big instance rework in mid-2026) — scanner handles both shapes; expect more changes.
- Lunar Client also writes into `.minecraft` (`.lunar-instance.lock`) — it isn't a vanilla profile; ignore.
- Launcher paths in the spec are unverified — verify each before relying on it.
- Modrinth API: 300 req/min per IP, `X-Ratelimit-Reset` = seconds. `/version_files*` answers a map keyed by the input hash; unknown hashes are just missing. `GET /project/{id}/version` takes `loaders`/`game_versions` as JSON-array strings.
- GitHub API (docs 2026-11-27): rate limit = 403 or 429 with `x-ratelimit-remaining: 0` (`x-ratelimit-reset` is epoch seconds) or `retry-after` (secondary). A 304 is free only when authenticated. Asset `digest` may be null on old releases. API version header `2026-03-10`.
- `AssetPicker` reads MC versions from names; a mod *version* like `1.20.3` in a tag can be misread as an MC version. Known-mods list can override later.
- Fabric **loader** ≠ Fabric **API**. API is a normal mod; the loader lives in the launcher's instance file (`mmc-pack.json`, Modrinth profile, `minecraftinstance.json`, vanilla `versions/`).
- Check *installed* mods' `depends.fabricloader` ranges too — one may cap the loader.
- Tooling: in PowerShell 5.1, `git commit -m @'...'@` with `"` or `(...)` in the text gets split into pathspecs — write the message to a scratchpad file and use `git commit -F`.
- Tooling: Bash heredocs with Kotlin source sometimes fail through the rtk hook ("unexpected EOF") — write Kotlin files with the Write tool.
- Windows file locks: `RandomAccessFile`/`ZipFile` lock a jar against delete, but NIO (`Files.newInputStream`, zipfs) opens with share-delete — so a running game may *not* block our delete. Don't rely on locks to detect a running Minecraft.
- PowerShell from Java: plain `-Command` with embedded `"` gets mangled by Java's arg quoting → use `-EncodedCommand` (UTF-16LE base64). Its progress stream arrives on stderr as `#< CLIXML` — discard stderr, set `$ProgressPreference='SilentlyContinue'`, and parse from the first `[`/`{`.
- Windows paths: never hardcode `C:\Users\...`; use `%APPDATA%`/`user.home`.

- Skyblock mods without GitHub release jars (Modrinth only): SkyBlock PV, SkyOcean, Catharsis (meowdding), Aaron's Mod, SkyblockAddons-unofficial. Odin's jar name has no MC version.

- **Verified on a real install (2026-11-27):** Modrinth App scanner finds instances (new schema) under `%APPDATA%/ModrinthApp/profiles/<path>/`.
- Version strings are wild: `mc26.1.2-0.24.7`, `Fabric-MC26.1-v1.2.0`, `3.102.5+26.1.2-fabric`, `v6.11.0+26.1.2`. Use `UpdateChecker.compareVersions`, not string compare.

## Glossary
- **Instance** — one launcher profile with its own `mods` folder.
- **Channel** — Stable (releases) or Beta (pre-releases/beta files).
- **Snapshot** — one backup folder created per update run.
