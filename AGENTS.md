# Iris — Workspace Agent Guide

**Iris** (`Project 1`) is the Windows + Samsung/Android hardware I/O bridge for **Ray-Ban Meta Gen 2** smart glasses.
A separate repo (`Project 2`) will serve as the Personal AI Agent brain; keep Iris decoupled as a clean hardware + WebSocket bridge.

## Non-Negotiable Rules

1. **Module-by-Module Execution Only:**
   - Never complete multiple roadmap modules or unrequested future tasks at once.
   - When finishing work or asked what's next, list upcoming items from `docs/IDEAS_AND_ROADMAP.md` and wait for the user to choose which module or item to implement.
2. **Log Every Update & Decision ("Why"):**
   - On every implementation/design prompt, append an entry to `docs/DECISIONS_AND_CHANGELOG.md` documenting what changed and **why** a given model, SDK, or method was chosen over alternatives.
3. **Log Every New Idea Immediately:**
   - Whenever the user proposes a new feature or idea, add it under the appropriate module in `docs/IDEAS_AND_ROADMAP.md` so nothing is forgotten.
4. **Premium-Tier Documentation:**
   - Keep `README.md`, `docs/ARCHITECTURE.md`, `.env.example`, and inline docstrings/KDoc accurate and synchronized with code changes.
5. **Security & Secrets:**
   - Never commit `bridge-server/.env`, `.bridge-token`, `android/local.properties`, or API keys.

See `.agents/rules/` for detailed rules and `.agents/skills/` for build/deploy and logging runbooks.
