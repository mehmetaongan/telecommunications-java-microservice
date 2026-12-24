package demo.telekom.subscription;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class CustomerTests {
    @Test
    void renameDoesNotOverwriteWithInvalidAlias() {
        var customer = new Customer("DEMO");
        assertThatThrownBy(() -> customer.rename(" ")).isInstanceOf(IllegalArgumentException.class);
        assertThat(customer.alias).isEqualTo("DEMO");
        customer.rename("TEST");
        assertThat(customer.alias).isEqualTo("TEST");
    }

    @Test
    void enforcesAliasLength() {
        assertThat(new Customer("A".repeat(64)).alias).hasSize(64);
        assertThatThrownBy(() -> new Customer("A".repeat(65))).isInstanceOf(IllegalArgumentException.class);
    }
}
