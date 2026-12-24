package demo.telekom.subscription;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class SubscriptionService {
    public record Subscription(UUID subscriptionId, String lineCode, String packageId) {}
    static class Missing extends RuntimeException {}

    private final LineService lines;
    private final TariffService tariffs;
    private final JdbcTemplate jdbc;

    SubscriptionService(LineService lines, TariffService tariffs, JdbcTemplate jdbc) {
        this.lines = lines;
        this.tariffs = tariffs;
        this.jdbc = jdbc;
    }

    public Subscription create(String lineCode, String packageId) {
        var plan = tariffs.requireActive(packageId);
        lines.provision(lineCode);
        UUID id = UUID.randomUUID();
        if (jdbc.update("""
                insert into subscriptions(id, line_code, package_id, initial_quota_mb)
                values (?, ?, ?, ?) on conflict (line_code) do nothing
                """, id, lineCode, packageId, plan.initialQuotaMb()) == 0) {
            throw new LineService.LineConflict();
        }
        return new Subscription(id, lineCode, packageId);
    }

    public Subscription get(UUID id) {
        return jdbc.query("select line_code, package_id from subscriptions where id = ?",
                (rs, row) -> new Subscription(id, rs.getString(1), rs.getString(2)), id)
                .stream().findFirst().orElseThrow(Missing::new);
    }

    public TariffService.PackageInfo getPackage(UUID id) {
        return jdbc.query("select package_id, initial_quota_mb from subscriptions where id = ?",
                (rs, row) -> new TariffService.PackageInfo(rs.getString(1), rs.getInt(2)), id)
                .stream().findFirst().orElseThrow(Missing::new);
    }
}
