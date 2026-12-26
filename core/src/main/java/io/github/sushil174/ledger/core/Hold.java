package io.github.sushil174.ledger.core;

import java.time.Instant;
import java.util.Objects;

/**
 * Money reserved on an account but not moved yet. {@code amount} is in balance terms (always positive:
 * how much the account's available balance drops). It is released when captured, voided, or at
 * {@code expiresAt}: a hold is expired once the time is at or after {@code expiresAt}.
 */
public record Hold(HoldId id, AccountId accountId, Money amount, Instant expiresAt) {

    public Hold {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(expiresAt, "expiresAt");
        if (amount.isNegative() || amount.isZero()) {
            throw new IllegalArgumentException("A hold amount must be positive, got " + amount.amount());
        }
    }

    public boolean isExpiredAt(Instant now) {
        return !now.isBefore(expiresAt);
    }
}
