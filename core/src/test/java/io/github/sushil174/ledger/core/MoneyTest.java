package io.github.sushil174.ledger.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class MoneyTest {

    // --- Currency ---

    @Test
    void currencyKnowsItsMinorUnitDigits() {
        assertThat(Currency.INR.minorUnitDigits()).isEqualTo(2);
        assertThat(Currency.JPY.minorUnitDigits()).isEqualTo(0);
    }

    // --- Construction ---

    @Test
    void refusesNullCurrency() {
        assertThatThrownBy(() -> new Money(100, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("currency");
    }

    @Test
    void equalWhenAmountAndCurrencyAreEqual() {
        assertThat(new Money(1050, Currency.INR)).isEqualTo(new Money(1050, Currency.INR));
        assertThat(new Money(1050, Currency.INR)).isNotEqualTo(new Money(1050, Currency.USD));
    }

    // --- Arithmetic ---

    @Test
    void addsSameCurrency() {
        Money sum = new Money(1050, Currency.INR).plus(new Money(250, Currency.INR));

        assertThat(sum).isEqualTo(new Money(1300, Currency.INR));
    }

    @Test
    void subtractsSameCurrency() {
        Money diff = new Money(1050, Currency.INR).minus(new Money(2000, Currency.INR));

        assertThat(diff).isEqualTo(new Money(-950, Currency.INR));
    }

    @Test
    void plusDoesNotChangeTheOriginal() {
        Money original = new Money(1050, Currency.INR);
        original.plus(new Money(250, Currency.INR));

        assertThat(original.amount()).isEqualTo(1050);
    }

    @Test
    void refusesToMixCurrencies() {
        Money rupees = new Money(100, Currency.INR);
        Money dollars = new Money(100, Currency.USD);

        assertThatThrownBy(() -> rupees.plus(dollars)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> rupees.minus(dollars)).isInstanceOf(IllegalArgumentException.class);
    }

    // --- Overflow: must throw, never wrap ---

    @Test
    void plusOverflowThrows() {
        Money max = new Money(Long.MAX_VALUE, Currency.INR);

        assertThatThrownBy(() -> max.plus(new Money(1, Currency.INR)))
                .isInstanceOf(ArithmeticException.class);
    }

    @Test
    void minusOverflowThrows() {
        Money min = new Money(Long.MIN_VALUE, Currency.INR);

        assertThatThrownBy(() -> min.minus(new Money(1, Currency.INR)))
                .isInstanceOf(ArithmeticException.class);
    }

    @Test
    void negateOfMinValueThrows() {
        Money min = new Money(Long.MIN_VALUE, Currency.INR);

        assertThatThrownBy(min::negate).isInstanceOf(ArithmeticException.class);
    }

    // --- Sign checks (used later for account floors) ---

    @Test
    void knowsItsSign() {
        assertThat(new Money(-1, Currency.INR).isNegative()).isTrue();
        assertThat(new Money(0, Currency.INR).isZero()).isTrue();
        assertThat(new Money(5, Currency.INR).negate()).isEqualTo(new Money(-5, Currency.INR));
    }
}
