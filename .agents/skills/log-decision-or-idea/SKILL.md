---
name: log-decision-or-idea
description: >-
  Use this skill whenever recording an architectural/model decision in
  docs/DECISIONS_AND_CHANGELOG.md or logging a new feature idea in docs/IDEAS_AND_ROADMAP.md.
---

# Log Decision or Feature Idea

## Logging a Decision & Change (`docs/DECISIONS_AND_CHANGELOG.md`)

1. Prepend a new `## Log Entry #<N> — <Short Title>` at the top (below the file header).
2. Include:
   - **Date** (YYYY-MM-DD)
   - **Trigger** (user request / problem encountered)
   - **Changes Made** (file paths + concise summary)
   - **Decisions & Rationale** table with columns: `Decision | Chosen Option | Alternatives Considered | Why`

## Logging a Feature Idea (`docs/IDEAS_AND_ROADMAP.md`)

1. Find the matching module (`Module 1`–`Module 6`), or create a new module section if the idea introduces a distinct capability area.
2. Add a checklist line using the next sequential ID:
   `- [ ] **M<module>.<item>** **<Title>:** <Clear 1-2 sentence description>`
3. Never start implementing newly logged ideas unless the user explicitly selects them.
