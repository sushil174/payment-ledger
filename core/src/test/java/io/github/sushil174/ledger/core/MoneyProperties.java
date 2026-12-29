package io.github.sushil174.ledger.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigInteger;
import net.jqwik.api.Assume;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.LongRange;
import net.jqwik.api.statistics.Statistics;

class MoneyProperties {

    private static final long HALF = Long.MAX_VALUE / 2;

    @Property
    void plusCommutes(
            @ForAll @LongRange(min = -HALF, max = HALF) long a,
            @ForAll @LongRange(min = -HALF, max = HALF) long b,
            @ForAll Currency currency) {
        Money x = new Money(a, currency);
        Money y = new Money(b, currency);

        assertThat(x.plus(y)).isEqualTo(y.plus(x));
    }

    @Property
    void negatingTwiceGivesBackTheOriginal(@ForAll long a, @ForAll Currency currency) {
        Money x = new Money(a, currency);

        if (a == Long.MIN_VALUE) {
            assertThatThrownBy(x::negate).isInstanceOf(ArithmeticException.class);
        } else {
            assertThat(x.negate().negate()).isEqualTo(x);
        }
    }

    @Property
    void plusIsExactOrThrows(@ForAll long a, @ForAll long b, @ForAll Currency currency) {
        Money x = new Money(a, currency);
        Money y = new Money(b, currency);
        BigInteger exact = BigInteger.valueOf(a).add(BigInteger.valueOf(b));
        Statistics.label("plus").collect(fitsInLong(exact) ? "exact" : "overflow");

        if (fitsInLong(exact)) {
            assertThat(x.plus(y)).isEqualTo(new Money(exact.longValueExact(), currency));
        } else {
            assertThatThrownBy(() -> x.plus(y)).isInstanceOf(ArithmeticException.class);
        }
        Statistics.label("plus").coverage(checker -> checker.check("overflow").count(c -> c > 0));
    }

    @Property
    void minusIsExactOrThrows(@ForAll long a, @ForAll long b, @ForAll Currency currency) {
        Money x = new Money(a, currency);
        Money y = new Money(b, currency);
        BigInteger exact = BigInteger.valueOf(a).subtract(BigInteger.valueOf(b));

        if (fitsInLong(exact)) {
            assertThat(x.minus(y)).isEqualTo(new Money(exact.longValueExact(), currency));
        } else {
            assertThatThrownBy(() -> x.minus(y)).isInstanceOf(ArithmeticException.class);
        }
    }

    @Property
    void zeroChangesNothing(@ForAll long a, @ForAll Currency currency) {
        Money x = new Money(a, currency);

        assertThat(x.plus(new Money(0, currency))).isEqualTo(x);
    }

    @Property
    void mixedCurrenciesAreAlwaysRefused(
            @ForAll long a, @ForAll long b, @ForAll Currency first, @ForAll Currency second) {
        Assume.that(first != second);
        Money x = new Money(a, first);
        Money y = new Money(b, second);

        assertThatThrownBy(() -> x.plus(y)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> x.minus(y)).isInstanceOf(IllegalArgumentException.class);
    }

    private static boolean fitsInLong(BigInteger value) {
        return value.bitLength() < Long.SIZE;
    }
}
