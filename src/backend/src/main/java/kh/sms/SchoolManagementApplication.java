package kh.sms;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * 학교 관리 시스템 백엔드 진입점.
 * Entry point of the School Management System backend.
 *
 * <p>One code base runs as two process types (architecture-overview §1):
 * the {@code api} profile serves HTTP, the {@code worker} profile runs background jobs.
 */
// req: CONST-TECH-01 — ADR-001
@SpringBootApplication
@ConfigurationPropertiesScan
public class SchoolManagementApplication {

    /**
     * 애플리케이션을 시작한다.
     * Starts the application.
     *
     * @param args command-line arguments
     */
    // req: CONST-TECH-01
    public static void main(String[] args) {
        SpringApplication.run(SchoolManagementApplication.class, args);
    }
}
