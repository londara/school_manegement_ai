package kh.sms.org.application;

import java.util.List;

/**
 * 고정 기준 데이터와 지역 목록 (캐시 값, JSON 직렬화).
 * Fixed reference data and location lists; these are the cached values (stored as JSON).
 */
// req: FR-ADM-008, API-LOC-01..03, API-REF-01..03, API §6.3
public final class ReferenceData {

    private ReferenceData() {
    }

    /**
     * 교육 단계.
     * Education level.
     *
     * @param id         ID
     * @param code       code
     * @param nameKh     Khmer name
     * @param nameEn     English name
     * @param firstGrade first grade
     * @param lastGrade  last grade
     */
    public record Level(String id, String code, String nameKh, String nameEn, int firstGrade, int lastGrade) {
    }

    /**
     * 학년.
     * Grade.
     *
     * @param id      grade number 1–12
     * @param levelId level ID
     * @param nameKh  Khmer name (Khmer digits)
     * @param nameEn  English name
     */
    public record Grade(String id, String levelId, String nameKh, String nameEn) {
    }

    /**
     * 계열 (고등).
     * Upper-secondary track.
     *
     * @param id     ID
     * @param code   code
     * @param nameKh Khmer name
     * @param nameEn English name
     */
    public record Track(String id, String code, String nameKh, String nameEn) {
    }

    /**
     * 기준 데이터 묶음.
     * All fixed reference data.
     *
     * @param levels levels
     * @param grades grades
     * @param tracks tracks
     */
    public record Bundle(List<Level> levels, List<Grade> grades, List<Track> tracks) {
    }

    /**
     * 지역 (도·군·면).
     * A location: province, district or commune.
     *
     * @param id       ID
     * @param parentId parent ID ({@code null} for provinces)
     * @param code     gazetteer code
     * @param nameKh   Khmer name
     * @param nameEn   English name
     */
    public record Place(String id, String parentId, String code, String nameKh, String nameEn) {
    }

    /**
     * 지역 목록 (캐시 값).
     * A list of locations (cache value).
     *
     * @param items locations
     */
    public record Places(List<Place> items) {
    }
}
