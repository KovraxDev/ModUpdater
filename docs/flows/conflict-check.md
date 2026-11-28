# Conflict check (`core/conflict/ConflictChecker`)

Pure function over a set of mods (the installed folder, or the planned folder after an update) plus the
instance's Minecraft and Fabric loader versions. Reads nothing from disk itself; `ModReader` already
collected each jar's `provides` and jar-in-jar (`META-INF/jars/`) mods.

```mermaid
flowchart TD
    A[Mods: top-level jars<br/>+ their provides + nested jars] --> B[Build 'who provides what':<br/>minecraft = instance MC,<br/>fabricloader = loader version if known,<br/>java = skipped]
    B --> C{Same mod id or provided id<br/>in two top-level jars?}
    C -- yes --> D[Duplicate — blocking]
    B --> E{depends.minecraft<br/>excludes instance MC?}
    E -- yes --> F[Wrong Minecraft — blocking]
    B --> G{Each other depends entry:<br/>anyone provides that id?}
    G -- no --> H[Missing dependency — blocking]
    G -- yes --> I{Any provider's version<br/>matches the range?}
    I -- no --> J[Wrong dependency version — blocking]
    B --> K{breaks entry matches<br/>an installed mod?}
    K -- yes --> L[Breaks — blocking]
    B --> M{conflicts entry matches<br/>an installed mod?}
    M -- yes --> N[Conflicts — warning]
    I -- yes --> OK[No problem]
```

Rules:
- A range or version that can't be parsed (`VersionRange.matches` → null) is never reported — no false alarms.
- Unknown loader version → `fabricloader` checks are skipped (not reported as missing).
- Nested jars count as providers, but only top-level jars can be duplicates (Fabric picks one nested copy itself).
