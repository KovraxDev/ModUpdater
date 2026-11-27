# CLAUDE.md — read this first, every session

This repo is the **Skyblock Mod Updater**: a Windows desktop app (Kotlin + Compose Desktop) that updates Hypixel Skyblock mods from GitHub, Modrinth and CurseForge. A Fabric mod comes later and reuses the same core.

## Start of every session (in this order)
1. Read `BRAIN.md` — what the project is, every decision made so far, conventions, gotchas.
2. Read `PROGRESS.md` — what's done, what's in progress, what's next.
3. Read `docs/HANDOVER.md` — what the last session was doing and its exact next step.
4. Tell James in 3 lines max: where things stand, what you'll do this session, which model fits.
5. Start on the top item in **Now** in `PROGRESS.md`. Don't pick something else without asking.

## While working
- One task at a time. Finish it, test it, tick it in `PROGRESS.md`, commit, then move on.
- Commit after every finished task (small commits, clear messages — see BRAIN.md → Conventions).
- A new decision (library, structure, naming, trade-off) → add it to `BRAIN.md → Decision log` with the date and the reason. Never silently change a past decision; log the change.
- A flow changes → update its Mermaid chart in `docs/flows/` in the same commit.
- Found a bug or idea you're not fixing now → add it to `PROGRESS.md → Backlog`, don't get side-tracked.
- Stuck after 2 attempts on the same problem → stop, explain, ask James.
- Keep replies short: answer first, no recaps. Long output goes in files.

## Context budget — 200k
Run `/context` to check usage at natural breaks (after each finished task).
- **~170k used** → finish the current task only; start no new ones.
- **~185k used** → run the end-of-session protocol now. Leave room to commit; don't run into the hard limit mid-task.

## End-of-session protocol (also when James says "wrap up")
1. Make sure the build passes (`./gradlew build`). If it doesn't, either fix it fast or note it clearly as broken in the handover.
2. Update `PROGRESS.md`: tick what's done, move items between Now/Next, add a line to the Session log.
3. Update `BRAIN.md` with any new decisions, gotchas or conventions learned.
4. Overwrite `docs/HANDOVER.md` with the template in it, filled in.
5. `git add -A && git commit -m "session: <summary>" && git push`.
6. Tell James: "Ready for a new chat. Start it with: *Read CLAUDE.md and continue.*"

## Never
- Commit secrets (API keys, tokens, `.env`). CurseForge key never goes in the repo.
- Delete or overwrite a user's mod files without a backup — in code or in tests (tests use temp folders only).
- Force-push or rewrite git history.
