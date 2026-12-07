package kh.sms.shared.security;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 사용자가 접근할 수 있는 범위 (전국 또는 학교·구·도 목록).
 * Where a user may act: everywhere, or a set of schools / districts / provinces.
 *
 * @param all         nationwide (SYSTEM / NATIONAL role)
 * @param schoolIds   schools granted directly
 * @param districtIds districts granted
 * @param provinceIds provinces granted
 */
// req: BR-050, NFR-SEC-ACCESS (layer 2: scope)
public record AccessScope(boolean all, Set<Long> schoolIds, Set<Long> districtIds, Set<Long> provinceIds) {

    /** 아무 범위도 없음. No scope at all. */
    public static final AccessScope NONE = new AccessScope(false, Set.of(), Set.of(), Set.of());

    /** 전국 범위. Nationwide scope. */
    public static final AccessScope ALL = new AccessScope(true, Set.of(), Set.of(), Set.of());

    /**
     * 불변 복사.
     * Makes the sets immutable.
     */
    public AccessScope {
        schoolIds = Set.copyOf(schoolIds);
        districtIds = Set.copyOf(districtIds);
        provinceIds = Set.copyOf(provinceIds);
    }

    /**
     * 역할 목록으로 범위를 만든다.
     * Builds the scope from role grants.
     *
     * @param grants role grants
     * @return the combined scope
     */
    // req: BR-050
    public static AccessScope of(List<RoleGrant> grants) {
        Set<Long> schools = new HashSet<>();
        Set<Long> districts = new HashSet<>();
        Set<Long> provinces = new HashSet<>();
        for (RoleGrant g : grants) {
            if (g.nationwide()) {
                return ALL;
            }
            switch (g.scopeType()) {
                case "SCHOOL" -> schools.add(g.scopeId());
                case "DISTRICT" -> districts.add(g.scopeId());
                case "PROVINCE" -> provinces.add(g.scopeId());
                default -> {
                    // SELF: no organisational scope
                }
            }
        }
        return new AccessScope(false, schools, districts, provinces);
    }

    /**
     * 학교가 범위 안인지.
     * Tells whether a school is inside the scope.
     *
     * @param schoolId   school ID
     * @param districtId the school's district
     * @param provinceId the school's province
     * @return {@code true} when covered
     */
    // req: NFR-SEC-ACCESS
    public boolean covers(long schoolId, long districtId, long provinceId) {
        return all || schoolIds.contains(schoolId) || districtIds.contains(districtId)
                || provinceIds.contains(provinceId);
    }

    /**
     * 비었는지.
     * Tells whether nothing is covered.
     *
     * @return {@code true} when empty
     */
    public boolean isEmpty() {
        return !all && schoolIds.isEmpty() && districtIds.isEmpty() && provinceIds.isEmpty();
    }
}
