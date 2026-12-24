package demo.telekom.subscription;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class LineService {
    static final String CODE = "^[A-Z0-9_-]{1,32}$";
    static class LineConflict extends RuntimeException {}

    private final JdbcTemplate jdbc;
    private final CustomerService customers;

    LineService(JdbcTemplate jdbc, CustomerService customers) {
        this.jdbc = jdbc;
        this.customers = customers;
    }

    public Optional<UUID> owner(String code) {
        return jdbc.queryForList("select customer_id from mobile_lines where line_code = ?", UUID.class, code)
                .stream().findFirst();
    }

    public void register(String code, UUID customerId) {
        if (code == null || !code.matches(CODE)) {
            throw new IllegalArgumentException("Invalid line code");
        }
        // Bind input separately from SQL. The unique index resolves concurrent inserts.
        if (jdbc.update("""
                insert into mobile_lines(line_code, customer_id) values (?, ?)
                on conflict (line_code) do nothing
                """, code, customerId) == 0) {
            throw new LineConflict();
        }
    }

    public void transfer(String code, UUID customerId) {
        if (jdbc.update("update mobile_lines set customer_id = ? where line_code = ?", customerId, code) == 0) {
            throw new IllegalArgumentException("Line not found");
        }
    }

    void provision(String code) {
        if (owner(code).isEmpty()) {
            register(code, customers.create("DEMO_" + code).id());
        }
    }
}
