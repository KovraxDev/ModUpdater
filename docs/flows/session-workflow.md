# How every Claude session runs

```mermaid
flowchart TD
    A[New chat:<br/>Read CLAUDE.md and continue] --> B[Read BRAIN.md,<br/>PROGRESS.md, HANDOVER.md]
    B --> C[3-line status to James]
    C --> D[Take top item in Now]
    D --> E[Build it]
    E --> F[Test it]
    F --> G{Passes?}
    G -- no, 2 tries failed --> H[Stop and ask James]
    G -- yes --> I[Tick PROGRESS.md,<br/>log decisions in BRAIN.md]
    I --> J[Commit]
    J --> K{Context used?}
    K -- under 170k --> D
    K -- 170k to 185k --> L[Finish current task only]
    L --> M
    K -- over 185k --> M[End-of-session protocol:<br/>build, update files, HANDOVER.md]
    M --> N[Commit + push to GitHub]
    N --> O[Tell James: start a new chat]
```
