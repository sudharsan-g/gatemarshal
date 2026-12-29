# Offline eval (T21)

Runs the real drift check over every demo scenario and scores what GateMarshal says. Nothing is
posted to GitHub or Jira.

[`cases.json`](cases.json) has 28 cases: every sprint 6–8 story branch, the `--fix` branches, and the sprint 8 demo tests PAY-13 (S02) and REF-12 (S04), pinned to the commits of their PRs.
Each case gives:

- the branch and the commit it is compared with (a fixed SHA: the branches are stacked);
- the story, read from Jira as in a real check;
- the ledger *as it was*: `before PAY-9` leaves out PAY-9 and every story merged after it (see
  `merge_order`), so a story never sees the rule it creates. Sprint 8 cases see the whole ledger;
- the verdicts that count as right, the drifts that must be caught, and drifts that are allowed
  (real but not required, like PAY-12's transaction ID).

A case can also have `story_update`: text added to the story's description for that case only. PAY-10-fix
uses it for the PO's answer, which came after GateMarshal asked for clarification.

A drift matches an expectation by its `rule_key`, or when its title, explanation, quote and code
hold every `all_of` term (`a|b` means either). The guardrail (T19) runs first, so findings it
cannot verify never count.

A case **passes** when the verdict is right, every expected drift is caught and there is no other
drift (a **false alarm**).

## Run it (laptop)

It uses the same `.env` as GateMarshal: GitHub App, Jira, `LEDGER_REPO` and
`GATEMARSHAL_DRIFT_ENGINE=claude-code`. You don't need to stop GateMarshal first. In PowerShell:

```
cd F:\Hackathon\gatemarshal\backend
$env:GATEMARSHAL_EVAL="1"; .\mvnw -q test -Dtest=DriftEvalLiveTests
```

To run only some cases, also set `$env:GATEMARSHAL_EVAL_CASES="PAY-9,CHK-14"`.

Claude can answer the same PR differently from one run to the next (T43). To see which cases do,
set `$env:GATEMARSHAL_EVAL_ROUNDS="3"`: each case then runs three times in a row. The report adds a
**Stability** section, and the score line ends with how many cases passed every time and which were
unstable (a different verdict, different drifts caught, or a different number of other findings).
The demo is only safe on cases that pass every time.

Remove the variables afterwards
(`Remove-Item Env:GATEMARSHAL_EVAL, Env:GATEMARSHAL_EVAL_CASES, Env:GATEMARSHAL_EVAL_ROUNDS`).

All 28 cases take about 12–15 minutes (one Claude call each, about 25 s); three rounds take about 40. The report goes to
`eval/results/<UTC time>.md`, with a `.json` next to it for comparing runs. The last line of
the log is the score, e.g.
`Eval done: 24/26 cases passed · verdicts 25/26 · drifts caught 9/9 · false alarms 2 · unverified 0`.

Commit the result files you want to keep, so prompt changes can be compared with earlier runs.
