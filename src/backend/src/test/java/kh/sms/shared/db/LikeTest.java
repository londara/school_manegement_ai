package kh.sms.shared.db;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * 검색어의 와일드카드가 글자 그대로 찾아지는지.
 * Search text is matched literally: its wildcards are escaped (review NT-03).
 */
// req: NT-03
class LikeTest {

    @Test
    void wildcardsInTheSearchTextAreEscaped() {
        assertThat(Like.contains("a_b")).isEqualTo("%a\\_b%");
        assertThat(Like.contains("50%")).isEqualTo("%50\\%%");
        assertThat(Like.contains("a\\b")).isEqualTo("%a\\\\b%");
    }

    @Test
    void plainTextIsOnlyWrapped() {
        assertThat(Like.contains("សាលា")).isEqualTo("%សាលា%");
        assertThat(Like.containsLower("Wat Phnom School")).isEqualTo("%wat phnom school%");
    }
}
