package io.github.sushil174.ledger.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class AccountTest {

    private static Money inr(long amount) {
        return new Money(amount, Currency.INR);
    }

    // --- AccountId ---

    @Test
    void accountIdRefusesNull() {
        assertThatThrownBy(() -> new AccountId(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void newAccountIdsAreUnique() {
        assertThat(AccountId.newId()).isNotEqualTo(AccountId.newId());
    }

    @Test
    void accountIdsHaveOneConsistentOrder() {
        AccountId a = AccountId.newId();
        AccountId b = AccountId.newId();

        assertThat(a.compareTo(a)).isZero();
        assertThat(Integer.signum(a.compareTo(b))).isEqualTo(-Integer.signum(b.compareTo(a)));
        assertThat(a.compareTo(new AccountId(a.value()))).isZero(); // consistent with equals
    }

    // --- AccountType: which way to read the sign ---

    @Test
    void assetBalanceIsTheRawSum() {
        assertThat(AccountType.ASSET.balanceFrom(inr(500))).isEqualTo(inr(500));
    }

    @Test
    void liabilityBalanceIsTheRawSumNegated() {
        // a deposit credits the wallet: raw -500, but the user sees +500
        assertThat(AccountType.LIABILITY.balanceFrom(inr(-500))).isEqualTo(inr(500));
    }

    // --- Account: an entity, equal by id only ---

    @Test
    void accountsWithTheSameIdAreEqualEvenIfOtherFieldsDiffer() {
        AccountId id = AccountId.newId();
        Account a = new Account(id, Currency.INR, AccountType.ASSET);
        Account b = new Account(id, Currency.USD, AccountType.LIABILITY);

        assertThat(a).isEqualTo(b);
        assertThat(a.hashCode()).isEqualTo(b.hashCode());
    }

    @Test
    void accountsWithDifferentIdsAreNotEqualEvenIfOtherFieldsMatch() {
        Account a = new Account(AccountId.newId(), Currency.INR, AccountType.ASSET);
        Account b = new Account(AccountId.newId(), Currency.INR, AccountType.ASSET);

        assertThat(a).isNotEqualTo(b);
    }

    @Test
    void refusesNullFields() {
        AccountId id = AccountId.newId();
        assertThatThrownBy(() -> new Account(null, Currency.INR, AccountType.ASSET))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Account(id, null, AccountType.ASSET))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Account(id, Currency.INR, null))
                .isInstanceOf(NullPointerException.class);
    }

    // --- Floor: the lowest balance the account may reach ---

    @Test
    void floorMustBeInTheAccountsCurrency() {
        assertThatThrownBy(() -> new Account(
                        AccountId.newId(), Currency.INR, AccountType.LIABILITY, new Money(0, Currency.USD)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void balanceAtOrAboveTheFloorIsAllowed() {
        Account wallet = new Account(AccountId.newId(), Currency.INR, AccountType.LIABILITY, inr(0));

        assertThat(wallet.allowsBalance(inr(0))).isTrue();
        assertThat(wallet.allowsBalance(inr(100))).isTrue();
        assertThat(wallet.allowsBalance(inr(-1))).isFalse();
    }

    @Test
    void accountWithoutFloorAllowsAnyBalance() {
        Account bank = new Account(AccountId.newId(), Currency.INR, AccountType.ASSET);

        assertThat(bank.floor()).isEmpty();
        assertThat(bank.allowsBalance(inr(-1_000_000))).isTrue();
    }
}
