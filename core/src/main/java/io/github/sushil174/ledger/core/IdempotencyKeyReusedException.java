package io.github.sushil174.ledger.core;

/** The same idempotency key sent with a different request: a client bug, not a retry. */
public final class IdempotencyKeyReusedException extends LedgerException {

    private final IdempotencyKey key;

    public IdempotencyKeyReusedException(IdempotencyKey key) {
        super("Idempotency key " + key + " was already used for a different request");
        this.key = key;
    }

    public IdempotencyKey key() {
        return key;
    }
}
