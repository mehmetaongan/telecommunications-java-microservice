package demo.telekom.usage;

import java.util.UUID;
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
class UsageRollbackTests {
    @Test
    void rejectsInconsistentPlan() throws Exception {
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            byte[] data = "{\"packageId\":\"DEMO_100\",\"initialQuotaMb\":1024}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, data.length);
            try (var out = exchange.getResponseBody()) { out.write(data); }
        });
        server.start();
        try {
            var client = new SubscriptionClient("http://127.0.0.1:" + server.getAddress().getPort());
            assertThatThrownBy(() -> client.fetch(UUID.randomUUID()))
                    .isInstanceOfSatisfying(UsageFailure.class, failure -> {
                        assertThat(failure.status).isEqualTo(503);
                        assertThat(failure.code).isEqualTo("SUBSCRIPTION_UNAVAILABLE");
                    });
        } finally {
            server.stop(0);
        }
    }
    @Container
    static final PostgreSQLContainer db = new PostgreSQLContainer("postgres:17")
            .withDatabaseName("usage").withUsername("usage_app").withPassword("demo_usage");

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", db::getJdbcUrl);
    }

    // No test transaction. Observe the service transaction after the failing write.
    @Test
    void rollsBackEarlierWrites(@Autowired JdbcTemplate dbSql, @Autowired UsageService service) {
        var id = UUID.randomUUID();
        var event = UUID.randomUUID();
        dbSql.update("insert into quota values (?, 'DEMO_100', 100, 100)", id);
        dbSql.execute("alter table usage_event add constraint qa_fail check (amount_mb <> 17)");
        assertThatThrownBy(() -> service.consume(id, event, 17))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("qa_fail");
        assertThat(service.balance(id)).isEqualTo(100);
        assertThat(service.history(id, null, 10).events()).isEmpty();
        assertThat(service.consume(id, event, 10).remainingMb()).isEqualTo(90);
    }
}
