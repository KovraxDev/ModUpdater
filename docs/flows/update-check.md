# Update check (per mod)

`core/check/UpdateChecker` — step D of `update-flow.md`. Read-only. Sources in BRAIN order
GitHub → Modrinth (CurseForge not wired yet). Jars Modrinth matched by hash are checked in **one**
batched `version_files/update` call per channel in use (usually one). Each mod is checked on its
own channel: `ChannelChoice` = global default + per-mod overrides by mod id.

The whole read → identify → check run for one instance is `core/check/InstanceChecker` — the CLI
`check` command and the app's mod list both call it.

```mermaid
flowchart TD
    A[Identified mod] --> U{Unknown?}
    U -- yes --> UK[UNKNOWN]
    U -- no --> G[GitHub: newest release with a jar<br/>for this MC version + loader + channel]
    G --> GV{Jar names an<br/>MC version?}
    GV -- no, and has Modrinth --> KEEP[Keep as last resort] --> M
    GV -- yes --> C1
    G -- nothing / error --> M[Modrinth: batch-by-hash answer,<br/>else project version list]
    M --> C1{Candidate}
    C1 -- same jar/version --> OK[UP_TO_DATE]
    C1 -- older than installed --> NEXT[Try next source;<br/>none newer → UP_TO_DATE]
    C1 -- newer --> UP[UPDATE_AVAILABLE]
    M -- nothing --> LR{Last-resort<br/>GitHub pick?}
    LR -- yes --> C1
    LR -- no --> NF{Any source<br/>answered?}
    NF -- yes --> NC[NO_COMPATIBLE_VERSION]
    NF -- no, all errored --> FL[FAILED]
```

Same version = any match of file hash (SHA-1/512/256), source version id, file name, or version
string (leading `v` ignored). Older = numeric compare after dropping `mc<ver>` tags and `+build`;
falls back to publish date when Modrinth told us the installed version.
