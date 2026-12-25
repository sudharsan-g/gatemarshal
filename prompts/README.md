# Prompts

Claude prompts and output schemas live here, versioned with the code. The backend reads
`drift_check.md` and `schema.json` at startup (`DriftPrompt`, T16), so a prompt change needs a restart, not a rebuild.

| File | Task | Owner |
|---|---|---|
| `schema.json` | Output JSON schema: rules, drifts with evidence, release note (T06) | Dev 2 |
| `drift_check.md` | Drift-check prompt: business-logic drift only (T07) | Dev 2 |
| `rule_extraction.md` | Rule extraction and matching against the ledger (T27) | Dev 2 |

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
