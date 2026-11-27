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
    K -- yes --> L[Create backup snapshot<br/>mods-backup/timestamp]
    L --> M[Download new jars to temp]
    M --> N{Hash matches?}
    N -- no --> O[Keep old jar, report error]
    N -- yes --> P[Swap new jar into mods/]
    O --> Q[Summary + Roll back button]
    P --> Q
    Q --> R[Prune old snapshots past keep-last-N]
```
