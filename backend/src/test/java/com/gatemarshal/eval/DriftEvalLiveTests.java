package com.gatemarshal.eval;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Runs the offline eval (T21) with the real configuration from .env: GitHub App, Jira, ledger
 * and the drift engine (GATEMARSHAL_DRIFT_ENGINE). Only when GATEMARSHAL_EVAL=1; set
 * GATEMARSHAL_EVAL_CASES=PAY-9,CHK-14 to run some cases and
 * GATEMARSHAL_EVAL_ROUNDS=3 to run each one three times (T43). Writes eval/results/&lt;time&gt;.md.
 * It reports scores; it never fails on them.
 */
@EnabledIfEnvironmentVariable(named = "GATEMARSHAL_EVAL", matches = "1")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class DriftEvalLiveTests {

    @Autowired
    EvalRunner runner;

    @Test
    void runTheEval() {
        String only = System.getenv().getOrDefault("GATEMARSHAL_EVAL_CASES", "");
        Set<String> ids = Arrays.stream(only.split(",")).map(String::strip).filter(s -> !s.isEmpty())
                .collect(Collectors.toSet());
        int rounds = Integer.parseInt(System.getenv().getOrDefault("GATEMARSHAL_EVAL_ROUNDS", "1").strip());
        EvalRunDto run = runner.run(EvalRunner.defaultCasesFile(), ids, rounds);
        System.out.println("EVAL " + run.getSummary());
    }
}
