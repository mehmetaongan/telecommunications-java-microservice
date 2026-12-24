package demo.telekom.usage;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import jakarta.persistence.LockModeType;

interface QuotaRepository extends Repository<Quota, UUID> {
    Optional<Quota> findById(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Quota> findBySubscriptionId(UUID subscriptionId);

    @Modifying
    @Query(value = """
            INSERT INTO quota(subscription_id, package_id, initial_mb, remaining_mb)
            VALUES (:id, :packageId, :amount, :amount)
            ON CONFLICT (subscription_id) DO NOTHING
            """, nativeQuery = true)
    void openIfAbsent(UUID id, String packageId, int amount);

    @Modifying(clearAutomatically = true)
    @Query("""
            UPDATE Quota q SET q.remainingMb = q.remainingMb - :amount
            WHERE q.subscriptionId = :id AND q.remainingMb >= :amount
            """)
    int debit(UUID id, int amount);
}
