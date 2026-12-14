---
description: Enforces module-by-module execution, idea logging, and decision-rationale tracking across every user prompt.
---

# Workflow Governance

1. **Strict Scope Gate:**
   - Only implement the specific module or item(s) the user explicitly selects.
   - Do **not** bundle future roadmap items into the current change just because they seem related.
   - At the end of a completed task, summarize relevant next items from `docs/IDEAS_AND_ROADMAP.md` so the user can pick the next target.

2. **Mandatory Decision & Change Log (`docs/DECISIONS_AND_CHANGELOG.md`):**
   - For every prompt that changes architecture, selects a model/API, or modifies code/config, add a new numbered entry at the top of `docs/DECISIONS_AND_CHANGELOG.md`.
   - Always record:
     - Trigger / goal
     - Concrete files changed
     - Decision table: **Chosen Option**, **Alternatives Considered**, and **Why**.

3. **Mandatory Idea Capture (`docs/IDEAS_AND_ROADMAP.md`):**
   - Whenever the user mentions an idea ("we should also...", "what if later we...", "reduce cost by..."), log it with an ID (`M<module>.<n>`) under the appropriate module (or create a new module if needed) with status `[ ]`.
   - Mark items `[~]` while active and `[x]` only after verification passes.
