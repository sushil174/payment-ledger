package io.github.sushil174.ledger.core;

import java.util.Objects;
import java.util.UUID;

/** Identifies an account. A type of its own, so it can never be confused with any other id. */
public record AccountId(UUID value) {

    public AccountId {
        Objects.requireNonNull(value, "value");
    }

    public static AccountId newId() {
        return new AccountId(UUID.randomUUID());
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
