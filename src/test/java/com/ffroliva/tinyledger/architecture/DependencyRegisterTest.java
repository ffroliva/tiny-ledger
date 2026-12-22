package com.ffroliva.tinyledger.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The register of accepted vulnerabilities cannot rot. It is a table in
 * {@code docs/security/dependency-management.md}; a row is an exception accepted for a stated time,
 * and this test is what makes the time real.
 *
 * <p>It fails when a row's review date has passed, when a row is missing a reason, a compensating
 * control or an owner, or when its review date is more than 90 days after it was opened. Renewing an
 * exception therefore needs a new row with a new reason: changing a date to make the build green is
 * visible in review and is not what the register is for. This is the same idea as the {@code until}
 * date on an OWASP suppression, applied to the one exception list that had none (stage 11d ceilings).
 *
 * <p>Time-dependent on purpose: it is the one test here that can turn red without a code change.
 */
class DependencyRegisterTest {

    private static final Path PAGE = Path.of("docs", "security", "dependency-management.md");
    private static final String SECTION = "## Accepted exceptions";
    private static final int COLUMNS = 8;
    private static final long MAX_DAYS = 90;

    private record Row(String id, List<String> cells) {
        String cell(int i) {
            return cells.get(i);
        }
    }

    @Test
    void everyRowHasAUniqueId() {
        List<String> ids = rows().stream().map(Row::id).toList();
        assertThat(ids).doesNotHaveDuplicates();
    }

    @Test
    void everyRowIsCompleteAndHasADateOrderedWithinNinetyDays() {
        for (Row row : rows()) {
            assertThat(row.cells()).as("%s has %d columns", row.id(), COLUMNS).hasSize(COLUMNS);
            for (int reason : new int[] {3, 4, 5}) {
                assertThat(row.cell(reason))
                        .as("%s column %d is not blank", row.id(), reason)
                        .isNotBlank();
            }
            LocalDate opened = LocalDate.parse(row.cell(6));
            LocalDate reviewBy = LocalDate.parse(row.cell(7));
            assertThat(ChronoUnit.DAYS.between(opened, reviewBy))
                    .as("%s: review date is after it was opened and at most %d days later", row.id(), MAX_DAYS)
                    .isBetween(1L, MAX_DAYS);
        }
    }

    @Test
    void noAcceptedExceptionIsPastItsReviewDate() {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        List<String> lapsed = new ArrayList<>();
        for (Row row : rows()) {
            if (LocalDate.parse(row.cell(7)).isBefore(today)) {
                lapsed.add(row.id() + " (review by " + row.cell(7) + ")");
            }
        }
        assertThat(lapsed)
                .as("exceptions past their review date: fix the finding, or add a NEW row with a new reason" + " in "
                        + PAGE)
                .isEmpty();
    }

    private static int indexOfHeading(List<String> lines) {
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).startsWith(SECTION)) {
                return i;
            }
        }
        return -1;
    }

    private static List<Row> rows() {
        List<String> lines;
        try {
            lines = Files.readAllLines(PAGE);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        int start = indexOfHeading(lines);
        assertThat(start).as("'%s' is present in %s", SECTION, PAGE).isNotNegative();
        List<Row> rows = new ArrayList<>();
        for (int i = start + 1; i < lines.size(); i++) {
            String line = lines.get(i).strip();
            if (line.startsWith("## ")) {
                break;
            }
            if (!line.startsWith("|") || line.startsWith("| ID ") || line.startsWith("|---")) {
                continue;
            }
            assertThat(line)
                    .as("a register row starts with its id, e.g. '| EX-001 |'")
                    .matches("^\\| EX-\\d+ \\|.*");
            List<String> cells = Arrays.stream(
                            line.substring(1, line.length() - 1).split("\\|"))
                    .map(String::strip)
                    .toList();
            rows.add(new Row(cells.get(0), cells));
        }
        return rows;
    }
}
