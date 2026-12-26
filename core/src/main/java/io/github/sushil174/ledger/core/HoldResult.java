package io.github.sushil174.ledger.core;

import java.util.Objects;

/** The outcome of placing or voiding a hold. */
public sealed interface HoldResult {

    record Placed(Hold hold) implements HoldResult {
        public Placed {
            Objects.requireNonNull(hold, "hold");
        }
    }

    record Voided(Hold hold) implements HoldResult {
        public Voided {
            Objects.requireNonNull(hold, "hold");
        }
    }

    record Rejected(RejectionReason reason, String detail) implements HoldResult {
        public Rejected {
            Objects.requireNonNull(reason, "reason");
            Objects.requireNonNull(detail, "detail");
        }
    }
}
