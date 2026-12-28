package com.ffroliva.tinyledger.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * The register of controls in {@code docs/security/controls.md} names only evidence that exists, and
 * no entry can leave the check unseen.
 *
 * <p>The page and the fixtures below go through the same {@link ControlsRegister#violations}: one
 * fixture must score zero, every other one breaks a single thing and must be refused for it.
 *
 * <p>A passed end date is <em>not</em> a violation here, because it would turn an unrelated pull
 * request red. {@link ControlsRegisterExpiry} reports it on a schedule.
 */
class ControlsRegisterTest {

    private static final String GOOD = """
            # Controls

            ## Controls

            | Control | Title | What the service does | Evidence |
            |---|---|---|---|
            | A.8.8 | Management of technical vulnerabilities | Scans. | `DependencyRegisterTest#everyRowHasAUniqueId`, `ci.yml#security` |
            | A.8.24 | Use of cryptography | Hashes. | `MerkleTreeTest#aForgedLeafFailsVerification` |

            ## Open points

            | ID | Open point | Severity | Reason | Decision | Decision ends |
            |---|---|---|---|---|---|
            | TLC-001 | A hop is plaintext. | Medium | No mesh. | Accept: local use only. | 2027-03-31 |
            """;

    @Test
    void thePageSatisfiesEveryRule() throws IOException {
        assertThat(ControlsRegister.violations(Files.readAllLines(ControlsRegister.PAGE)))
                .as("violations in %s", ControlsRegister.PAGE)
                .isEmpty();
    }

    @Test
    void aCompleteRegisterIsAccepted() {
        assertThat(violations(GOOD)).isEmpty();
    }

    @ParameterizedTest(name = "{2}")
    @CsvSource(
            delimiter = ';',
            quoteCharacter = '"',
            value = {
                // Citations.
                "DependencyRegisterTest#every; NoSuchTest#every; A.8.8 cites NoSuchTest#everyRowHasAUniqueId: 0 test classes have that name",
                "#everyRowHasAUniqueId; #noSuchMethod; A.8.8 cites DependencyRegisterTest#noSuchMethod: no such test method",
                "#everyRowHasAUniqueId; #indexOfHeading; A.8.8 cites DependencyRegisterTest#indexOfHeading: no such test method",
                "MerkleTreeTest#aForgedLeafFailsVerification; EventStoreContract#any; A.8.24 cites EventStoreContract#any: no build runs a class with that name",
                "ci.yml#security; ci.yml#no-such-job; A.8.8 cites ci.yml#no-such-job: no such job",
                "ci.yml#security; ci.yml#push; A.8.8 cites ci.yml#push: no such job",
                "ci.yml#security; no-such.yml#security; A.8.8 cites no-such.yml#security: no such workflow",
                "`ci.yml#security`; the scans; A.8.8 cites 'the scans': expected `TestClass#method` or `workflow.yml#job`",
                "`MerkleTreeTest#aForgedLeafFailsVerification`; \"\"; A.8.24 has no Evidence",
                // Open points.
                "| Medium |; | |; TLC-001 has no Severity",
                "| Medium |; | Mild |; TLC-001 has severity 'Mild'",
                "| Accept: local use only. |; | |; TLC-001 has no Decision",
                "| Accept: local use only. |; | TBD |; TLC-001 has decision 'TBD'",
                "| No mesh. |; | |; TLC-001 has no Reason",
                "2027-03-31; \"\"; TLC-001 has no Decision ends",
                "2027-03-31; 2027-02-30; TLC-001 has end date '2027-02-30'",
                "2027-03-31; next spring; TLC-001 has end date 'next spring'",
                // Entries that would otherwise leave the check unseen.
                "## Controls; ## Measures; section '## Controls' is missing",
                "## Open points; ## Later; section '## Open points' is missing",
                "## Open points; ### Open points; section '## Open points' is missing",
                "| TLC-001 |; | TLC-1 |; 'TLC-1' is not an id of '## Open points'",
                "| A.8.24 |; | A.8.8 |; A.8.8 has more than one row",
                "| TLC-001 |; TLC-001 |; TLC-001 is named on the page but has no row",
                "| 2027-03-31 |; | 2027-03-31 | extra |; TLC-001 has 7 columns instead of 6",
            })
    void aBrokenRegisterIsRefused(String from, String to, String message) {
        assertThat(GOOD).as("the fixture still holds what this case replaces").contains(from);

        assertThat(violations(GOOD.replace(from, to)))
                .anySatisfy(v -> assertThat(v).startsWith(message));
    }

    @Test
    void aSectionWithoutRowsIsRefused() {
        String emptied =
                GOOD.lines().filter(line -> !line.startsWith("| TLC-")).reduce("", (page, line) -> page + line + "\n");

        assertThat(violations(emptied)).containsExactly("section '## Open points' has no row");
    }

    @Test
    void aTableOutsideTheTwoSectionsIsRefused() {
        assertThat(violations(GOOD + "\n## Notes\n\n| TLC-002 | Parked. |\n"))
                .contains("table line outside the checked sections: | TLC-002 | Parked. |");
    }

    @Test
    void aPassedEndDateIsReportedButIsNotAViolation() {
        List<String> page = GOOD.lines().toList();

        assertThat(violations(GOOD.replace("2027-03-31", "2020-01-31"))).isEmpty();
        assertThat(ControlsRegister.expired(page, LocalDate.of(2027, 3, 31))).isEmpty();
        assertThat(ControlsRegister.expired(page, LocalDate.of(2027, 4, 1)))
                .containsExactly("TLC-001: the decision ended on 2027-03-31");
    }

    private static List<String> violations(String page) {
        return ControlsRegister.violations(page.lines().toList());
    }
}
