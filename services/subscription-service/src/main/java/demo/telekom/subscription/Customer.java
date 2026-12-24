package demo.telekom.subscription;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.util.UUID;

@Entity
@Table(name = "customers")
class Customer {
    @Id @GeneratedValue
    UUID id;
    @Version
    long version;
    String alias;

    protected Customer() {}

    Customer(String alias) {
        rename(alias);
    }

    void rename(String value) {
        if (value == null || value.isBlank() || value.length() > 64) {
            throw new IllegalArgumentException("Invalid customer alias");
        }
        alias = value;
    }
}
