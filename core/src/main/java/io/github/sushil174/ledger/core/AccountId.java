package io.github.sushil174.ledger.core;

import java.util.Objects;
import java.util.UUID;

/**
 * Identifies an account. A type of its own, so it can never be confused with any other id.
 * Comparable so that every thread locks accounts in one global order (see InMemoryLedger).
 */
public record AccountId(UUID value) implements Comparable<AccountId> {

    public AccountId {
        Objects.requireNonNull(value, "value");
    }

    public static AccountId newId() {
        return new AccountId(UUID.randomUUID());
    }

    @Override
    public int compareTo(AccountId other) {
        return value.compareTo(other.value);
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
