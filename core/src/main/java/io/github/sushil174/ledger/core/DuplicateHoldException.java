package io.github.sushil174.ledger.core;

/** An attempt to place a hold with an id that is already in use. */
public final class DuplicateHoldException extends LedgerException {

    private final HoldId holdId;

    public DuplicateHoldException(HoldId holdId) {
        super("Hold already exists: " + holdId);
        this.holdId = holdId;
    }

    public HoldId holdId() {
        return holdId;
    }
}
