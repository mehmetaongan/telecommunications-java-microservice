package demo.telekom.subscription;

import org.junit.jupiter.api.Test;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
class SubscriptionApplicationTests {
    @Autowired CustomerService customers;
    @Autowired TariffService tariffs;
    @Autowired SubscriptionService subscriptions;
    @Autowired LineService lines;

    @Test
    void manageCustomersAndTransferLine() {
        var first = customers.create("DEMO_A");
        var second = customers.create("DEMO_B");
        assertThat(customers.get(first.id())).isEqualTo(first);
        customers.update(first.id(), "DEMO_C");
        assertThat(customers.get(first.id()).alias()).isEqualTo("DEMO_C");
        lines.register("TEST_1", first.id());
        subscriptions.create("TEST_1", "DEMO_100");
        assertThat(lines.owner("TEST_1")).contains(first.id());
        lines.transfer("TEST_1", second.id());
        assertThat(lines.owner("TEST_1")).contains(second.id());
        customers.delete(first.id());
        assertThatThrownBy(() -> customers.get(first.id())).isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void inactiveTariffDoesNotAffectExistingSubscription(@Autowired JdbcTemplate jdbc) {
        var id = subscriptions.create("TEST_2", "DEMO_100").subscriptionId();
        tariffs.setActive("DEMO_100", false);
        try {
            assertThat(tariffs.available()).containsExactly(new TariffService.PackageInfo("DEMO_1024", 1024));
            assertThatThrownBy(() -> subscriptions.create("NEW", "DEMO_100"))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(lines.owner("NEW")).isEmpty();
            assertThat(subscriptions.getPackage(id).initialQuotaMb()).isEqualTo(100);
            assertThatThrownBy(() -> jdbc.update("""
                    update subscriptions set package_id = ?, initial_quota_mb = ? where id = ?
                    """, "DEMO_1024", 1024, id)).isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            tariffs.setActive("DEMO_100", true);
        }
    }

    @Test
    void rejectsShortUuidOnBothRoutes(@Autowired WebApplicationContext context) throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).build();
        for (String path : new String[]{"/subscriptions/{id}", "/internal/subscriptions/{id}/package"}) {
            mvc.perform(get(path, "1-1-1-1-1")).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        }
    }

    @Test
    void rejectsNonStringFields(@Autowired WebApplicationContext context) throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).build();
        for (String body : new String[]{
                "{\"lineCode\":639337053620132079,\"packageId\":\"DEMO_100\"}",
                "{\"lineCode\":true,\"packageId\":\"DEMO_100\"}",
                "{\"lineCode\":\"TEST_4\",\"packageId\":100}"}) {
            mvc.perform(post("/subscriptions").contentType("application/json").content(body))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        }
        assertThat(lines.owner("639337053620132079")).isEmpty();
    }

    @Test
    void subscriptionContract(@Autowired WebApplicationContext context, @Autowired JdbcTemplate jdbc) throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).build();
        String body = """
                {"lineCode":"TEST_3","packageId":"DEMO_1024"}
                """;
        mvc.perform(post("/subscriptions").contentType("application/json").content(body))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.subscriptionId").isString());
        UUID id = jdbc.queryForObject("select id from subscriptions where line_code = ?", UUID.class, "TEST_3");
        mvc.perform(get("/subscriptions/{id}", id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.lineCode").value("TEST_3"))
                .andExpect(jsonPath("$.packageId").value("DEMO_1024"));
        mvc.perform(get("/internal/subscriptions/{id}/package", id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.initialQuotaMb").value(1024))
                .andExpect(jsonPath("$.packageId").value("DEMO_1024"));
        mvc.perform(post("/subscriptions").contentType("application/json").content(body))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("LINE_ALREADY_EXISTS"));
        mvc.perform(get("/subscriptions/{id}", UUID.randomUUID())).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SUBSCRIPTION_NOT_FOUND"));
        mvc.perform(get("/internal/subscriptions/bad/package")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        for (String invalid : new String[]{"{}", body.replace("TEST_3", "bad"), body.replace("1024", "1"),
                body.replace("}", ",\"quota\":99}")}) {
            mvc.perform(post("/subscriptions").contentType("application/json").content(invalid))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        }
    }
    @Container
    static final PostgreSQLContainer db = new PostgreSQLContainer("postgres:17")
            .withDatabaseName("subscription").withUsername("subscription_app").withPassword("demo_subscription");

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", db::getJdbcUrl);
    }

    @Test
    void connectsAndMigrates(@Autowired JdbcTemplate jdbc) {
        assertThat(jdbc.queryForObject("select current_database()", String.class)).isEqualTo("subscription");
        assertThat(jdbc.queryForObject("select success from flyway_schema_history where version = ?",
                Boolean.class, "1")).isTrue();
    }
}
