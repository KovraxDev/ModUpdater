# Mod identification

`core/identify/ModIdentifier`. Stops at the first step that finds the mod's source.
Before the steps, every jar's SHA-1 goes to Modrinth in **one** batched request (known mods too,
so we learn the exact installed version). If Modrinth fails, the error is reported and that step is skipped.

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
    F -- no --> H{User linked it<br/>before?}
    H -- yes --> L[Saved user link]
    H -- no --> U[Unknown:<br/>Link source / Suggest for list]
```
