package com.ffroliva.tinyledger.architecture;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Disabled;
import org.junit.platform.commons.annotation.Testable;
import org.junit.platform.commons.support.AnnotationSupport;
import org.junit.platform.commons.support.HierarchyTraversalMode;

/**
 * Reads {@code docs/security/controls.md} for {@link ControlsRegisterTest} and {@link ControlsRegisterExpiry}.
 *
 * <p>It is strict about shape for one reason: a row that it cannot read must be a violation, never a row
 * that it skips. A register without open points is refused as well, so the day the last one is closed is
 * the day someone decides here what an empty table means.
 */
final class ControlsRegister {

    static final Path PAGE = Path.of("docs", "security", "controls.md");

    private static final Path TEST_ROOT = Path.of("src", "test", "java");
    private static final Path WORKFLOWS = Path.of(".github", "workflows");

    private static final Pattern SEPARATOR = Pattern.compile("\\|(-+\\|)+");
    private static final Pattern MENTION = Pattern.compile("TLC-\\d+|A\\.8\\.\\d+");
    private static final Pattern TEST_CITATION = Pattern.compile("`(\\w+)#(\\w+)`");
    private static final Pattern JOB_CITATION = Pattern.compile("`([a-z-]+\\.yml)#([\\w-]+)`");

    /** What Surefire and Failsafe run here; a class outside it is evidence that nothing produces. */
    private static final Pattern TEST_CLASS = Pattern.compile("\\w+(Test|IT)");

    private static final Set<String> SEVERITIES = Set.of("Low", "Medium", "High", "Critical");
    private static final Pattern DECISION = Pattern.compile("(Accept|Fix): .+");

    private enum Section {
        CONTROLS("## Controls", "A\\.8\\.\\d+", "Control", "Title", "What the service does", "Evidence"),
        OPEN_POINTS(
                "## Open points", "TLC-\\d{3}", "ID", "Open point", "Severity", "Reason", "Decision", "Decision ends");

        private final String heading;
        private final Pattern id;
        private final List<String> columns;

        Section(String heading, String id, String... columns) {
            this.heading = heading;
            this.id = Pattern.compile(id);
            this.columns = List.of(columns);
        }
    }

    private record Page(Map<Section, List<List<String>>> rows, List<String> problems) {}

    private ControlsRegister() {}

    /** Every rule, over the lines of one page. Empty means that the page is complete and its evidence exists. */
    static List<String> violations(List<String> lines) {
        Page page = parse(lines);
        List<String> found = new ArrayList<>(page.problems());
        Set<String> ids = new HashSet<>();
        page.rows().forEach((section, rows) -> {
            for (List<String> row : rows) {
                if (!ids.add(row.getFirst())) found.add(row.getFirst() + " has more than one row");
                found.addAll(rowProblems(section, row));
            }
        });
        // A row without its leading pipe still renders as a table row, and would not be read as one.
        MENTION.matcher(String.join("\n", lines))
                .results()
                .map(m -> m.group())
                .distinct()
                .filter(id -> !ids.contains(id))
                .forEach(id -> found.add(id + " is named on the page but has no row"));
        return found;
    }

    /** The open points whose decision ended before {@code today}, on a page without violations. */
    static List<String> expired(List<String> lines, LocalDate today) {
        return parse(lines).rows().get(Section.OPEN_POINTS).stream()
                .filter(row -> LocalDate.parse(row.getLast()).isBefore(today))
                .map(row -> row.getFirst() + ": the decision ended on " + row.getLast())
                .toList();
    }

    private static Page parse(List<String> lines) {
        Map<Section, List<List<String>>> rows = new EnumMap<>(Section.class);
        List<String> problems = new ArrayList<>();
        Section current = null;
        for (String raw : lines) {
            String line = raw.strip();
            if (line.startsWith("## ")) {
                current = sectionOf(line);
                if (current != null) rows.putIfAbsent(current, new ArrayList<>());
            } else if (line.startsWith("|")) {
                if (current == null) {
                    problems.add("table line outside the checked sections: " + line);
                } else if (!SEPARATOR.matcher(line).matches() && !cells(line).equals(current.columns)) {
                    rows.get(current).add(cells(line));
                }
            }
        }
        for (Section section : Section.values()) {
            if (!rows.containsKey(section)) {
                problems.add("section '" + section.heading + "' is missing");
            } else if (rows.get(section).isEmpty()) {
                problems.add("section '" + section.heading + "' has no row");
            }
        }
        return new Page(rows, problems);
    }

