package io.github.sushil174.ledger.core;

/** Base of every error the ledger raises, so a caller can catch them all in one place. */
public abstract class LedgerException extends RuntimeException {

    protected LedgerException(String message) {
        super(message);
    }
}
