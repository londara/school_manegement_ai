package kh.sms.org.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * CSV 한 줄 나누기 테스트.
 * CSV line splitting (quoted cells, escaped quotes, empty last cell).
 */
// req: API-LOC-04, NFR-SEC-INPUT
class LocationCsvTest {

    @Test
    void splitHandlesQuotes() {
        assertThat(LocationImportService.split("a,\"b,c\",\"d\"\"e\",")).containsExactly("a", "b,c", "d\"e", "");
        assertThat(LocationImportService.split("DISTRICT,1201,12,ខណ្ឌ,Khan")).hasSize(5);
    }
}
