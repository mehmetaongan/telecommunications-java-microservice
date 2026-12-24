package demo.telekom.subscription;

import org.springframework.dao.OptimisticLockingFailureException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.*;

@Testcontainers
@SpringBootTest
class SubscriptionRollbackTests {
    // QA-02: two independent transactions read the same initial value.
    @Test
    void rejectsStaleWrite(@Autowired CustomerService customers,
                                 @Autowired org.springframework.transaction.PlatformTransactionManager manager) {
        var id = customers.create("INITIAL").id();
        var outer = new org.springframework.transaction.support.TransactionTemplate(manager);
        var inner = new org.springframework.transaction.support.TransactionTemplate(manager);
        inner.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        assertThatThrownBy(() -> outer.executeWithoutResult(first -> {
            assertThat(customers.get(id).alias()).isEqualTo("INITIAL");
            inner.executeWithoutResult(second -> {
                assertThat(customers.get(id).alias()).isEqualTo("INITIAL");
                customers.update(id, "FIRST_COMMIT");
            });
            customers.update(id, "STALE_WRITE");
        })).isInstanceOf(OptimisticLockingFailureException.class);
        assertThat(customers.get(id).alias()).isEqualTo("FIRST_COMMIT");
    }
    @Container
    static final PostgreSQLContainer db = new PostgreSQLContainer("postgres:17")
            .withDatabaseName("subscription").withUsername("subscription_app").withPassword("demo_subscription");

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", db::getJdbcUrl);
    }

    // No test transaction. Observe the service transaction after the failing write.
    @Test
    void rollsBackEarlierWrites(@Autowired JdbcTemplate dbSql, @Autowired SubscriptionService service) {
        dbSql.execute("alter table subscriptions add constraint qa_fail check (line_code <> 'QA_ROLLBACK')");
        assertThatThrownBy(() -> service.create("QA_ROLLBACK", "DEMO_100"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("qa_fail");
        assertThat(dbSql.queryForObject("select count(*) from customers where alias = ?", Long.class,
                "DEMO_QA_ROLLBACK")).isZero();
        assertThat(dbSql.queryForObject("select count(*) from mobile_lines", Long.class)).isZero();
        assertThat(dbSql.queryForObject("select count(*) from subscriptions", Long.class)).isZero();
    }
}
