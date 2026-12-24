package demo.telekom.usage;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.util.UUID;

@Entity
class Quota {
    @Id
    private UUID subscriptionId;
    private String packageId;
    private int initialMb;
    private int remainingMb;

    int remainingMb() {
        return remainingMb;
    }
}
