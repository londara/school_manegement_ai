package kh.sms.shared.db;

import jakarta.persistence.EntityManagerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 범위 설정 트랜잭션 관리자 등록 (Spring Boot 기본 관리자 대체).
 * Registers the scope-setting transaction manager in place of Spring Boot's default.
 */
// req: NFR-SEC-ACCESS (layer 3)
@Configuration(proxyBeanMethods = false)
public class TransactionConfig {

    /**
     * 트랜잭션 관리자.
     * The transaction manager.
     *
     * @param emf          entity manager factory
     * @param databaseKind database kind
     * @return the transaction manager
     */
    @Bean(name = "transactionManager")
    public ScopedJpaTransactionManager transactionManager(EntityManagerFactory emf, DatabaseKind databaseKind) {
        return new ScopedJpaTransactionManager(emf, databaseKind);
    }
}
