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
}
