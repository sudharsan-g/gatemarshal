# Prompts

Claude prompts and output schemas live here, versioned with the code. The backend reads
`drift_check.md` and `schema.json` at startup (`DriftPrompt`, T16), so a prompt change needs a restart, not a rebuild.

| File | Task | Owner |
|---|---|---|
| `schema.json` | Output JSON schema: rules, drifts with evidence, release note (T06) | Dev 2 |
| `drift_check.md` | Drift-check prompt: business-logic drift only (T07) | Dev 2 |
| `rule_extraction.md` | Rule extraction and matching against the ledger (T27) | Dev 2 |
| `baseline.md`, `baseline_schema.json` | Day-one baseline: a service's business rules read from its code (T39) | Dev 2 |

## Drift-check output (`schema.json`, T06)

Claude returns one JSON object per PR check, constrained to `schema.json` with structured outputs
(`output_config.format`), so the backend never parses free text.

| Field | Meaning | Used by |
|---|---|---|
| `verdict` | `no_drift`, `drift`, `needs_clarification` or `no_story` | Check conclusion (T18) |
| `summary` | One business sentence | Check title |
| `story` | Tracker key and title | Comment, ledger |
| `vague_story` | `is_vague`, `reason`, `questions` for the story owner | Vague-story flag (T19) |
| `rules[]` | Business rules the PR touches: `key`, `statement`, `status` (added/changed/removed/unchanged), evidence | Ledger (T26, T27) |
| `matches[]` | Story sentence + code lines that agree | PR comment |
| `drifts[]` | `type` extra/missing/changed, `title`, `story_quote`, `code_ref`, `explanation`, `confidence` | PR comment, accept flow (T23) |
| `release_note` | What ships, in plain words | Release notes |

Evidence rules are part of the schema, so Claude cannot leave them out:

- **missing** needs the exact `story_quote`; `code_ref` may be null.
- **extra** needs a `code_ref`; `story_quote` may be null.
- **changed** needs both.

A `code_ref` is `file`, `line_start`, `line_end` and the exact `snippet`, so the guardrail (T19) can
check it against the head commit and drop anything that does not match.

## Guardrails (T19)

Before anything is posted, the backend (`EvidenceGuard`) checks Claude's evidence itself:

- A `story_quote` must be in the story (summary, description, plan comment) or in a ledger rule
  that was sent. Case, bullets, curly quotes and `...` gaps do not matter; other words do.
- A `code_ref` snippet must be in that file at the PR's head commit (the `NNN| ` prefix and
  indentation do not matter). Wrong line numbers are corrected to where the code really is.
- A drift whose evidence fails is not counted: it is listed in the comment under *Not counted*
  with the reason, and does not block the merge. If no drift is left, the check is neutral
  (*Could not verify the drifts*). Matches that fail are dropped.
- A vague story cannot pass: `no_drift` becomes `needs_clarification`. With no story text (no
  tracker), `no_drift` becomes `no_story` (neutral), and only quotes from ledger rules can count.

The log shows one line per check, e.g. `guardrail: 2 drifts verified, 0 unverified, 0 matches
dropped, 0 line refs corrected`. The samples engine is not guarded: its outputs are written by hand.

Structured outputs accept only part of JSON Schema: every object has `additionalProperties: false`
and lists all its properties in `required` (optional values are `["string", "null"]`), and there
are no `minLength`, `minimum`, `pattern`, `oneOf` or `nullable` keywords. `DriftCheckSchemaTests`
in the backend enforces this and validates the samples.

`samples/` holds one output per verdict, written against the real seeded branches
(line numbers checked):

- `no-drift.payment-retry-limit.json`: PAY-7, retries 5 → 3 plus a failure notice.
- `drift.payment-gateway-backoff.json`: PAY-9, timeouts retried forever though the story keeps 3 attempts.
- `needs-clarification.payment-faster-checkout.json`: PAY-10 "faster checkout" with no rules; card verification and manager approval dropped.

The story text in the samples is a placeholder until the stories are in the tracker (T08, T09).
