---
description: Ensures Iris maintains premium-tier GitHub repository documentation, clean structure, and synchronized architecture diagrams.
---

# Documentation Standards

1. Every major component or module change must keep these files up to date:
   - `README.md` (user-facing overview, prerequisites, quickstart, troubleshooting)
   - `docs/ARCHITECTURE.md` (system diagram, WebSocket JSON protocol contract, component breakdown)
   - `docs/DECISIONS_AND_CHANGELOG.md` and `docs/IDEAS_AND_ROADMAP.md`
2. Every new Kotlin class/public function and Node.js module helper should include a concise docstring explaining *why* or its contract.
3. Never leave stale file paths, outdated SDK versions, or broken relative links in documentation.
