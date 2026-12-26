package io.github.sushil174.ledger.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class IdempotencyTest {

    private final InMemoryLedger ledger = new InMemoryLedger(Clock.systemUTC());
    private final Account bank = new Account(AccountId.newId(), Currency.INR, AccountType.ASSET);
    private final Account wallet = new Account(AccountId.newId(), Currency.INR, AccountType.LIABILITY, inr(0));
    private final Account shop = new Account(AccountId.newId(), Currency.INR, AccountType.LIABILITY, inr(0));

    @BeforeEach
    void openAndFund() {
        ledger.open(bank);
        ledger.open(wallet);
        ledger.open(shop);
        ledger.post(transfer(bank, wallet, 1000));
    }

    // --- IdempotencyKey ---

    @Test
    void keyMustBeNonBlankAndAtMost255Characters() {
        assertThatThrownBy(() -> new IdempotencyKey(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new IdempotencyKey("  ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new IdempotencyKey("x".repeat(256))).isInstanceOf(IllegalArgumentException.class);
        assertThat(new IdempotencyKey("x".repeat(255)).value()).hasSize(255);
    }

    // --- Sequential retries ---

    @Test
    void retryWithTheSameKeyReturnsTheFirstResultAndMovesMoneyOnce() {
        IdempotencyKey key = new IdempotencyKey("pay-shop-1");

        TransferResult first = ledger.post(transfer(wallet, shop, 300), key);
        TransferResult retry = ledger.post(transfer(wallet, shop, 300), key); // rebuilt: a new TransferId

        assertThat(retry).isEqualTo(first); // the original result, original transfer id included
        assertThat(ledger.balance(wallet.id())).isEqualTo(inr(700));
        assertThat(ledger.history(shop.id())).hasSize(1);
    }

    @Test
    void sameKeyForADifferentRequestIsRefused() {
        IdempotencyKey key = new IdempotencyKey("pay-shop-1");
        ledger.post(transfer(wallet, shop, 300), key);

        assertThatThrownBy(() -> ledger.post(transfer(wallet, shop, 999), key))
                .isInstanceOf(IdempotencyKeyReusedException.class)
                .hasMessageContaining("pay-shop-1");
        assertThat(ledger.balance(wallet.id())).isEqualTo(inr(700));
    }

    @Test
    void differentKeysAreDifferentOperations() {
        ledger.post(transfer(wallet, shop, 300), new IdempotencyKey("a"));
        ledger.post(transfer(wallet, shop, 300), new IdempotencyKey("b"));

        assertThat(ledger.balance(wallet.id())).isEqualTo(inr(400));
    }

    @Test
    void aRejectionIsRememberedEvenAfterMoneyArrives() {
        IdempotencyKey key = new IdempotencyKey("big-payment");
        TransferResult first = ledger.post(transfer(wallet, shop, 5000), key); // only 1000 in the wallet
        ledger.post(transfer(bank, wallet, 10_000)); // money arrives

        TransferResult retry = ledger.post(transfer(wallet, shop, 5000), key);

        assertThat(first).isInstanceOf(TransferResult.Rejected.class);
        assertThat(retry).isEqualTo(first); // same key, same result: a fresh attempt needs a new key
    }

    // --- Concurrent retries ---

    @Test
    void fiftyThreadsSendingTheSameKeyAtOnceRunItOnce() throws Exception {
        IdempotencyKey key = new IdempotencyKey("pay-shop-concurrent");
        int threads = 50;
        CountDownLatch start = new CountDownLatch(1);
        Queue<TransferResult> results = new ConcurrentLinkedQueue<>();

        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            for (int t = 0; t < threads; t++) {
                pool.execute(() -> {
                    try {
                        start.await();
                        results.add(ledger.post(transfer(wallet, shop, 300), key));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
            }
            start.countDown();
        }

        assertThat(results).hasSize(threads);
        assertThat(results).allSatisfy(r -> assertThat(r).isInstanceOf(TransferResult.Committed.class));
        assertThat(results.stream().distinct()).hasSize(1); // all 50 got the very same result
        assertThat(ledger.balance(wallet.id())).isEqualTo(inr(700)); // moved once
        assertThat(ledger.history(shop.id())).hasSize(1);
    }

    // --- helpers ---

    private static Transfer transfer(Account debit, Account credit, long amount) {
        return new Transfer(
                TransferId.newId(), List.of(new Entry(debit.id(), inr(amount)), new Entry(credit.id(), inr(-amount))));
    }

    private static Money inr(long amount) {
        return new Money(amount, Currency.INR);
    }
}
