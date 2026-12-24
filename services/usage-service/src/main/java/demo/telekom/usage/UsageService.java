package demo.telekom.usage;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class UsageService {
    private final QuotaRepository quotas;
    private final SubscriptionClient subscriptions;
    private final TransactionTemplate transactions;
    private final JdbcClient sql;

    UsageService(QuotaRepository quotas, SubscriptionClient subscriptions, TransactionTemplate transactions,
                 JdbcClient sql) {
        this.quotas = quotas;
        this.subscriptions = subscriptions;
        this.transactions = transactions;
        this.sql = sql;
    }

    public record Event(UUID eventId, int amountMb, boolean accepted, int remainingMb, OffsetDateTime recordedAt) {}

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public int open(UUID id) {
        return quotas.findById(id).map(Quota::remainingMb).orElseGet(() -> {
            var plan = subscriptions.fetch(id);
            return transactions.execute(tx -> {
                quotas.openIfAbsent(id, plan.packageId(), plan.initialQuotaMb());
                return balance(id);
            });
        });
    }

    public int balance(UUID id) {
        return quotas.findById(id).orElseThrow(UsageFailure::missing).remainingMb();
    }

    @Transactional
    public Event consume(UUID id, UUID eventId, int amount) {
        if (amount <= 0 || eventId == null) {
            throw new UsageFailure(400, "INVALID_REQUEST", "An event ID and a positive amount in MB are required.");
        }
        // Lock the parent first so even the first request for an event is serialized.
        int before = quotas.findBySubscriptionId(id).orElseThrow(UsageFailure::missing).remainingMb();
        var previous = sql.sql("""
                SELECT event_id, amount_mb, accepted, remaining_mb, recorded_at FROM usage_event
                WHERE subscription_id = ? AND event_id = ?
                """).params(id, eventId).query(Event.class).optional();
        if (previous.isPresent()) {
            if (previous.get().amountMb() != amount) {
                throw new UsageFailure(409, "EVENT_AMOUNT_CONFLICT", "The amount for an existing event cannot change.");
            }
            return previous.get();
        }

        boolean accepted = quotas.debit(id, amount) == 1;
        // Return rejected events normally to commit the replayable decision before HTTP 422.
        return sql.sql("""
                INSERT INTO usage_event(subscription_id, event_id, amount_mb, accepted, remaining_mb)
                VALUES (?, ?, ?, ?, ?)
                RETURNING event_id, amount_mb, accepted, remaining_mb, recorded_at
                """).params(id, eventId, amount, accepted, accepted ? before - amount : before)
                .query(Event.class).single();
    }

    public record HistoryPage(List<Event> events, Long nextCursor) {}

    public HistoryPage history(UUID id, Long afterSequence, int limit) {
        if (limit < 1 || limit > 100 || (afterSequence != null && afterSequence < 0)) {
            throw new IllegalArgumentException("Page size must be between 1 and 100 and the cursor must be nonnegative.");
        }
        record Entry(long sequence, Event event) {}
        var rows = sql.sql("""
                SELECT history_seq, event_id, amount_mb, accepted, remaining_mb, recorded_at
                FROM usage_event WHERE subscription_id = ? AND history_seq > ?
                ORDER BY history_seq LIMIT ?
                """).params(id, afterSequence == null ? 0L : afterSequence, limit + 1)
                .query((rs, row) -> new Entry(rs.getLong("history_seq"),
                        new Event(rs.getObject("event_id", UUID.class), rs.getInt("amount_mb"),
                                rs.getBoolean("accepted"), rs.getInt("remaining_mb"),
                                rs.getObject("recorded_at", OffsetDateTime.class))))
                .list();
        Long next = rows.size() > limit ? rows.get(limit - 1).sequence() : null;
        return new HistoryPage(rows.stream().limit(limit).map(Entry::event).toList(), next);
    }
}
