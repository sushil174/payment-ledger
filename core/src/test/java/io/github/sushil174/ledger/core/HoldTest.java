package io.github.sushil174.ledger.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HoldTest {

    private static final Duration TEN_MINUTES = Duration.ofMinutes(10);

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-26T10:00:00Z"));
    private final InMemoryLedger ledger = new InMemoryLedger(clock);

    private final Account bank = new Account(AccountId.newId(), Currency.INR, AccountType.ASSET);
    private final Account wallet = new Account(AccountId.newId(), Currency.INR, AccountType.LIABILITY, inr(0));
    private final Account shop = new Account(AccountId.newId(), Currency.INR, AccountType.LIABILITY, inr(0));

    @BeforeEach
    void openAndFund() {
        ledger.open(bank);
        ledger.open(wallet);
        ledger.open(shop);
        ledger.post(transfer(bank, wallet, 1000)); // the wallet holds 1000
    }

    // --- Placing a hold ---

    @Test
    void holdReducesAvailableButNotPosted() {
        HoldResult result = ledger.placeHold(HoldId.newId(), wallet.id(), inr(300), TEN_MINUTES);

        assertThat(result).isInstanceOf(HoldResult.Placed.class);
        assertThat(ledger.balances(wallet.id())).isEqualTo(new AccountBalances(inr(1000), inr(300), inr(700)));
    }

    @Test
    void placedHoldExpiresTenMinutesFromNow() {
        HoldResult result = ledger.placeHold(HoldId.newId(), wallet.id(), inr(300), TEN_MINUTES);

        assertThat(result)
                .isInstanceOfSatisfying(
                        HoldResult.Placed.class,
                        placed ->
                                assertThat(placed.hold().expiresAt()).isEqualTo(Instant.parse("2026-12-26T10:10:00Z")));
    }

    @Test
    void holdLargerThanAvailableIsRejected() {
        ledger.placeHold(HoldId.newId(), wallet.id(), inr(800), TEN_MINUTES);

        HoldResult second = ledger.placeHold(HoldId.newId(), wallet.id(), inr(300), TEN_MINUTES);

        assertThat(second)
                .isInstanceOfSatisfying(
                        HoldResult.Rejected.class,
                        r -> assertThat(r.reason()).isEqualTo(RejectionReason.INSUFFICIENT_FUNDS));
        assertThat(ledger.balances(wallet.id()).pending()).isEqualTo(inr(800));
    }

    @Test
    void paymentCannotSpendHeldMoney() {
        ledger.placeHold(HoldId.newId(), wallet.id(), inr(800), TEN_MINUTES);

        TransferResult payment = ledger.post(transfer(wallet, shop, 300)); // 1000 posted, only 200 available

        assertThat(payment)
                .isInstanceOfSatisfying(
                        TransferResult.Rejected.class,
                        r -> assertThat(r.reason()).isEqualTo(RejectionReason.INSUFFICIENT_FUNDS));
    }

    @Test
    void holdOnUnknownAccountIsRejected() {
        HoldResult result = ledger.placeHold(HoldId.newId(), AccountId.newId(), inr(100), TEN_MINUTES);

        assertThat(result)
                .isInstanceOfSatisfying(
                        HoldResult.Rejected.class,
                        r -> assertThat(r.reason()).isEqualTo(RejectionReason.ACCOUNT_NOT_FOUND));
    }

    @Test
    void holdInAnotherCurrencyIsRejected() {
        HoldResult result = ledger.placeHold(HoldId.newId(), wallet.id(), new Money(100, Currency.USD), TEN_MINUTES);

        assertThat(result)
                .isInstanceOfSatisfying(
                        HoldResult.Rejected.class,
                        r -> assertThat(r.reason()).isEqualTo(RejectionReason.CURRENCY_MISMATCH));
    }

    @Test
    void holdAmountAndDurationMustBePositive() {
        assertThatThrownBy(() -> ledger.placeHold(HoldId.newId(), wallet.id(), inr(0), TEN_MINUTES))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ledger.placeHold(HoldId.newId(), wallet.id(), inr(-5), TEN_MINUTES))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ledger.placeHold(HoldId.newId(), wallet.id(), inr(5), Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void sameHoldIdTwiceIsRefused() {
        HoldId id = HoldId.newId();
        ledger.placeHold(id, wallet.id(), inr(100), TEN_MINUTES);

        assertThatThrownBy(() -> ledger.placeHold(id, wallet.id(), inr(100), TEN_MINUTES))
                .isInstanceOf(DuplicateHoldException.class);
    }

    // --- Capture ---

    @Test
    void captureMovesTheHeldMoneyToTheDestination() {
        HoldId id = place(300);

        TransferResult result = ledger.capture(id, shop.id());

        assertThat(result).isInstanceOf(TransferResult.Committed.class);
        assertThat(ledger.balances(wallet.id())).isEqualTo(new AccountBalances(inr(700), inr(0), inr(700)));
        assertThat(ledger.balance(shop.id())).isEqualTo(inr(300));
    }

    @Test
    void captureTwiceMovesMoneyOnce() {
        HoldId id = place(300);
        ledger.capture(id, shop.id());

        TransferResult second = ledger.capture(id, shop.id());

        assertThat(reasonOf(second)).isEqualTo(RejectionReason.HOLD_NOT_OPEN);
        assertThat(ledger.balance(wallet.id())).isEqualTo(inr(700));
    }

    @Test
    void captureOfUnknownHoldIsRejected() {
        assertThat(reasonOf(ledger.capture(HoldId.newId(), shop.id()))).isEqualTo(RejectionReason.HOLD_NOT_FOUND);
    }

    @Test
    void captureToUnknownAccountIsRejectedAndTheHoldStaysOpen() {
        HoldId id = place(300);

        TransferResult result = ledger.capture(id, AccountId.newId());

        assertThat(reasonOf(result)).isEqualTo(RejectionReason.ACCOUNT_NOT_FOUND);
        assertThat(ledger.balances(wallet.id()).pending()).isEqualTo(inr(300));
    }

    @Test
    void captureIntoTheHoldersOwnAccountIsACallerBugAndTheHoldStaysOpen() {
        HoldId id = place(300);

        assertThatThrownBy(() -> ledger.capture(id, wallet.id()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("account that holds it");
        assertThat(ledger.balances(wallet.id())).isEqualTo(new AccountBalances(inr(1000), inr(300), inr(700)));
        assertThat(ledger.capture(id, shop.id())).isInstanceOf(TransferResult.Committed.class);
    }

    @Test
    void captureIntoTheHoldersOwnAccountIsRefusedWhateverTheHoldsState() {
        HoldId id = place(300);
        clock.advance(TEN_MINUTES); // expired

        assertThatThrownBy(() -> ledger.capture(id, wallet.id())).isInstanceOf(IllegalArgumentException.class);
    }

    // --- Expiry (lazy: decided by the clock, nothing runs in the background) ---

    @Test
    void holdIsStillPendingOneSecondBeforeItExpires() {
        place(300);
        clock.advance(TEN_MINUTES.minusSeconds(1));

        assertThat(ledger.balances(wallet.id()).pending()).isEqualTo(inr(300));
    }

    @Test
    void expiredHoldFreesItsMoney() {
        place(800);
        clock.advance(TEN_MINUTES); // exactly at expiresAt: expired

        assertThat(ledger.balances(wallet.id())).isEqualTo(new AccountBalances(inr(1000), inr(0), inr(1000)));
        assertThat(ledger.post(transfer(wallet, shop, 900))).isInstanceOf(TransferResult.Committed.class);
    }

    @Test
    void captureAfterExpiryIsRejected() {
        HoldId id = place(300);
        clock.advance(TEN_MINUTES);

        assertThat(reasonOf(ledger.capture(id, shop.id()))).isEqualTo(RejectionReason.HOLD_EXPIRED);
        assertThat(ledger.balance(wallet.id())).isEqualTo(inr(1000));
    }

    // --- Void ---

    @Test
    void voidReleasesTheMoneyAndTheHoldCannotBeCapturedAfter() {
        HoldId id = place(300);

        assertThat(ledger.voidHold(id)).isInstanceOf(HoldResult.Voided.class);
        assertThat(ledger.balances(wallet.id())).isEqualTo(new AccountBalances(inr(1000), inr(0), inr(1000)));
        assertThat(reasonOf(ledger.capture(id, shop.id()))).isEqualTo(RejectionReason.HOLD_NOT_OPEN);
    }

    @Test
    void voidAfterCaptureIsRejected() {
        HoldId id = place(300);
        ledger.capture(id, shop.id());

        assertThat(ledger.voidHold(id))
                .isInstanceOfSatisfying(
                        HoldResult.Rejected.class,
                        r -> assertThat(r.reason()).isEqualTo(RejectionReason.HOLD_NOT_OPEN));
    }

    @Test
    void voidOfUnknownHoldIsRejected() {
        assertThat(ledger.voidHold(HoldId.newId()))
                .isInstanceOfSatisfying(
                        HoldResult.Rejected.class,
                        r -> assertThat(r.reason()).isEqualTo(RejectionReason.HOLD_NOT_FOUND));
    }

    // --- Racing capture against void ---

    @Test
    void fiftyThreadsCapturingAndVoidingOneHoldSucceedExactlyOnce() throws Exception {
        HoldId id = place(300);
        int threads = 50;
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();

        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            for (int t = 0; t < threads; t++) {
                boolean capture = t % 2 == 0; // half capture, half void
                pool.execute(() -> {
                    try {
                        start.await();
                        boolean won = capture
                                ? ledger.capture(id, shop.id()) instanceof TransferResult.Committed
                                : ledger.voidHold(id) instanceof HoldResult.Voided;
                        if (won) {
                            successes.incrementAndGet();
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
            }
            start.countDown();
        } // ExecutorService is AutoCloseable: close() waits for every task to finish

        assertThat(successes.get()).isEqualTo(1);
        assertThat(ledger.balances(wallet.id()).pending()).isEqualTo(inr(0));
        long walletPosted = ledger.balance(wallet.id()).amount();
        assertThat(walletPosted).isIn(700L, 1000L); // captured once, or voided once: never both
    }

    // --- helpers ---

    private HoldId place(long amount) {
        HoldId id = HoldId.newId();
        assertThat(ledger.placeHold(id, wallet.id(), inr(amount), TEN_MINUTES)).isInstanceOf(HoldResult.Placed.class);
        return id;
    }

    private static RejectionReason reasonOf(TransferResult result) {
        assertThat(result).isInstanceOf(TransferResult.Rejected.class);
        return ((TransferResult.Rejected) result).reason();
    }

    private static Transfer transfer(Account debit, Account credit, long amount) {
        return new Transfer(
                TransferId.newId(), List.of(new Entry(debit.id(), inr(amount)), new Entry(credit.id(), inr(-amount))));
    }

    private static Money inr(long amount) {
        return new Money(amount, Currency.INR);
    }
}
