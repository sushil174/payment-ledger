package io.github.sushil174.ledger.core;

import java.util.Objects;

/**
 * One line of a transfer: an account and a signed amount. Positive is a debit, negative a credit.
 * Never updated or deleted once posted.
 */
public record Entry(AccountId accountId, Money amount) {

    public Entry {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(amount, "amount");
        if (amount.isZero()) {
            throw new IllegalArgumentException("An entry cannot be zero");
        }
    }
}
