# Mod identification

Stops at the first step that finds the mod's source.

```mermaid
flowchart TD
    A[Jar file] --> B[Read fabric.mod.json<br/>id, version, deps, contact links]
    B --> C{Mod ID in<br/>known-mods.json?}
    C -- yes --> K[Known: GitHub / Modrinth / CurseForge IDs]
    C -- no --> D[SHA-1 hash lookup on Modrinth]
    D --> E{Match?}
    E -- yes --> M[Modrinth project]
    E -- no --> F{contact.sources is<br/>a GitHub link?}
    F -- yes --> G[GitHub repo]
    F -- no --> H{User linked it<br/>before?}
    H -- yes --> L[Saved user link]
    H -- no --> U[Unknown:<br/>Link source / Suggest for list]
```
