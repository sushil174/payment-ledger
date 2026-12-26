package io.github.sushil174.ledger.core;

/**
 * Decides which way to read an account's raw sum of entries (debits positive, credits negative).
 * An asset grows with debits; a liability grows with credits, so its raw sum is negated for display.
 */
public enum AccountType {
    /** Money the platform has, such as its bank account. */
    ASSET,
    /** Money the platform owes, such as a user's wallet. */
    LIABILITY;

    public Money balanceFrom(Money rawSum) {
        return switch (this) {
            case ASSET -> rawSum;
            case LIABILITY -> rawSum.negate();
        };
    }

    /**
     * The raw amount that changes this account's balance by {@code balanceChange}: the inverse of
     * {@link #balanceFrom}. Negating twice gives the original, so it is the same operation.
     */
    public Money rawFrom(Money balanceChange) {
        return balanceFrom(balanceChange);
    }
}
