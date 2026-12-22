package io.github.sushil174.ledger.core;

import java.util.Objects;
import java.util.UUID;

/** Identifies a transfer. */
public record TransferId(UUID value) {

    public TransferId {
        Objects.requireNonNull(value, "value");
    }

    public static TransferId newId() {
        return new TransferId(UUID.randomUUID());
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
