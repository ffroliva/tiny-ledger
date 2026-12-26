package com.ffroliva.tinyledger.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Holds the properties that keep a CI run under three minutes. Each one is invisible in a review of a
 * later edit: the pipeline stays green without it and only gets slower. None is a wall-clock threshold.
 *
 * <p>Lines rather than YAML, for the reason {@link WorkflowGovernanceTest} gives.
 */
class PipelineSpeedTest {

    /** The checks branch protection on {@code main} requires. A renamed job never reports, and blocks every merge. */
    private static final List<String> REQUIRED_CHECKS =
            List.of("gate", "unit", "integration", "security", "cli", "e2e", "sonar", "zap");

    private static final Pattern JOB = Pattern.compile("(?m)^ {2}([a-z0-9-]+):\\s*$");
    private static final Pattern NEEDS = Pattern.compile("(?m)^ {4}needs:\\s*(.+?)\\s*(#.*)?$");

    private final Map<String, String> jobs = jobs();

    @Test
    void everyRequiredCheckIsStillAJob() {
        assertThat(jobs).containsKeys(REQUIRED_CHECKS.toArray(String[]::new));
    }

    @Test
    void onlySonarWaitsForAnotherJobOnThePushPath() {
        Map<String, String> edges = new LinkedHashMap<>();
        jobs.forEach((name, body) -> {
            Matcher needs = NEEDS.matcher(body);
            if (needs.find()) edges.put(name, needs.group(1));
        });

        // `load` runs on workflow_dispatch only.
        assertThat(edges).isEqualTo(Map.of("sonar", "[unit, integration]", "load", "gate"));
    }

    @Test
    void sonarAnalysesTheClassesTheUnitJobCompiled() {
        assertThat(jobs.get("unit")).contains("name: classes").contains("target/classes");
        assertThat(jobs.get("sonar"))
                .contains("name: classes, path: target")
                .doesNotContain("mvnw -q -DskipTests")
                .doesNotContain("mvnw -q verify");
    }

    @Test
    void slowPullsStartBeforeTheStepTheyOverlap() {
        assertThat(jobs.get("integration")).containsSubsequence("start pull-images", "mvnw -q verify -Pit");
        assertThat(jobs.get("zap")).containsSubsequence("start pull-zap", "up -d --wait", "zaproxy/action-baseline@");
        assertThat(jobs.get("k8s-kind"))
                .containsSubsequence("build-image-bg.sh start", "helm/kind-action@", "kubectl apply -f -", "kind load");
    }

    @Test
    void theIntegrationContainersStartTogether() throws IOException {
        String base = Files.readString(
                Path.of("src/test/java/com/ffroliva/tinyledger/testsupport/AbstractIntegrationTest.java"));

        assertThat(base)
                .contains("Startables.deepStart(POSTGRES, REDIS, KAFKA, KEYCLOAK).join()")
                .doesNotContain(".start();");
    }

    private static Map<String, String> jobs() {
        String workflow;
        try {
            workflow = Files.readString(Path.of(".github", "workflows", "ci.yml"));
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        String body = workflow.substring(workflow.indexOf("\njobs:"));
        Map<String, String> found = new LinkedHashMap<>();
        List<java.util.regex.MatchResult> headers = JOB.matcher(body).results().toList();
        for (int i = 0; i < headers.size(); i++) {
            int end = i + 1 < headers.size() ? headers.get(i + 1).start() : body.length();
            found.put(headers.get(i).group(1), body.substring(headers.get(i).end(), end));
        }
        return found;
    }
}
