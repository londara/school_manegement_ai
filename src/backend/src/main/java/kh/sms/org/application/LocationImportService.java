package kh.sms.org.application;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import kh.sms.audit.AuditEntry;
import kh.sms.audit.AuditService;
import kh.sms.shared.error.ApiException;
import kh.sms.shared.error.ErrorCode;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.error.FieldViolation;
import kh.sms.shared.security.AccessGuard;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 국가 지명 파일(CSV) 가져오기: 군·면 추가/수정. 오류가 하나라도 있으면 아무것도 저장하지 않는다.
 * Imports the national gazetteer (CSV): adds or updates districts and communes. If any row is wrong,
 * nothing is saved and every bad row is reported (all-or-nothing).
 *
 * <p>CSV header: {@code level,code,parent_code,name_kh,name_en}; level is DISTRICT (code 4, parent = province
 * code) or COMMUNE (code 6, parent = district code). Districts must come before their communes.
 * Synchronous for now — moves to a background job with the jobs module in Sprint 2 (API-LOC-04).
 */
// req: FR-ADM-008, API-LOC-04, NFR-SEC-INPUT
@Service
public class LocationImportService {

    static final int MAX_ROWS = 20_000;
    private static final Pattern DISTRICT_CODE = Pattern.compile("^[0-9]{4}$");
    private static final Pattern COMMUNE_CODE = Pattern.compile("^[0-9]{6}$");

    /**
     * 가져오기 결과.
     * Import result.
     *
     * @param districts districts added or updated
     * @param communes  communes added or updated
     */
    public record Result(int districts, int communes) {
    }

    private record Row(int number, String level, String code, String parent, String nameKh, String nameEn) {
    }

    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final ReferenceService reference;
    private final AuditService audit;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc      JDBC client
     * @param guard     access guard
     * @param reference reference data (cache eviction)
     * @param audit     audit log
     */
    public LocationImportService(JdbcClient jdbc, AccessGuard guard, ReferenceService reference, AuditService audit) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.reference = reference;
        this.audit = audit;
    }

    /**
     * CSV 를 가져온다.
     * Imports the CSV.
     *
     * @param csv CSV text (UTF-8)
     * @return counts
     */
    // req: API-LOC-04
    @Transactional
    public Result importCsv(String csv) {
        guard.require("SYSTEM_ADMIN");
        List<Row> rows = parse(csv);
        List<FieldViolation> errors = new ArrayList<>();
        Map<String, Long> provinces = new HashMap<>();
        jdbc.sql("select code, id from provinces").query((rs, n) -> provinces.put(rs.getString(1), rs.getLong(2))).list();
        Map<String, Long> districts = new HashMap<>();
        jdbc.sql("select code, id from districts").query((rs, n) -> districts.put(rs.getString(1), rs.getLong(2))).list();

        int districtCount = 0;
        int communeCount = 0;
        for (Row r : rows) {
            String prefix = "rows[" + r.number() + "].";
            if (r.nameKh().isBlank() || r.nameEn().isBlank()) {
                errors.add(FieldViolation.of(prefix + (r.nameKh().isBlank() ? "nameKh" : "nameEn"),
                        FieldErrorCode.REQUIRED));
                continue;
            }
            if ("DISTRICT".equals(r.level())) {
                Long provinceId = provinces.get(r.parent());
                if (!DISTRICT_CODE.matcher(r.code()).matches() || provinceId == null) {
                    errors.add(FieldViolation.of(prefix + (provinceId == null ? "parentCode" : "code"),
                            FieldErrorCode.INVALID_VALUE));
                    continue;
                }
                districts.put(r.code(), upsert("districts", "province_id", provinceId, r));
                districtCount++;
            } else if ("COMMUNE".equals(r.level())) {
                Long districtId = districts.get(r.parent());
                if (!COMMUNE_CODE.matcher(r.code()).matches() || districtId == null) {
                    errors.add(FieldViolation.of(prefix + (districtId == null ? "parentCode" : "code"),
                            FieldErrorCode.INVALID_VALUE));
                    continue;
                }
                upsert("communes", "district_id", districtId, r);
                communeCount++;
            } else {
                errors.add(FieldViolation.of(prefix + "level", FieldErrorCode.INVALID_VALUE));
            }
        }
        if (!errors.isEmpty()) {
            // all-or-nothing: the exception rolls back every row written above
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(),
                    errors.subList(0, Math.min(errors.size(), 200)), Map.of());
        }
        audit.record(AuditEntry.of("IMPORT", "locations", null, null, null,
                Map.of("districts", districtCount, "communes", communeCount)));
        reference.evictLocations();
        return new Result(districtCount, communeCount);
    }

    private long upsert(String table, String parentColumn, long parentId, Row r) {
        Long existing = jdbc.sql("select id from " + table + " where code = ?").param(r.code())
                .query(Long.class).optional().orElse(null);
        if (existing != null) {
            jdbc.sql("update " + table + " set " + parentColumn + " = ?, name_kh = ?, name_en = ? where id = ?")
                    .param(parentId).param(r.nameKh()).param(r.nameEn()).param(existing).update();
            return existing;
        }
        jdbc.sql("insert into " + table + " (" + parentColumn + ", code, name_kh, name_en) values (?, ?, ?, ?)")
                .param(parentId).param(r.code()).param(r.nameKh()).param(r.nameEn()).update();
        return jdbc.sql("select id from " + table + " where code = ?").param(r.code()).query(Long.class).single();
    }

    private static List<Row> parse(String csv) {
        if (csv == null || csv.isBlank()) {
            throw invalidFile();
        }
        String[] lines = csv.replace("\r\n", "\n").replace('\r', '\n').split("\n");
        if (lines.length - 1 > MAX_ROWS) {
            throw invalidFile();
        }
        List<String> header = split(lines[0].replace("﻿", ""));
        if (!header.equals(List.of("level", "code", "parent_code", "name_kh", "name_en"))) {
            throw invalidFile();
        }
        List<Row> rows = new ArrayList<>();
        for (int i = 1; i < lines.length; i++) {
            if (lines[i].isBlank()) {
                continue;
            }
            List<String> cells = split(lines[i]);
            if (cells.size() != 5) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(),
                        List.of(FieldViolation.of("rows[" + i + "]", FieldErrorCode.INVALID_FORMAT)), Map.of());
            }
            rows.add(new Row(i, cells.get(0).trim().toUpperCase(java.util.Locale.ROOT), cells.get(1).trim(),
                    cells.get(2).trim(), cells.get(3).trim(), cells.get(4).trim()));
        }
        return rows;
    }

    private static ApiException invalidFile() {
        return new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(),
                List.of(FieldViolation.of("file", FieldErrorCode.INVALID_FORMAT)), Map.of());
    }

    /** CSV 한 줄 나누기 (따옴표 지원). Splits one CSV line; supports quoted cells. */
    static List<String> split(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quoted) {
                if (c == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    cell.append('"');
                    i++;
                } else if (c == '"') {
                    quoted = false;
                } else {
                    cell.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                out.add(cell.toString());
                cell.setLength(0);
            } else {
                cell.append(c);
            }
        }
        out.add(cell.toString());
        return out;
    }
}
