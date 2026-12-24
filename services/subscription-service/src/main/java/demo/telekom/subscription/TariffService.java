package demo.telekom.subscription;

import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class TariffService {
    public record PackageInfo(String packageId, int initialQuotaMb) {}
    private final JdbcTemplate jdbc;

    TariffService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<PackageInfo> available() {
        return jdbc.query("select package_id, initial_quota_mb from tariffs where active order by package_id",
                (rs, row) -> new PackageInfo(rs.getString(1), rs.getInt(2)));
    }

    public void setActive(String packageId, boolean active) {
        if (jdbc.update("update tariffs set active = ? where package_id = ?", active, packageId) == 0) {
            throw new IllegalArgumentException("Tariff not found");
        }
    }

    PackageInfo requireActive(String packageId) {
        return jdbc.query("""
                select package_id, initial_quota_mb from tariffs where package_id = ? and active for share
                """, (rs, row) -> new PackageInfo(rs.getString(1), rs.getInt(2)), packageId)
                .stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Tariff unavailable"));
    }
}
