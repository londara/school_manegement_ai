package kh.sms.scores.domain;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import kh.sms.scores.domain.ResultCalculator.Band;
import kh.sms.scores.domain.ResultCalculator.Figures;
import kh.sms.scores.domain.ResultCalculator.IncompleteScoresException;
import kh.sms.scores.domain.ResultCalculator.Ranked;
import kh.sms.scores.domain.ResultCalculator.Settings;
import kh.sms.scores.domain.ResultCalculator.StudentMarks;
import kh.sms.scores.domain.ResultCalculator.SubjectRule;

/**
 * 공식 성적표 대조 (S5-T12).
 * Compares one official, hand-calculated score sheet with what the system calculates from the same scores: total,
 * average, percent, rank and mention per student. Reads a case folder (see {@code official-sheets/README.md}):
 * {@code case.properties}, {@code subjects.csv} (EXT-001), {@code mentions.csv} (EXT-002), {@code sheet.csv} and
 * optionally {@code decisions.csv} (differences the PM has decided to accept, each with a reason).
 *
 * <p>Only the arithmetic is compared ({@link ResultCalculator}, the same code the result job runs); the database,
 * the screens and the PDF are covered by the other tests.
 */
// req: S5-T12, S4-T10, EXT-001, EXT-002, FR-RES-001, BR-035..037
final class OfficialSheetComparison {

    /** Fields of a student line that are compared. */
    static final List<String> FIELDS = List.of("total", "average", "percent", "rank", "mention");

    /**
     * 차이 1건.
     * One difference between the official sheet and the system.
     *
     * @param student  student label on the sheet
     * @param field    total / average / percent / rank / mention / scores
     * @param official the sheet's value
     * @param system   the system's value
     * @param decision the PM's decision when accepted, else {@code null}
     */
    record Difference(String student, String field, String official, String system, String decision) {

        boolean open() {
            return decision == null;
        }
    }

    /**
     * 대조 결과.
     * Result of one case.
     *
     * @param name        case folder name
     * @param description from case.properties
     * @param students    students on the sheet
     * @param compared    values compared
     * @param differences differences (accepted and open)
     */
    record Result(String name, String description, int students, int compared, List<Difference> differences) {

        long open() {
            return differences.stream().filter(Difference::open).count();
        }
    }

    private OfficialSheetComparison() {
    }

    /**
     * 사례 폴더 대조.
     * Compares one case folder.
     *
     * @param folder case folder
     * @return the result
     * @throws IOException when a file cannot be read
     */
    static Result compare(Path folder) throws IOException {
        Properties props = new Properties();
        try (var reader = Files.newBufferedReader(folder.resolve("case.properties"), StandardCharsets.UTF_8)) {
            props.load(reader);
        }
        Settings settings = Settings.parse(props.getProperty("decimals"), props.getProperty("absent_as_zero"),
                props.getProperty("ties"), null, null);

        // EXT-001: the subjects of the sheet's grade, in the order of the sheet's columns
        List<Map<String, String>> subjectRows = csv(folder.resolve("subjects.csv"));
        Map<String, Long> subjectIds = new LinkedHashMap<>();
        List<SubjectRule> subjects = new ArrayList<>();
        for (Map<String, String> s : subjectRows) {
            long id = subjectIds.size() + 1L;
            subjectIds.put(s.get("code"), id);
            subjects.add(new SubjectRule(id, number(s.get("max")), number(s.get("coefficient")),
                    !"false".equalsIgnoreCase(s.getOrDefault("counted", "true").strip())));
        }
        // EXT-002: mention bands (percent of the maximum)
        List<Band> bands = new ArrayList<>();
        Map<Long, String> bandNames = new HashMap<>();
        for (Map<String, String> m : csv(folder.resolve("mentions.csv"))) {
            long id = bands.size() + 1L;
            bands.add(new Band(id, number(m.get("min_percent")), number(m.get("max_percent"))));
            bandNames.put(id, m.get("mention").strip());
        }
        // the sheet: one row per student, a column per subject code, then the official figures
        List<Map<String, String>> rows = csv(folder.resolve("sheet.csv"));
        Map<Long, String> labels = new LinkedHashMap<>();
        List<StudentMarks> marks = new ArrayList<>();
        for (Map<String, String> row : rows) {
            long enrollment = labels.size() + 1L;
            labels.put(enrollment, row.get("student"));
            Map<Long, BigDecimal> scores = new HashMap<>();
            Set<Long> absent = new HashSet<>();
            for (var subject : subjectIds.entrySet()) {
                String v = row.getOrDefault(subject.getKey(), "").strip();
                if (isAbsent(v)) {
                    absent.add(subject.getValue());
                } else if (!v.isEmpty()) {
                    scores.put(subject.getValue(), number(v));
                }
            }
            marks.add(new StudentMarks(enrollment, scores, absent));
        }
        Map<String, String> decisions = new HashMap<>();
        if (Files.exists(folder.resolve("decisions.csv"))) {
            for (Map<String, String> d : csv(folder.resolve("decisions.csv"))) {
                decisions.put(d.get("student") + "|" + d.get("field"), d.get("decision"));
            }
        }

        List<Difference> differences = new ArrayList<>();
        ResultCalculator calc = new ResultCalculator(settings);
        List<Ranked> ranked;
        try {
            List<Figures> figures = calc.period(subjects, marks);
            ranked = calc.rank(figures, bands);
        } catch (IncompleteScoresException e) {
            List<String> codes = new ArrayList<>(subjectIds.keySet());
            differences.add(new Difference("—", "scores", "complete sheet", "scores missing in "
                    + e.subjectIds().stream().map(id -> codes.get((int) (id - 1))).toList(), null));
            return new Result(folder.getFileName().toString(), props.getProperty("description", ""), rows.size(), 0,
                    differences);
        }
        int compared = 0;
        for (int i = 0; i < rows.size(); i++) {
            Map<String, String> row = rows.get(i);
            long enrollment = i + 1L;
            Ranked r = ranked.stream().filter(x -> x.enrollmentId() == enrollment).findFirst().orElseThrow();
            Map<String, String> system = Map.of(
                    "total", plain(r.total()),
                    "average", plain(r.average()),
                    "percent", plain(r.percent()),
                    "rank", String.valueOf(r.rank()),
                    "mention", r.mention() == null ? "" : bandNames.get(r.mention().id()));
            for (String field : FIELDS) {
                String official = row.getOrDefault(field, "").strip();
                if (official.isEmpty()) {
                    continue;   // the sheet does not show it
                }
                compared++;
                if (!same(field, official, system.get(field))) {
                    String label = labels.get(enrollment);
                    differences.add(new Difference(label, field, official, system.get(field),
                            decisions.get(label + "|" + field)));
                }
            }
        }
        return new Result(folder.getFileName().toString(), props.getProperty("description", ""), rows.size(), compared,
                differences);
    }

