package kh.sms.shared.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import kh.sms.shared.security.CurrentUser;
import kh.sms.shared.security.CurrentUserAuthentication;
import kh.sms.shared.security.RoleGrant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * RLS 세션 값: 시스템·익명·학교·군·도·전국.
 * Values passed to PostgreSQL for row-level security: system, anonymous, school / district / province, nationwide.
 */
// req: NFR-SEC-ACCESS (layer 3), ADR-004 §2.2 #1
class ScopeValuesTest {

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static void login(RoleGrant... roles) {
        CurrentUser user = new CurrentUser(42L, "u", List.of(roles), Set.of(), false, UUID.randomUUID());
        SecurityContextHolder.getContext().setAuthentication(new CurrentUserAuthentication(user));
    }

    @Test
    void anonymousSeesNothing() {
        assertThat(ScopedJpaTransactionManager.scopeValues()).containsExactly("", "", "", "", "", "");
    }

    @Test
    void systemScopeSeesEverything() {
        String[] values = SystemScope.run(ScopedJpaTransactionManager::scopeValues);
        assertThat(values[1]).isEqualTo("ALL");
        assertThat(SystemScope.active()).isFalse();
    }

    @Test
    void scopedUser() {
        login(new RoleGrant("TEACHER", "SCHOOL", 9L), new RoleGrant("TEACHER", "SCHOOL", 3L),
                new RoleGrant("DISTRICT_OFFICER", "DISTRICT", 5L), new RoleGrant("PROVINCE_OFFICER", "PROVINCE", 12L));
        assertThat(ScopedJpaTransactionManager.scopeValues()).containsExactly("42", "", "3,9", "5", "12", "");
    }

    @Test
    void parentsAndStudentsGetTheFamilyFlag() {
        login(new RoleGrant("PARENT", "SELF", null));
        assertThat(ScopedJpaTransactionManager.scopeValues()).containsExactly("42", "", "", "", "", "1");
        login(new RoleGrant("STUDENT", "SELF", null));
        assertThat(ScopedJpaTransactionManager.scopeValues()[5]).isEqualTo("1");
        // a teacher who is also a parent keeps the school scope and gets the family rows as well
        login(new RoleGrant("TEACHER", "SCHOOL", 3L), new RoleGrant("PARENT", "SELF", null));
        assertThat(ScopedJpaTransactionManager.scopeValues()).containsExactly("42", "", "3", "", "", "1");
    }

    @Test
    void nationwideUser() {
        login(new RoleGrant("MINISTRY_OFFICER", "NATIONAL", null));
        assertThat(ScopedJpaTransactionManager.scopeValues()).containsExactly("42", "ALL", "", "", "", "");
    }
}
