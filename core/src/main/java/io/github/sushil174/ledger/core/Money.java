package io.github.sushil174.ledger.core;

import java.util.Objects;


public record Money(long amount, Currency currency) {

    public Money {
        Objects.requireNonNull(currency, "currency");
    }

    public Money plus(Money other) {
        requireSameCurrency(other);
        return (new Money(Math.addExact(amount, other.amount), currency));
    }


    public Money minus(Money other) {
        requireSameCurrency(other);
        return (new Money(Math.subtractExact(amount, other.amount), currency));
    }


    public Money negate() {
        return (new Money(Math.negateExact(amount), currency));
    }

    public boolean isNegative() {
        return amount < 0;
    }

    public boolean isZero() {
        return amount == 0;
    }

    private void requireSameCurrency(Money other) {
        if(other.currency != currency) {
            throw new IllegalArgumentException("currencies not matching");
        }
    }
}
