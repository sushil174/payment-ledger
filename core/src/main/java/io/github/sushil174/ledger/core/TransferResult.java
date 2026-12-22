package io.github.sushil174.ledger.core;

import java.util.Objects;

/**
 * The outcome of posting a transfer: exactly one of {@link Committed} or {@link Rejected}.
 * Sealed, so a {@code switch} over it without a {@code default} is checked by the compiler.
 */
public sealed interface TransferResult {

    record Committed(Transfer transfer) implements TransferResult {
        public Committed {
            Objects.requireNonNull(transfer, "transfer");
        }
    }

    record Rejected(RejectionReason reason, String detail) implements TransferResult {
        public Rejected {
            Objects.requireNonNull(reason, "reason");
            Objects.requireNonNull(detail, "detail");
        }
    }
}
