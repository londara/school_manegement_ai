package kh.sms.org.application;

import java.time.Duration;
import kh.sms.org.application.ReferenceData.Bundle;
import kh.sms.org.application.ReferenceData.Place;
import kh.sms.org.application.ReferenceData.Places;
import kh.sms.shared.cache.CacheSpec;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * 기준 데이터·지역 조회 (Redis 캐시 24시간, 변경 시 비움).
 * Reference data and locations, cached in Redis for 24 hours and cleared on change (API §6.3).
 */
// req: FR-ADM-008, API-LOC-01..03, API-REF-01..03, NFR-PERF-01, NFR-SCALE-05
@Service
public class ReferenceService {

    static final String REFERENCE = "reference";
    static final String PROVINCES = "provinces";
    static final String DISTRICTS = "districts";
    static final String COMMUNES = "communes";

    /** 캐시 정의. Cache definitions of this module. */
    @Configuration(proxyBeanMethods = false)
    static class Caches {
        @Bean
        CacheSpec referenceCache() {
            return new CacheSpec(REFERENCE, Duration.ofHours(24), Bundle.class);
        }

        @Bean
        CacheSpec provincesCache() {
            return new CacheSpec(PROVINCES, Duration.ofHours(24), Places.class);
        }

        @Bean
        CacheSpec districtsCache() {
            return new CacheSpec(DISTRICTS, Duration.ofHours(24), Places.class);
        }

        @Bean
        CacheSpec communesCache() {
            return new CacheSpec(COMMUNES, Duration.ofHours(24), Places.class);
        }
    }

    private final JdbcClient jdbc;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc JDBC client
     */
    public ReferenceService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 단계·학년·계열.
     * Levels, grades and tracks.
     *
     * @return the bundle
     */
    // req: API-REF-01..03
    @Cacheable(cacheNames = REFERENCE, key = "'all'")
    public Bundle reference() {
        return new Bundle(
                jdbc.sql("select id, code, name_kh, name_en, first_grade, last_grade from education_levels order by id")
                        .query((rs, n) -> new ReferenceData.Level(rs.getString(1), rs.getString(2), rs.getString(3),
                                rs.getString(4), rs.getInt(5), rs.getInt(6))).list(),
                jdbc.sql("select id, level_id, name_kh, name_en from grades order by id")
                        .query((rs, n) -> new ReferenceData.Grade(rs.getString(1), rs.getString(2), rs.getString(3),
                                rs.getString(4))).list(),
                jdbc.sql("select id, code, name_kh, name_en from tracks order by id")
                        .query((rs, n) -> new ReferenceData.Track(rs.getString(1), rs.getString(2), rs.getString(3),
                                rs.getString(4))).list());
    }

    /**
     * 도 목록.
     * Provinces.
     *
     * @return provinces
     */
    // req: API-LOC-01
    @Cacheable(cacheNames = PROVINCES, key = "'all'")
    public Places provinces() {
        return new Places(jdbc.sql("select id, code, name_kh, name_en from provinces order by code")
                .query((rs, n) -> new Place(rs.getString(1), null, rs.getString(2), rs.getString(3), rs.getString(4)))
                .list());
    }

    /**
     * 도의 군 목록.
     * Districts of a province.
     *
     * @param provinceId province ID
     * @return districts
     */
    // req: API-LOC-02
    @Cacheable(cacheNames = DISTRICTS, key = "#provinceId")
    public Places districts(long provinceId) {
        return new Places(jdbc.sql("select id, province_id, code, name_kh, name_en from districts where province_id = ?"
                        + " order by code")
                .param(provinceId)
                .query((rs, n) -> new Place(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5)))
                .list());
    }

    /**
     * 군의 면 목록.
     * Communes of a district.
     *
     * @param districtId district ID
     * @return communes
     */
    // req: API-LOC-03
    @Cacheable(cacheNames = COMMUNES, key = "#districtId")
    public Places communes(long districtId) {
        return new Places(jdbc.sql("select id, district_id, code, name_kh, name_en from communes where district_id = ?"
                        + " order by code")
                .param(districtId)
                .query((rs, n) -> new Place(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5)))
                .list());
    }

    /**
     * 지역 캐시 비우기 (가져오기 후).
     * Clears the location caches (after an import).
     */
    // req: API §6.3 (cleared when admin changes them)
    @Caching(evict = {
        @CacheEvict(cacheNames = DISTRICTS, allEntries = true),
        @CacheEvict(cacheNames = COMMUNES, allEntries = true)
    })
    public void evictLocations() {
        // annotations do the work
    }
}
