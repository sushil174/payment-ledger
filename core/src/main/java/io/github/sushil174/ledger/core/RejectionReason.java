package io.github.sushil174.ledger.core;

/** Why the ledger refused a well-formed transfer. An expected business outcome, not a bug. */
public enum RejectionReason {
    ACCOUNT_NOT_FOUND("An account in the transfer does not exist"),
    CURRENCY_MISMATCH("The transfer's currency differs from an account's currency"),
    INSUFFICIENT_FUNDS("An account's available balance would go below its floor"),
    HOLD_NOT_FOUND("The hold does not exist"),
    HOLD_NOT_OPEN("The hold was already captured or voided"),
    HOLD_EXPIRED("The hold has expired");

    private final String message;

    RejectionReason(String message) {
        this.message = message;
    }

    public String message() {
        return message;
    }
}
