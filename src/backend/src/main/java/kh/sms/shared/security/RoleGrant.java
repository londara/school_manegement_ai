package kh.sms.shared.security;

/**
 * 사용자의 역할 하나와 그 범위.
 * One role of a user together with its scope.
 *
 * @param roleCode   role code, e.g. {@code TEACHER}
 * @param scopeType  SYSTEM, NATIONAL, PROVINCE, DISTRICT, SCHOOL or SELF
 * @param scopeId    school / district / province ID for those scope types, otherwise {@code null}
 */
// req: BR-050, API §4, DB design §4.4
public record RoleGrant(String roleCode, String scopeType, Long scopeId) {

    /**
     * 전국(전체) 범위인지.
     * Tells whether this grant covers everything (SYSTEM or NATIONAL scope).
     *
     * @return {@code true} for nationwide scope
     */
    public boolean nationwide() {
        return "SYSTEM".equals(scopeType) || "NATIONAL".equals(scopeType);
    }
}
