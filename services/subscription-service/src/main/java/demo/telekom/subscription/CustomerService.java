package demo.telekom.subscription;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

interface CustomerRepository extends JpaRepository<Customer, UUID> {}

@Service
@Transactional
public class CustomerService {
    public record Profile(UUID id, String alias) {}
    private final CustomerRepository customers;

    CustomerService(CustomerRepository customers) {
        this.customers = customers;
    }

    public Profile create(String alias) {
        Customer row = customers.saveAndFlush(new Customer(alias));
        return new Profile(row.id, row.alias);
    }

    public Profile get(UUID id) {
        return new Profile(id, customers.findById(id).orElseThrow().alias);
    }

    public Profile update(UUID id, String alias) {
        customers.findById(id).orElseThrow().rename(alias);
        return new Profile(id, alias);
    }

    public void delete(UUID id) {
        customers.delete(customers.findById(id).orElseThrow());
        customers.flush();
    }
}