    private static Section sectionOf(String heading) {
        return Arrays.stream(Section.values())
                .filter(section -> section.heading.equals(heading))
                .findFirst()
                .orElse(null);
    }

    private static List<String> cells(String line) {
        List<String> parts =
                Arrays.stream(line.split("\\|", -1)).map(String::strip).toList();
        return parts.subList(1, Math.max(2, parts.size() - 1));
    }

    private static List<String> rowProblems(Section section, List<String> row) {
        String id = row.getFirst();
        if (!section.id.matcher(id).matches()) {
            return List.of("'" + id + "' is not an id of '" + section.heading + "'");
        }
        if (row.size() != section.columns.size()) {
            return List.of(id + " has " + row.size() + " columns instead of " + section.columns.size());
        }
        List<String> blank = new ArrayList<>();
        for (int i = 0; i < row.size(); i++) {
            if (row.get(i).isBlank()) blank.add(id + " has no " + section.columns.get(i));
        }
        if (!blank.isEmpty()) return blank;
        return section == Section.CONTROLS ? citationProblems(id, row.getLast()) : openPointProblems(id, row);
    }

    private static List<String> openPointProblems(String id, List<String> row) {
        List<String> found = new ArrayList<>();
        if (!SEVERITIES.contains(row.get(2))) {
            found.add(id + " has severity '" + row.get(2) + "', not one of Low, Medium, High, Critical");
        }
        if (!DECISION.matcher(row.get(4)).matches()) {
            found.add(id + " has decision '" + row.get(4) + "', which does not start with 'Accept: ' or 'Fix: '");
        }
        try {
            LocalDate.parse(row.getLast());
        } catch (DateTimeParseException e) {
            found.add(id + " has end date '" + row.getLast() + "', which is not a date as YYYY-MM-DD");
        }
        return found;
    }

    private static List<String> citationProblems(String id, String evidence) {
        List<String> found = new ArrayList<>();
        for (String citation : evidence.split(", ")) {
            Matcher test = TEST_CITATION.matcher(citation);
            Matcher job = JOB_CITATION.matcher(citation);
            String cites = id + " cites " + citation.replace("`", "") + ": ";
            if (test.matches()) {
                testProblem(test.group(1), test.group(2)).forEach(problem -> found.add(cites + problem));
            } else if (job.matches()) {
                jobProblem(job.group(1), job.group(2)).forEach(problem -> found.add(cites + problem));
            } else {
                found.add(id + " cites '" + citation + "': expected `TestClass#method` or `workflow.yml#job`");
            }
        }
        return found;
    }

    private static List<String> testProblem(String className, String method) {
        if (!TEST_CLASS.matcher(className).matches()) return List.of("no build runs a class with that name");
        List<Path> files;
        try (Stream<Path> tree = Files.walk(TEST_ROOT)) {
            files = tree.filter(file -> file.endsWith(className + ".java")).toList();
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + TEST_ROOT, e);
        }
        if (files.size() != 1) return List.of(files.size() + " test classes have that name");
        return runs(load(files.getFirst()), method) ? List.of() : List.of("no such test method, or it is disabled");
    }

    /** Compiled classes, not source text: a commented-out test and a helper method are not evidence. */
    private static boolean runs(Class<?> type, String method) {
        return !AnnotationSupport.isAnnotated(type, Disabled.class)
                && AnnotationSupport.findAnnotatedMethods(type, Testable.class, HierarchyTraversalMode.TOP_DOWN)
                        .stream()
                        .anyMatch(m -> m.getName().equals(method) && !AnnotationSupport.isAnnotated(m, Disabled.class));
    }

    private static Class<?> load(Path file) {
        String name =
                TEST_ROOT.relativize(file).toString().replaceAll("\\.java$", "").replaceAll("[/\\\\]", ".");
        try {
            // Not initialised: the static block of an integration test base class starts containers.
            return Class.forName(name, false, ControlsRegister.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(file + " is not compiled as " + name, e);
        }
    }

    private static List<String> jobProblem(String workflow, String job) {
        Path file = WORKFLOWS.resolve(workflow);
        if (!Files.exists(file)) return List.of("no such workflow");
        return WorkflowGovernanceTest.jobs(WorkflowGovernanceTest.readLines(file)).stream()
                        .anyMatch(j -> j.name().equals(job))
                ? List.of()
                : List.of("no such job");
    }
}
