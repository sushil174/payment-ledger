package io.github.sushil174.ledger.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class InvariantCheckTest {

    private final InMemoryLedger ledger = new InMemoryLedger(Clock.systemUTC());
    private final Account bank = new Account(AccountId.newId(), Currency.INR, AccountType.ASSET);
    private final Account wallet = new Account(AccountId.newId(), Currency.INR, AccountType.LIABILITY, inr(0));
    private final Account shop = new Account(AccountId.newId(), Currency.INR, AccountType.LIABILITY, inr(0));

    @BeforeEach
    void openFundAndTrade() {
        ledger.open(bank);
        ledger.open(wallet);
        ledger.open(shop);
        ledger.post(transfer(bank, wallet, 1000));
        ledger.post(transfer(wallet, shop, 300));
        ledger.placeHold(HoldId.newId(), wallet.id(), inr(200), Duration.ofMinutes(10));
    }

    @Test
    void aHealthyLedgerHasNoViolations() {
        assertThat(ledger.checkInvariants()).isEmpty();
    }

    @Test
    void aStoredBalanceThatDisagreesWithItsEntriesIsReported() {
        ledger.skewRawBalanceForTesting(shop.id(), 7); // as if a lost update had happened

        assertThat(ledger.checkInvariants())
                .anySatisfy(v ->
                        assertThat(v).contains("invariant 4").contains(shop.id().toString()))
                .anySatisfy(v -> assertThat(v).contains("invariant 2").contains("INR"));
    }

    @Test
    void anAccountBelowItsFloorIsReported() {
        ledger.skewRawBalanceForTesting(wallet.id(), 900); // liability: raw +900 means balance -900

        assertThat(ledger.checkInvariants())
                .anySatisfy(v -> assertThat(v)
                        .contains("invariant 3")
                        .contains(wallet.id().toString()));
    }

    private static Transfer transfer(Account debit, Account credit, long amount) {
        return new Transfer(
                TransferId.newId(), List.of(new Entry(debit.id(), inr(amount)), new Entry(credit.id(), inr(-amount))));
    }

    private static Money inr(long amount) {
        return new Money(amount, Currency.INR);
    }
}
