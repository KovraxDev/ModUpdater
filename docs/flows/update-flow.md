# Update flow

Nothing in `mods/` changes until the user confirms and old jars are backed up.

```mermaid
flowchart TD
    A[User presses Check for updates] --> B[Scan instance mods folder]
    B --> C[Identify each mod]
    C --> D[Ask sources for latest version<br/>for this MC version + channel]
    D --> E{Newer version?}
    E -- no --> F[Mark Up to date]
    E -- yes --> G[Build planned mods folder]
    G --> LA{Needs newer<br/>Fabric loader?}
    LA -- no --> H{Conflict check}
    LA -- yes --> LB{Another mod caps<br/>the loader?}
    LB -- no --> LC[Recommend: update loader<br/>auto in later build]
    LB -- yes --> LD{Older mod version<br/>fits current loader?}
    LD -- yes --> LE[Use that version]
    LD -- no --> I
    LC --> H
    LE --> H
    H -- blocking --> I[Hold that mod back,<br/>show the fix]
    H -- ok / warning --> J[Review sheet:<br/>changes + changelogs + warnings]
    I --> J
    J --> K{User confirms?}
    K -- no --> Z[Nothing changes]
    K -- yes --> GR{Minecraft running<br/>for this instance?}
    GR -- yes --> GC[Card: Close Minecraft / Cancel<br/>window close, never force;<br/>poll until it's gone]
    GC --> M
    GR -- no --> M[Download new jars to<br/>mods-backup/.download]
    M --> N{Hash, size, same mod id,<br/>depends.minecraft allows MC?}
    N -- no --> O[Keep old jar, report error]
    N -- yes --> CC{Adds a blocking conflict?<br/>UpdateConflicts}
    CC -- yes --> O2[Hold that mod back,<br/>report why]
    O2 --> Q
    CC -- no --> L[Create backup snapshot<br/>mods-backup/timestamp<br/>only the jars being replaced]
    L --> P[Move new jar into mods/, delete old,<br/>record it in snapshot.json]
    P -- old jar locked --> O
    O --> Q[Summary + Roll back button]
    P --> Q
    Q --> R[Prune old snapshots past keep-last-N]
    R --> RL[Launch again<br/>Prism/MultiMC only, if the game was running]
```

## Rollback (`core/backup/BackupManager`)

```mermaid
flowchart TD
    A[Roll back last update] --> B[Newest snapshot not yet rolled back]
    B --> C{Every backed-up jar<br/>still matches its SHA-1?}
    C -- no --> X[Stop, change nothing]
    C -- yes --> D[Remove each added jar<br/>only if its hash still matches]
    D --> E[Copy originals back<br/>unless a different file has that name]
    E --> F{Anything skipped?}
    F -- no --> G[Mark snapshot rolled back]
    F -- yes --> H[Report what was left alone]
```
