package io.github.sushil174.ledger.core;

import java.util.Objects;

/**
 * Chosen by the client, one per logical operation and reused on every retry of it. The same key
 * always gives the same result, and the operation runs at most once.
 */
public record IdempotencyKey(String value) {

    private static final int MAX_LENGTH = 255;

    public IdempotencyKey {
        Objects.requireNonNull(value, "value");
        if (value.isBlank()) {
            throw new IllegalArgumentException("An idempotency key cannot be blank");
        }
        if (value.length() > MAX_LENGTH) {
            throw new IllegalArgumentException(
                    "An idempotency key is at most " + MAX_LENGTH + " characters, got " + value.length());
        }
    }

    @Override
    public String toString() {
        return value;
    }
}
