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
    private static final Pattern NEEDS = Pattern.compile("(?m)^ {4}needs:([^#\n]+)");

    private static final Path INTEGRATION_BASE =
            Path.of("src/test/java/com/ffroliva/tinyledger/testsupport/AbstractIntegrationTest.java");

    private final Map<String, String> jobs = jobs();

    @Test
    void everyRequiredCheckIsStillAJob() {
        assertThat(jobs).containsKeys(REQUIRED_CHECKS.toArray(String[]::new));
    }

    @Test
    void noJobOnThePushPathQueuesBehindAnother() {
        Map<String, String> edges = new LinkedHashMap<>();
        jobs.forEach((name, body) -> {
            Matcher needs = NEEDS.matcher(body);
            if (needs.find()) edges.put(name, needs.group(1).strip());
        });

        // `load` runs on workflow_dispatch only.
        assertThat(edges).isEqualTo(Map.of("load", "gate"));
        assertThat(jobs.get("sonar"))
                .containsSubsequence("actions/setup-java@", "wait-for-jobs.sh unit integration", "sonar:sonar");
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
        assertThat(jobs.get("image"))
                .containsSubsequence("bg.sh start \"pull-", "actions/setup-java@", "build-image.sh");
        assertThat(jobs.get("integration")).containsSubsequence("start pull-images", "mvnw -q verify -Pit");
        assertThat(jobs.get("zap"))
                .containsSubsequence(
                        "start fetch-image",
                        "up -d --wait",
                        "start pull-zap",
                        "wait fetch-image",
                        "zaproxy/action-baseline@");
        assertThat(jobs.get("k8s-kind"))
                .containsSubsequence("start fetch-image", "helm/kind-action@", "kubectl apply -f -", "kind load");
    }

    /** Built once: every job that scans or runs the image takes over the same one, and fails without it. */
    @Test
    void onlyTheImageJobBuildsTheContainerImage() {
        assertThat(jobsContaining("build-image.sh")).containsExactly("image");
        assertThat(jobsContaining(":build-image")).isEmpty();
        assertThat(jobsContaining("bg.sh start fetch-image"))
                .containsExactlyInAnyOrder("security", "e2e", "zap", "zap-api", "k8s-kind")
                .isEqualTo(jobsContaining("bg.sh wait fetch-image"));
    }

    /** Its database cache is 1 GB, and stage 11d has downloaded the same databases by then. */
    @Test
    void theImageScanReusesTheDatabasesStage11dDownloaded() {
        assertThat(jobs.get("security"))
                .containsSubsequence("$PWD/.cache/trivy:/cache", "aquasecurity/trivy-action@", "cache: false")
                .doesNotContain("cache-dir:");
    }

    /** `zap-api` is not a required check, so the required one has to fail with it. */
    @Test
    void theApiScanStillGatesTheMergeThroughZap() {
        assertThat(jobs.get("zap")).containsSubsequence("zaproxy/action-baseline@", "wait-for-jobs.sh zap-api");
        assertThat(jobs.get("zap-api")).contains("zap-api-scan.py -t").contains("exit \"$status\"");
    }

    /** A cache key is written once. A job that resolves little must not be the one that writes it. */
    @Test
    void onlyTheIntegrationJobSavesTheMavenCache() {
        List<String> writers = jobs.entrySet().stream()
                .filter(job -> job.getValue().contains("cache: maven"))
                .filter(job -> !job.getValue().contains("cache-read-only: true"))
                .map(Map.Entry::getKey)
                .toList();

        assertThat(writers).containsExactly("integration");
    }

    @Test
    void theDeadLetterTestsDoNotSleepThroughTheProductionRetryInterval() throws IOException {
        assertThat(Files.readString(Path.of("src/main/resources/application-full.properties")))
                .contains("ledger.audit.retry-interval=1s");
        assertThat(Files.readString(INTEGRATION_BASE)).contains("ledger.audit.retry-interval");
    }

    /** Some hosted runners hold 127.0.0.2:443, and a wildcard bind collides with it. */
    @Test
    void nothingPublishesThePrivilegedPortsOnEveryInterface() throws IOException {
        assertThat(Files.readString(Path.of("docker/docker-compose.yml")))
                .contains("\"127.0.0.1:${TINY_LEDGER_HTTPS_PORT:-443}:443\"")
                .contains("\"127.0.0.1:${TINY_LEDGER_HTTP_PORT:-80}:80\"");
        assertThat(Files.readString(Path.of("scripts/k8s/kind-config.yaml")))
                .containsPattern("hostPort: 80\\s+listenAddress: 127.0.0.1")
                .containsPattern("hostPort: 443\\s+listenAddress: 127.0.0.1");
    }

    @Test
    void theIntegrationContainersStartTogether() throws IOException {
        String base = Files.readString(INTEGRATION_BASE);

        assertThat(base)
                .contains("Startables.deepStart(POSTGRES, REDIS, KAFKA, KEYCLOAK).join()")
                .doesNotContain(".start();");
    }

    private List<String> jobsContaining(String text) {
        return jobs.entrySet().stream()
                .filter(job -> job.getValue().contains(text))
                .map(Map.Entry::getKey)
                .toList();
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
