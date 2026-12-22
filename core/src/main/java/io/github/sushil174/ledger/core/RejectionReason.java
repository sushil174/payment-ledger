package io.github.sushil174.ledger.core;

/** Why the ledger refused a well-formed transfer. An expected business outcome, not a bug. */
public enum RejectionReason {
    ACCOUNT_NOT_FOUND("An account in the transfer does not exist"),
    CURRENCY_MISMATCH("The transfer's currency differs from an account's currency"),
    INSUFFICIENT_FUNDS("An account's balance would go below its floor");

    private final String message;

    RejectionReason(String message) {
        this.message = message;
    }

    public String message() {
        return message;
    }
}
