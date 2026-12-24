package demo.telekom.usage;

import java.time.Duration;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
class SubscriptionClient {
    private final RestClient client;

    SubscriptionClient(@Value("${subscription.base-url}") String url) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(3));
        client = RestClient.builder().baseUrl(url).requestFactory(factory).build();
    }

    record Plan(String packageId, int initialQuotaMb) {}

    // Preserve the JSON token type so a fractional amount cannot be truncated to a valid quota.
    private record PackageResponse(String packageId, Object initialQuotaMb) {
        Plan validatedPlan() {
            if (initialQuotaMb instanceof Integer amount &&
                    (("DEMO_100".equals(packageId) && amount == 100)
                    || ("DEMO_1024".equals(packageId) && amount == 1024))) {
                return new Plan(packageId, amount);
            }
            throw UsageFailure.unavailable();
        }
    }

    Plan fetch(UUID id) {
        try {
            PackageResponse response = client.get().uri("/internal/subscriptions/{id}/package", id)
                    .retrieve().body(PackageResponse.class);
            if (response == null) {
                throw UsageFailure.unavailable();
            }
            return response.validatedPlan();
        } catch (HttpClientErrorException.NotFound ex) {
            throw new UsageFailure(404, "SUBSCRIPTION_NOT_FOUND", "Subscription not found.");
        } catch (RestClientException ex) {
            throw UsageFailure.unavailable();
        }
    }
}
