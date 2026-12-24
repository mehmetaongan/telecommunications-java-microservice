package demo.telekom.usage;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest
class UsageApplicationTests {
    @Container
    static final PostgreSQLContainer db = new PostgreSQLContainer("postgres:17")
            .withDatabaseName("usage").withUsername("usage_app").withPassword("demo_usage");

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", db::getJdbcUrl);
    }

    @Test
    void connectsAndMigrates(@Autowired JdbcTemplate jdbc) {
        assertThat(jdbc.queryForObject("select current_database()", String.class)).isEqualTo("usage");
        assertThat(jdbc.queryForObject("select success from flyway_schema_history where version = ?",
                Boolean.class, "1")).isTrue();
    }
}
