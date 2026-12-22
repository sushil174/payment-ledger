package io.github.sushil174.ledger.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class TransferTest {

    private final AccountId bank = AccountId.newId();
    private final AccountId wallet = AccountId.newId();
    private final AccountId fees = AccountId.newId();

    private static Entry entry(AccountId account, long amount) {
        return new Entry(account, new Money(amount, Currency.INR));
    }

    // --- Entry ---

    @Test
    void entryRefusesZeroAmount() {
        assertThatThrownBy(() -> entry(bank, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void entryRefusesNulls() {
        assertThatThrownBy(() -> new Entry(null, new Money(1, Currency.INR)))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Entry(bank, null)).isInstanceOf(NullPointerException.class);
    }

    // --- Valid transfers ---

    @Test
    void depositBuilds() {
        Transfer deposit = new Transfer(TransferId.newId(), List.of(entry(bank, 500), entry(wallet, -500)));

        assertThat(deposit.entries()).hasSize(2);
        assertThat(deposit.currency()).isEqualTo(Currency.INR);
    }

    @Test
    void transferMayHaveMoreThanTwoEntries() {
        // user deposits 500, platform keeps 20 as a fee
        Transfer deposit = new Transfer(
                TransferId.newId(), List.of(entry(bank, 500), entry(wallet, -480), entry(fees, -20)));

        assertThat(deposit.entries()).hasSize(3);
    }

    // --- Invalid transfers cannot be built ---

    @Test
    void refusesFewerThanTwoEntries() {
        assertThatThrownBy(() -> new Transfer(TransferId.newId(), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Transfer(TransferId.newId(), List.of(entry(bank, 500))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void refusesEntriesThatDoNotSumToZero() {
        assertThatThrownBy(() -> new Transfer(TransferId.newId(), List.of(entry(bank, 500), entry(wallet, -499))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sum");
    }

    @Test
    void refusesMixedCurrencies() {
        Entry rupees = entry(bank, 500);
        Entry dollars = new Entry(wallet, new Money(-500, Currency.USD));

        assertThatThrownBy(() -> new Transfer(TransferId.newId(), List.of(rupees, dollars)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("currenc");
    }

    @Test
    void refusesTheSameAccountTwice() {
        assertThatThrownBy(() -> new Transfer(
                        TransferId.newId(), List.of(entry(bank, 500), entry(wallet, -300), entry(bank, -200))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void refusesNullId() {
        assertThatThrownBy(() -> new Transfer(null, List.of(entry(bank, 500), entry(wallet, -500))))
                .isInstanceOf(NullPointerException.class);
    }

    // --- Immutability ---

    @Test
    void entriesCannotBeModifiedThroughTheGetter() {
        Transfer t = new Transfer(TransferId.newId(), List.of(entry(bank, 500), entry(wallet, -500)));

        assertThatThrownBy(() -> t.entries().add(entry(fees, 1)))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void changingTheCallersListDoesNotChangeTheTransfer() {
        List<Entry> list = new ArrayList<>(List.of(entry(bank, 500), entry(wallet, -500)));
        Transfer t = new Transfer(TransferId.newId(), list);

        list.add(entry(fees, 1_000_000)); // the caller keeps a reference and mutates it

        assertThat(t.entries()).hasSize(2);
    }
}
