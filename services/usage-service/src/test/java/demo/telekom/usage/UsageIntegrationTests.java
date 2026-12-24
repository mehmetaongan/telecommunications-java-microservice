package demo.telekom.usage;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.*;
import static java.util.UUID.randomUUID;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class UsageIntegrationTests {
    @Container
    static final PostgreSQLContainer db = new PostgreSQLContainer("postgres:17")
            .withDatabaseName("usage").withUsername("usage_app").withPassword("demo_usage");

    static final AtomicInteger requests = new AtomicInteger();
    static final UUID missing = randomUUID();
    static final UUID unavailable = randomUUID();
    static final UUID mismatchedSmall = randomUUID();
    static final UUID mismatchedLarge = randomUUID();
    static HttpServer stub;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) throws IOException {
        registry.add("spring.datasource.url", db::getJdbcUrl);
        stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        stub.createContext("/internal/subscriptions/", exchange -> {
            try (exchange) {
                requests.incrementAndGet();
                var path = exchange.getRequestURI().getPath();
                int status = path.contains(missing.toString()) ? 404 :
                        path.contains(unavailable.toString()) ? 503 : 200;
                String code = path.contains(mismatchedLarge.toString()) ? "DEMO_1024" : "DEMO_100";
                int amount = path.contains(mismatchedSmall.toString()) ? 1024 : 100;
                byte[] body = ("{\"packageId\":\"" + code + "\",\"initialQuotaMb\":" + amount + "}")
                        .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        stub.start();
        registry.add("subscription.base-url", () -> "http://127.0.0.1:" + stub.getAddress().getPort());
    }

    @AfterAll
    static void stop() {
        if (stub != null) stub.stop(0);
    }

    @Autowired UsageService service;
    @Autowired JdbcTemplate jdbc;
    @LocalServerPort int port;

    @Test
    void failedLookupNeverCreatesQuota() {
        for (UUID id : List.of(missing, unavailable)) {
            assertThatThrownBy(() -> service.open(id)).isInstanceOfSatisfying(UsageFailure.class,
                    e -> assertThat(e.status).isEqualTo(id.equals(missing) ? 404 : 503));
            assertThatThrownBy(() -> service.balance(id)).isInstanceOf(UsageFailure.class);
        }
    }

    @Test
    void inconsistentPackagesReturn503WithoutWritingQuota() {
        var client = RestClient.create("http://127.0.0.1:" + port + "/subscriptions");
        for (UUID id : List.of(mismatchedSmall, mismatchedLarge)) {
            client.put().uri("/{id}/quota", id).exchange((req, response) -> {
                assertThat(response.getStatusCode().value()).isEqualTo(503);
                assertThat(response.bodyTo(String.class)).contains("SUBSCRIPTION_UNAVAILABLE");
                return null;
            });
            assertThat(jdbc.queryForObject("select count(*) from quota where subscription_id = ?",
                    Integer.class, id)).isZero();
        }
    }

    @Test
    void pagesHistoryWithGapsAndNewEventsWithoutSkippingOrRepeating() {
        UUID id = randomUUID(), other = randomUUID();
        service.open(id);
        service.open(other);
        assertThat(service.history(id, null, 100).events()).isEmpty();
        var first = service.consume(id, randomUUID(), 50);
        service.consume(other, randomUUID(), 1);
        var second = service.consume(id, randomUUID(), 60);
        var third = service.consume(id, randomUUID(), 20);
        var page = service.history(id, null, 2);
        assertThat(page.events()).containsExactly(first, second);
        assertThat(page.nextCursor()).isNotNull();
        var fourth = service.consume(id, randomUUID(), 5);
        var last = service.history(id, page.nextCursor(), 2);
        assertThat(last.events()).containsExactly(third, fourth);
        assertThat(last.nextCursor()).isNull();
        assertThatIllegalArgumentException().isThrownBy(() -> service.history(id, null, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> service.history(id, null, 101));
        assertThatIllegalArgumentException().isThrownBy(() -> service.history(id, -1L, 1));
    }

    @Test
    void replayKeepsOriginalDecisionAndBalance() {
        UUID id = randomUUID(), event = randomUUID(), denied = randomUUID();
        assertThat(service.open(id)).isEqualTo(100);
        int calls = requests.get();
        var accepted = service.consume(id, event, 40);
        var rejected = service.consume(id, denied, 80);
        assertThat(rejected.accepted()).isFalse();
        service.consume(id, randomUUID(), 10);
        assertThat(service.consume(id, event, 40)).isEqualTo(accepted);
        assertThat(service.consume(id, denied, 80)).isEqualTo(rejected);
        assertThat(service.open(id)).isEqualTo(50);
        assertThat(requests.get()).isEqualTo(calls);
        assertThat(service.history(id, null, 10).events()).hasSize(3).startsWith(accepted, rejected);
        UUID other = randomUUID();
        service.open(other);
        assertThat(service.consume(other, event, 1).remainingMb()).isEqualTo(99);
    }

    @Test
    void concurrentDistinctEventsCannotOverdraw() throws Exception {
        UUID id = randomUUID();
        service.open(id);
        var results = race(2, () -> service.consume(id, randomUUID(), 80));
        assertThat(results).extracting(UsageService.Event::accepted).containsExactlyInAnyOrder(true, false);
        assertThat(service.balance(id)).isEqualTo(20);
        assertThat(service.history(id, null, 10).events()).hasSize(2);
    }

    @Test
    void concurrentDuplicatesDebitExactlyOnce() throws Exception {
        UUID id = randomUUID(), event = randomUUID();
        assertThat(race(4, () -> service.open(id))).containsOnly(100);
        var results = race(20, () -> service.consume(id, event, 10));
        assertThat(results).containsOnly(results.getFirst());
        assertThat(service.balance(id)).isEqualTo(90);
        assertThat(service.history(id, null, 10).events()).containsExactly(results.getFirst());
        assertThat(jdbc.queryForObject("select count(*) from usage_event where subscription_id = ?",
                Integer.class, id)).isEqualTo(1);
    }

    private <T> List<T> race(int count, Supplier<T> operation) throws Exception {
        var barrier = new CyclicBarrier(count);
        try (var pool = Executors.newFixedThreadPool(count)) {
            var futures = IntStream.range(0, count).mapToObj(i -> pool.submit(() -> {
                barrier.await(15, TimeUnit.SECONDS);
                return operation.get();
            })).toList();
            var results = new java.util.ArrayList<T>();
            for (var future : futures) results.add(future.get(30, TimeUnit.SECONDS));
            return results;
        }
    }

    @Test
    void databaseRejectsInvalidAmountsAndBalances() {
        UUID id = randomUUID();
        service.open(id);
        assertThatThrownBy(() -> jdbc.update("update quota set remaining_mb = -1 where subscription_id = ?", id))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("""
                insert into usage_event(subscription_id, event_id, amount_mb, accepted, remaining_mb)
                values (?, ?, 0, true, 100)
                """, id, randomUUID())).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void rejectsNonCanonicalUuidsBeforeLookingUpQuota() {
        var client = RestClient.create("http://127.0.0.1:" + port + "/subscriptions");
        String shortened = "/1-1-1-1-1";
        assertInvalid(client.get().uri(shortened + "/balance"));
        assertInvalid(client.put().uri(shortened + "/quota"));
        assertInvalid(client.post().uri(shortened + "/consumptions").header("Content-Type", "application/json")
                .body("{\"eventId\":\"" + randomUUID() + "\",\"amountMb\":1}"));
        for (String invalid : List.of("1-1-1-1-1", "AAAAAAAAAAAAAAAAAAAAAA==", " " + randomUUID())) {
            assertInvalid(client.post().uri("/" + randomUUID() + "/consumptions")
                    .header("Content-Type", "application/json")
                    .body("{\"eventId\":\"" + invalid + "\",\"amountMb\":1}"));
        }
    }

    private void assertInvalid(RestClient.RequestHeadersSpec<?> request) {
        request.exchange((req, response) -> {
            assertThat(response.getStatusCode().value()).isEqualTo(400);
            assertThat(response.bodyTo(String.class)).contains("INVALID_REQUEST");
            return null;
        });
    }

    @Test
    void validatesHttpErrorsAndPersistsRejection() {
        UUID id = randomUUID(), event = randomUUID();
        var client = RestClient.create("http://127.0.0.1:" + port + "/subscriptions/" + id);
        service.open(id);
        for (String amount : List.of("0", "-1", "1.9", "\"10\"", "1000", "1000", "10")) {
            int expected = amount.equals("1000") ? 422 : amount.equals("10") ? 409 : 400;
            int status = client.post().uri("/consumptions").header("Content-Type", "application/json")
                    .body("{\"eventId\":\"" + event + "\",\"amountMb\":" + amount + "}")
                    .exchange((request, response) -> response.getStatusCode().value());
            assertThat(status).as(amount).isEqualTo(expected);
        }
        assertThat(service.history(id, null, 10).events()).hasSize(1);
        assertThat(service.balance(id)).isEqualTo(100);
    }
}
