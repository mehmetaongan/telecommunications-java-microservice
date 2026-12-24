package demo.telekom.usage;

class UsageFailure extends RuntimeException {
    final int status;
    final String code;

    UsageFailure(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    static UsageFailure unavailable() {
        return new UsageFailure(503, "SUBSCRIPTION_UNAVAILABLE", "Unable to retrieve package details.");
    }

    static UsageFailure missing() {
        return new UsageFailure(404, "QUOTA_NOT_FOUND", "Quota not initialized.");
    }
}
