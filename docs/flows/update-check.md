# Update check (per mod)

`core/check/UpdateChecker` — step D of `update-flow.md`. Read-only. Sources in BRAIN order
GitHub → Modrinth (CurseForge not wired yet). Jars Modrinth matched by hash are checked in **one**
batched `version_files/update` call per channel in use (usually one). Each mod is checked on its
own channel: `ChannelChoice` = global default + per-mod overrides by mod id.

The whole read → identify → check run for one instance is `core/check/InstanceChecker` — the CLI
`check` command and the app's mod list both call it.

**A jar's own `fabric.mod.json` is the truth about its MC version**, not its file name or tag
(`VersionRange`, `FabricModMetadata.supportsMinecraft`):
- installed jar whose `depends.minecraft` excludes the instance → **broken** → `INCOMPATIBLE`;
- GitHub pick with no MC version in name/tag → downloaded by `JarProbe` (`AppPaths.cacheDir()/jars`,
  keyed by URL, 256 MB LRU cap) and only offered if its metadata fits (same mod id, range allows MC);
- `Updater.verify` checks the range again after download (last line of defence).

```mermaid
flowchart TD
    A[Identified mod] --> U{Unknown?}
    U -- yes --> UB{Installed jar's<br/>depends.minecraft<br/>excludes MC?}
    UB -- yes --> INC0[INCOMPATIBLE]
    UB -- no --> UK[UNKNOWN]
    U -- no --> BR[broken = installed jar's<br/>depends.minecraft excludes MC]
    BR --> G[GitHub: newest release with a jar<br/>for this MC version + loader + channel]
    G --> GV{Jar names an<br/>MC version?}
    GV -- no --> KEEP[Keep as last resort] --> M
    GV -- yes --> C1
    G -- nothing / error --> M[Modrinth: batch-by-hash answer,<br/>else project version list]
    M --> C1{Candidate}
    C1 -- same jar/version, not broken --> OK[UP_TO_DATE]
    C1 -- same jar/version, broken --> NEXT2[Try next source]
    C1 -- other version, broken --> FIX[INCOMPATIBLE + this version offered<br/>even if older]
    C1 -- older than installed --> NEXT[Try next source;<br/>none newer → UP_TO_DATE]
    C1 -- newer --> UP[UPDATE_AVAILABLE]
    M -- nothing --> LR{Last-resort<br/>GitHub pick?}
    LR -- yes --> PR[JarProbe: download to cache,<br/>read fabric.mod.json]
    PR -- fits --> C1
    PR -- excludes MC / unreadable / other mod id --> NF
    LR -- no --> NF{broken?}
    NF -- yes --> INC[INCOMPATIBLE, nothing offered]
    NF -- no --> AN{Any source<br/>answered?}
    AN -- yes --> NC[NO_COMPATIBLE_VERSION]
    AN -- no, all errored --> FL[FAILED]
```

The probe is skipped when the last-resort pick is the installed version or older and the installed
jar isn't broken — no download needed to decide.

Same version = any match of file hash (SHA-1/512/256), source version id, file name, or version
string (leading `v` ignored). Older = numeric compare after dropping `mc<ver>` tags and `+build`;
falls back to publish date when Modrinth told us the installed version.

`planUpdates` takes `UPDATE_AVAILABLE` and `INCOMPATIBLE`-with-a-fix rows.
