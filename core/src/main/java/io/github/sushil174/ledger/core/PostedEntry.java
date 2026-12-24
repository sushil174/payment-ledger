package io.github.sushil174.ledger.core;

import java.time.Instant;
import java.util.Objects;

/**
 * An entry after the ledger posted it. {@code sequence} orders entries across the whole ledger;
 * {@code postedAt} is for people to read, not for ordering.
 */
public record PostedEntry(long sequence, TransferId transferId, AccountId accountId, Money amount, Instant postedAt) {

    public PostedEntry {
        Objects.requireNonNull(transferId, "transferId");
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(postedAt, "postedAt");
    }
}
