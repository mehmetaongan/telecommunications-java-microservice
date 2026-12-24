package demo.telekom.usage;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestController
@RequestMapping("/subscriptions/{id}")
class UsageController {
    private static final Pattern UUID_FORMAT = Pattern.compile(
            "(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private final UsageService service;

    UsageController(UsageService service) {
        this.service = service;
    }

    private static UUID parseUuid(String value) {
        if (!UUID_FORMAT.matcher(value).matches()) {
            throw new UsageFailure(400, "INVALID_REQUEST", "Invalid UUID format.");
        }
        return UUID.fromString(value);
    }

    record Consumption(@NotNull String eventId, @Positive int amountMb) {}
    record Balance(UUID subscriptionId, int remainingMb) {}
    record Result(UUID eventId, int amountMb, int remainingMb) {}
    record Problem(String code, String message) {}

    @PutMapping("/quota")
    Balance open(@PathVariable("id") String rawId) {
        UUID id = parseUuid(rawId);
        return new Balance(id, service.open(id));
    }

    @GetMapping("/balance")
    Balance balance(@PathVariable("id") String rawId) {
        UUID id = parseUuid(rawId);
        return new Balance(id, service.balance(id));
    }

    @PostMapping("/consumptions")
    Result consume(@PathVariable String id, @Valid @RequestBody Consumption request) {
        var event = service.consume(parseUuid(id), parseUuid(request.eventId()), request.amountMb());
        if (!event.accepted()) {
            throw new UsageFailure(422, "INSUFFICIENT_QUOTA", "Insufficient quota.");
        }
        return new Result(event.eventId(), event.amountMb(), event.remainingMb());
    }

    @ExceptionHandler(UsageFailure.class)
    ResponseEntity<Problem> failure(UsageFailure error) {
        return ResponseEntity.status(error.status).body(new Problem(error.code, error.getMessage()));
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class})
    ResponseEntity<Problem> invalid() {
        return ResponseEntity.badRequest().body(new Problem("INVALID_REQUEST", "Invalid request."));
    }
}
