# AI Working Journal

This journal tracks, phase by phase, what I accepted from the AI-generated plan as-is, what I
challenged or pushed back on, and what I overrode. The full implementation plan (DDL, package
list, phased commit breakdown, test plan, risks) was produced by Claude in plan mode before any
code was written.

## Planning session (before Phase 0)

**Accepted as-is:** the architecture, tech stack, package structure, data model, state machine,
API surface, and event design exactly as I specified them — the plan only filled gaps and flagged
disagreements, it didn't redesign anything.

**Challenged by the AI, and I agreed:**
- 3 teams (one per seeded market: SG, HK, AU) instead of the "2 teams" I originally wrote. The
  `team` table has a single `market` column, so 2 teams covering 3 markets would need an extra
  routing/mapping layer for no real benefit. Going with 3.
- No `Money` wrapper class — plain `BigDecimal amount` + `String currency` fields everywhere.
  Matches my own "no clever abstractions" instruction.
- Reporting module uses hand-written SQL via `JdbcTemplate`, not JPA entities or claim-module
  repositories — enforces the "never call claims-module internals" rule structurally rather than
  by convention.
- Idempotency key gets a minimal implementation (store + replay, no hash-mismatch handling) and is
  the first thing to cut if time runs out — it's in the schema but not in the priority list, so
  full implementation would be scope creep.

**Decisions the AI made where I'd left the spec implicit (noted, not disputed):**
- Optimistic lock version travels as a `version` field in the request body, not `If-Match`.
- SLA due date = `reported_at + 10 business days` flat, no priority/product tiering.
- Priority defaults to `STANDARD`; no endpoint changes it in this scope.
- Settlement is full-and-final only — settle amount must equal the current indemnity reserve
  exactly, not merely be ≤ it.
- Reserve cap (`<= sum_insured - excess`) enforced whenever a reserve is set; authority-limit
  check enforced only at `approve`.
- Current reserve = latest `reserve_entry` row per `(claim_id, reserve_type)`, via `DISTINCT ON`.
- `document.storage_key` is a server-generated placeholder string (no real storage backend).
- Claim number uses one global sequence, not a per-market/product/year-reset counter.
- Seed data ships as Flyway migrations (`V2`/`V3`), not a dev-profile seeder, for determinism
  across IDE and `docker compose up`.

Full reasoning for each of the above lives in the plan file; this journal records the decision,
not the full argument.

---

_Entries below are appended at the end of each implementation phase, per the plan._
