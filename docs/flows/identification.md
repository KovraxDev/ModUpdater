# Mod identification

`core/identify/ModIdentifier`. Before the steps, every jar's SHA-1 goes to Modrinth in **one**
batched request (known mods too, so we learn the exact installed version). If Modrinth fails, the
error is reported and that step is skipped.

A source the **user linked** (`UserChoices`, `%LOCALAPPDATA%/SkyblockModUpdater/user-choices.json`)
wins: its fields replace what the steps found, the steps fill the gaps. The Modrinth hash match is
kept only if the user's Modrinth project is the same one. Otherwise it stops at the first step that
finds the mod's source.

```mermaid
flowchart TD
    A[Jar files in mods folder] --> B[Read fabric.mod.json<br/>id, version, deps, contact links]
    B --> H0[One batched SHA-1 lookup on Modrinth<br/>for all jars]
    H0 --> C{Mod ID in<br/>known-mods.json?}
    C -- yes --> K[Known: GitHub / Modrinth / CurseForge IDs<br/>+ Modrinth project from hash if missing]
    C -- no --> E{Hash matched<br/>on Modrinth?}
    E -- yes --> M[Modrinth project<br/>+ GitHub repo from contact links]
    E -- no --> F{contact.sources, homepage<br/>or issues is a GitHub link?}
    F -- yes --> G[GitHub repo]
    F -- no --> U[Unknown]
    K --> UL{User linked<br/>this mod id?}
    M --> UL
    G --> UL
    U --> UL
    UL -- yes --> L[USER_LINK: user's sources,<br/>gaps filled from the step's]
    UL -- no --> R[Step's result]
```

## Rows with no fitting version (app)

```mermaid
flowchart TD
    R[Row status] --> NF{No compatible version?}
    NF -- yes --> KL[Buttons: Keep · Link a source]
    R --> IU{Incompatible with no fix,<br/>or Unknown?}
    IU -- yes --> LO[Button: Link a source]
    KL -- Keep --> KEPT[UserChoices.keep mod id + installed version + MC<br/>row: grey Kept, sorted with up to date<br/>no new check]
    KEPT -- Undo keep --> R
    KL -- Link a source --> BOX[Inline box: paste Modrinth / GitHub link]
    LO --> BOX
    BOX --> P{SourceLink.parse}
    P -- invalid --> ERR[Message under the box]
    P -- ok --> SAVE[UserChoices.link mod id<br/>drop every cached instance, check again]
    SAVE --> UNL[Row shows Unlink]
```

A kept choice stops applying when another version is installed or on another MC version.
