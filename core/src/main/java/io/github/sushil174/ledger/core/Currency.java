package io.github.sushil174.ledger.core;

/**
 * The currencies this ledger supports. A closed list: an unsupported currency cannot be expressed.
 */
public enum Currency {
    INR(2),
    USD(2),
    EUR(2),
    JPY(0);

    private final int minorUnitDigits;

    Currency(int minorUnitDigits) {
        this.minorUnitDigits = minorUnitDigits;
    }

    /** Digits after the decimal point: 2 for INR (100 paise = 1 rupee), 0 for JPY. */
    public int minorUnitDigits() {
        return minorUnitDigits;
    }
}
