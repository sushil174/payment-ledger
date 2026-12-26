package io.github.sushil174.ledger.core;

import java.util.Objects;
import java.util.UUID;

/** Identifies a hold. */
public record HoldId(UUID value) {

    public HoldId {
        Objects.requireNonNull(value, "value");
    }

    public static HoldId newId() {
        return new HoldId(UUID.randomUUID());
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