    /**
     * 결과 보고서 (Markdown).
     * The result as a Markdown report for the sprint log and the PM.
     *
     * @param r result
     * @return the report
     */
    static String report(Result r) {
        StringBuilder out = new StringBuilder();
        out.append("# Official sheet comparison — ").append(r.name()).append("\n\n");
        if (!r.description().isBlank()) {
            out.append(r.description()).append("\n\n");
        }
        out.append(String.format(Locale.ROOT, "%d students, %d values compared, %d differences (%d open, %d decided)%n%n",
                r.students(), r.compared(), r.differences().size(), r.open(), r.differences().size() - r.open()));
        if (!r.differences().isEmpty()) {
            out.append("| Student | Field | Official | System | PM decision |\n|---|---|---|---|---|\n");
            for (Difference d : r.differences()) {
                out.append("| ").append(d.student()).append(" | ").append(d.field()).append(" | ").append(d.official())
                        .append(" | ").append(d.system()).append(" | ")
                        .append(d.decision() == null ? "**open**" : d.decision()).append(" |\n");
            }
        }
        return out.toString();
    }

    // ------------------------------------------------------------------------------------------------

    private static boolean isAbsent(String v) {
        String s = v.strip().toLowerCase(Locale.ROOT);
        return s.equals("a") || s.equals("abs") || s.equals("អ") || s.equals("អវត្តមាន");
    }

    /** Numbers compare by value (14.5 = 14.50); Khmer digits on the sheet are read as Western digits. */
    private static boolean same(String field, String official, String system) {
        if ("mention".equals(field)) {
            return official.strip().equalsIgnoreCase(system == null ? "" : system.strip());
        }
        try {
            return number(official).compareTo(number(system)) == 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    static BigDecimal number(String text) {
        StringBuilder s = new StringBuilder();
        for (char c : text.strip().toCharArray()) {
            s.append(c >= '០' && c <= '៩' ? (char) ('0' + (c - '០')) : c);
        }
        return new BigDecimal(s.toString().replace(",", "."));
    }

    private static String plain(BigDecimal v) {
        return v == null ? "" : v.toPlainString();
    }

    /** A small CSV reader: UTF-8 (with or without BOM, as Excel's "CSV UTF-8" writes it), header row, quotes. */
    static List<Map<String, String>> csv(Path file) throws IOException {
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        List<Map<String, String>> rows = new ArrayList<>();
        if (lines.isEmpty()) {
            return rows;
        }
        List<String> header = split(lines.getFirst().replace("﻿", ""));
        for (String line : lines.subList(1, lines.size())) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            List<String> cells = split(line);
            Map<String, String> row = new LinkedHashMap<>();
            for (int i = 0; i < header.size(); i++) {
                row.put(header.get(i).strip(), i < cells.size() ? cells.get(i) : "");
            }
            rows.add(row);
        }
        return rows;
    }

    private static List<String> split(String line) {
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                if (quoted && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    cell.append('"');
                    i++;
                } else {
                    quoted = !quoted;
                }
            } else if (c == ',' && !quoted) {
                cells.add(cell.toString());
                cell.setLength(0);
            } else {
                cell.append(c);
            }
        }
        cells.add(cell.toString());
        return cells;
    }
}
