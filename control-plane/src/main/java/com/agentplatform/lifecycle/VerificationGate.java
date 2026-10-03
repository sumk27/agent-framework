package com.agentplatform.lifecycle;

import com.agentplatform.spec.model.AgentSpec;
import com.agentplatform.spec.model.VerificationTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Pre-deployment Automated Verification Gate.
 * Runs golden test cases defined in the AgentSpec against a sandboxed test runner.
 * Blocks deployment and traffic routing if any test assertions fail.
 */
public class VerificationGate {

    public record ExecutionObservation(
        String outputText,
        List<String> invokedTools,
        int stepsTaken,
        double costUsd
    ) {}

    public record TestFailure(
        String testId,
        String failureReason
    ) {}

    public record VerificationReport(
        boolean passed,
        int totalTests,
        int passedTests,
        List<TestFailure> failures
    ) {}

    /**
     * Executes all preDeployTests declared in the spec.
     *
     * @param spec The candidate AgentSpec to deploy.
     * @param testRunner Invokes the agent with the test prompt and returns execution telemetry.
     */
    public VerificationReport verify(
        AgentSpec spec,
        Function<String, ExecutionObservation> testRunner
    ) {
        List<VerificationTest> tests = spec.verification().preDeployTests();
        if (tests.isEmpty()) {
            return new VerificationReport(true, 0, 0, List.of());
        }

        List<TestFailure> failures = new ArrayList<>();
        int passed = 0;

        for (VerificationTest test : tests) {
            try {
                ExecutionObservation obs = testRunner.apply(test.inputPrompt());

                // 1. Check step limit
                if (obs.stepsTaken() > test.maxSteps()) {
                    failures.add(new TestFailure(test.testId(), String.format(
                        "Exceeded max steps: took %d steps, limit was %d", obs.stepsTaken(), test.maxSteps()
                    )));
                    continue;
                }

                // 2. Check cost limit
                if (obs.costUsd() > test.maxCostUsd()) {
                    failures.add(new TestFailure(test.testId(), String.format(
                        "Exceeded max cost: spent $%.4f, limit was $%.4f", obs.costUsd(), test.maxCostUsd()
                    )));
                    continue;
                }

                // 3. Check expected tool calls
                boolean toolsMatched = true;
                for (String expectedTool : test.expectedToolCalls()) {
                    if (!obs.invokedTools().contains(expectedTool)) {
                        failures.add(new TestFailure(test.testId(), String.format(
                            "Expected tool '%s' was not invoked. Invoked: %s", expectedTool, obs.invokedTools()
                        )));
                        toolsMatched = false;
                        break;
                    }
                }
                if (!toolsMatched) {
                    continue;
                }

                // 4. Check expected output contains
                if (test.expectedOutputContains() != null && !test.expectedOutputContains().isBlank()) {
                    if (obs.outputText() == null || !obs.outputText().contains(test.expectedOutputContains())) {
                        failures.add(new TestFailure(test.testId(), String.format(
                            "Output did not contain expected text '%s'. Actual output: %s",
                            test.expectedOutputContains(), obs.outputText()
                        )));
                        continue;
                    }
                }

                passed++;
            } catch (Exception e) {
                failures.add(new TestFailure(test.testId(), "Test threw exception: " + e.getMessage()));
            }
        }

        return new VerificationReport(failures.isEmpty(), tests.size(), passed, List.copyOf(failures));
    }
}
