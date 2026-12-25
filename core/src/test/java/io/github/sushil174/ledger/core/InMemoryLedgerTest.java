package io.github.sushil174.ledger.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class InMemoryLedgerTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-12-23T10:00:00Z"), ZoneOffset.UTC);
    private final InMemoryLedger ledger = new InMemoryLedger(clock);

    private static Money inr(long amount) {
        return new Money(amount, Currency.INR);
    }

    // --- Opening and finding accounts ---

    @Test
    void openedAccountCanBeFound() {
        Account bank = new Account(AccountId.newId(), Currency.INR, AccountType.ASSET);
        ledger.open(bank);

        assertThat(ledger.findAccount(bank.id())).contains(bank);
    }

    @Test
    void unknownAccountIsEmptyNotNull() {
        assertThat(ledger.findAccount(AccountId.newId())).isEmpty();
    }

    @Test
    void openingTheSameIdTwiceIsRefused() {
        AccountId id = AccountId.newId();
        ledger.open(new Account(id, Currency.INR, AccountType.ASSET));

        assertThatThrownBy(() -> ledger.open(new Account(id, Currency.INR, AccountType.LIABILITY)))
                .isInstanceOf(DuplicateAccountException.class)
                .hasMessageContaining(id.toString());
    }

    // --- Reading a new account ---

    @Test
    void newAccountHasZeroBalanceAndNoHistory() {
        Account wallet = new Account(AccountId.newId(), Currency.INR, AccountType.LIABILITY);
        ledger.open(wallet);

        assertThat(ledger.balance(wallet.id())).isEqualTo(inr(0));
        assertThat(ledger.history(wallet.id())).isEmpty();
    }

    // --- Missing accounts: a clear error, never a NullPointerException ---

    @Test
    void balanceOfUnknownAccountThrowsAccountNotFound() {
        AccountId missing = AccountId.newId();

        assertThatThrownBy(() -> ledger.balance(missing))
                .isInstanceOf(AccountNotFoundException.class)
                .isInstanceOf(LedgerException.class)
                .hasMessageContaining(missing.toString());
    }

    @Test
    void historyOfUnknownAccountThrowsAccountNotFound() {
        assertThatThrownBy(() -> ledger.history(AccountId.newId())).isInstanceOf(AccountNotFoundException.class);
    }

    // =====================================================================
    // Posting transfers
    // =====================================================================

    private final Account bank = new Account(AccountId.newId(), Currency.INR, AccountType.ASSET);
    private final Account wallet = new Account(AccountId.newId(), Currency.INR, AccountType.LIABILITY, inr(0));
    private final Account shop = new Account(AccountId.newId(), Currency.INR, AccountType.LIABILITY, inr(0));

    private void openAll() {
        ledger.open(bank);
        ledger.open(wallet);
        ledger.open(shop);
    }

    private static Transfer transfer(Account debit, Account credit, long amount) {
        return new Transfer(
                TransferId.newId(),
                List.of(
                        new Entry(debit.id(), new Money(amount, Currency.INR)),
                        new Entry(credit.id(), new Money(-amount, Currency.INR))));
    }

    private Transfer deposit(Account into, long amount) {
        return transfer(bank, into, amount); // debit the bank (asset), credit the wallet (liability)
    }

    private static Transfer pay(Account from, Account to, long amount) {
        return transfer(from, to, amount); // debit the payer's liability, credit the payee's
    }

    @Test
    void depositCommitsAndBothBalancesGoUp() {
        openAll();
        Transfer deposit = deposit(wallet, 500);

        TransferResult result = ledger.post(deposit);

        assertThat(result).isEqualTo(new TransferResult.Committed(deposit));
        assertThat(ledger.balance(bank.id())).isEqualTo(inr(500)); // asset: we hold 500
        assertThat(ledger.balance(wallet.id())).isEqualTo(inr(500)); // liability: we owe the user 500
    }

    @Test
    void paymentMovesMoneyBetweenWalletsWithoutTouchingTheBank() {
        openAll();
        ledger.post(deposit(wallet, 1000));

        ledger.post(pay(wallet, shop, 300));

        assertThat(ledger.balance(wallet.id())).isEqualTo(inr(700));
        assertThat(ledger.balance(shop.id())).isEqualTo(inr(300));
        assertThat(ledger.balance(bank.id())).isEqualTo(inr(1000));
    }

    @Test
    void historyIsNewestFirstWithIncreasingSequenceAndTheClocksTime() {
        openAll();
        Transfer first = deposit(wallet, 1000);
        Transfer second = pay(wallet, shop, 300);
        ledger.post(first);
        ledger.post(second);

        List<PostedEntry> history = ledger.history(wallet.id());

        assertThat(history).extracting(PostedEntry::transferId).containsExactly(second.id(), first.id());
        assertThat(history.get(0).sequence()).isGreaterThan(history.get(1).sequence());
        assertThat(history).allSatisfy(e -> assertThat(e.postedAt()).isEqualTo(clock.instant()));
    }

    @Test
    void spendingExactlyDownToTheFloorIsAllowed() {
        openAll();
        ledger.post(deposit(wallet, 300));

        assertThat(ledger.post(pay(wallet, shop, 300))).isInstanceOf(TransferResult.Committed.class);
        assertThat(ledger.balance(wallet.id())).isEqualTo(inr(0));
    }

    // --- Rejections change nothing (all-or-nothing) ---

    @Test
    void goingBelowTheFloorIsRejectedAndNothingMoves() {
        openAll();
        ledger.post(deposit(wallet, 100));

        TransferResult result = ledger.post(pay(wallet, shop, 200));

        assertThat(result).isInstanceOfSatisfying(TransferResult.Rejected.class, r -> {
            assertThat(r.reason()).isEqualTo(RejectionReason.INSUFFICIENT_FUNDS);
            assertThat(r.detail()).contains(wallet.id().toString());
        });
        assertThat(ledger.balance(wallet.id())).isEqualTo(inr(100));
        assertThat(ledger.balance(shop.id())).isEqualTo(inr(0));
        assertThat(ledger.history(shop.id())).isEmpty();
    }

    @Test
    void unknownAccountIsRejectedAndNothingMoves() {
        openAll();
        Account stranger = new Account(AccountId.newId(), Currency.INR, AccountType.LIABILITY);

        TransferResult result = ledger.post(deposit(stranger, 500));

        assertThat(result)
                .isInstanceOfSatisfying(
                        TransferResult.Rejected.class,
                        r -> assertThat(r.reason()).isEqualTo(RejectionReason.ACCOUNT_NOT_FOUND));
        assertThat(ledger.history(bank.id())).isEmpty();
    }

    @Test
    void transferInAnotherCurrencyIsRejected() {
        openAll();
        Account usdBank = new Account(AccountId.newId(), Currency.USD, AccountType.ASSET);
        Account usdWallet = new Account(AccountId.newId(), Currency.USD, AccountType.LIABILITY);
        ledger.open(usdBank);
        ledger.open(usdWallet);
        // a USD transfer that names an INR account
        Transfer mixed = new Transfer(
                TransferId.newId(),
                List.of(
                        new Entry(usdBank.id(), new Money(500, Currency.USD)),
                        new Entry(wallet.id(), new Money(-500, Currency.USD))));

        TransferResult result = ledger.post(mixed);

        assertThat(result)
                .isInstanceOfSatisfying(
                        TransferResult.Rejected.class,
                        r -> assertThat(r.reason()).isEqualTo(RejectionReason.CURRENCY_MISMATCH));
        assertThat(ledger.history(usdBank.id())).isEmpty();
    }

    // --- Invariants ---

    @Test
    void balanceEqualsTheSumOfEntriesAndTheWholeLedgerSumsToZero() {
        openAll();
        ledger.post(deposit(wallet, 1000));
        ledger.post(pay(wallet, shop, 250));
        ledger.post(pay(shop, wallet, 50));

        long rawWallet = ledger.history(wallet.id()).stream()
                .mapToLong(e -> e.amount().amount())
                .sum();
        assertThat(ledger.balance(wallet.id())).isEqualTo(inr(-rawWallet)); // invariant 4 (liability: negated)

        long rawTotal = Stream.of(bank, wallet, shop)
                .flatMap(a -> ledger.history(a.id()).stream())
                .mapToLong(e -> e.amount().amount())
                .sum();
        assertThat(rawTotal).isZero(); // invariant 2
    }
}
