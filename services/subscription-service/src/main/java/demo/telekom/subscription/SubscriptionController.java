package demo.telekom.subscription;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;

@RestController
class SubscriptionController {
    record CreateSubscription(@NotNull @Pattern(regexp = LineService.CODE) String lineCode,
                              @NotNull @Pattern(regexp = "DEMO_1024|DEMO_100") String packageId) {}
    record ErrorResponse(String code, String message) {}

    private final SubscriptionService service;

    SubscriptionController(SubscriptionService service) {
        this.service = service;
    }

    @PostMapping("/subscriptions")
    @ResponseStatus(HttpStatus.CREATED)
    SubscriptionService.Subscription create(@Valid @RequestBody CreateSubscription request) {
        return service.create(request.lineCode(), request.packageId());
    }

    @GetMapping("/subscriptions/{subscriptionId}")
    SubscriptionService.Subscription get(@PathVariable String subscriptionId) {
        return service.get(parseId(subscriptionId));
    }

    @GetMapping("/internal/subscriptions/{subscriptionId}/package")
    TariffService.PackageInfo getPackage(@PathVariable String subscriptionId) {
        return service.getPackage(parseId(subscriptionId));
    }

    private static UUID parseId(String value) {
        UUID id = UUID.fromString(value);
        if (!id.toString().equalsIgnoreCase(value)) {
            throw new IllegalArgumentException("Invalid UUID format");
        }
        return id;
    }

    @ExceptionHandler({MethodArgumentNotValidException.class,
            HttpMessageNotReadableException.class, IllegalArgumentException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    ErrorResponse invalid() {
        return new ErrorResponse("INVALID_REQUEST", "Invalid request");
    }

    @ExceptionHandler(LineService.LineConflict.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    ErrorResponse duplicate() {
        return new ErrorResponse("LINE_ALREADY_EXISTS", "Line already registered");
    }

    @ExceptionHandler(SubscriptionService.Missing.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    ErrorResponse missing() {
        return new ErrorResponse("SUBSCRIPTION_NOT_FOUND", "Subscription not found");
    }
}
