package io.github.sushil174.ledger.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.management.ManagementFactory;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class LedgerConcurrencyTest {
    private static final int THREADS = 1_000;
    private static final int TRANSFER_PER_THREAD = 100;
    private static final int WALLETS = 20;
    private static final int STARTING_BALANCE = 10_000;

    private final InMemoryLedger ledger = new InMemoryLedger(Clock.systemUTC());
    private final Account bank = new Account(AccountId.newId(), Currency.INR, AccountType.ASSET);
    private final List<Account> wallets = new ArrayList<>();

    @Test
    void randomConcurrentPaymentsKeepEveryInvariant() throws Exception {
        ledger.open(bank);
        for (int i = 0; i < WALLETS; i++) {
            Account wallet = new Account(AccountId.newId(), Currency.INR, AccountType.LIABILITY, inr(0));
            ledger.open(wallet);
            wallets.add(wallet);
            ledger.post(payment(bank, wallet, STARTING_BALANCE));
        }

        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                THREADS,
                THREADS,
                0,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(THREADS),
                daemonThreads(),
                new ThreadPoolExecutor.AbortPolicy());

        CountDownLatch ready = new CountDownLatch(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        Queue<Throwable> errors = new ConcurrentLinkedQueue<>();
        AtomicInteger committed = new AtomicInteger();

        for (int t = 0; t < THREADS; t++) {
            pool.execute(() -> {
                ready.countDown();
                try {
                    start.await();
                    ThreadLocalRandom random = ThreadLocalRandom.current();
                    for (int i = 0; i < TRANSFER_PER_THREAD; i++) {
                        Account from = wallets.get(random.nextInt(WALLETS));
                        Account to = wallets.get(random.nextInt(WALLETS));

                        if (from.equals(to)) {
                            continue;
                        }

                        TransferResult result = ledger.post(payment(from, to, random.nextLong(1, 101)));
                        if (result instanceof TransferResult.Committed) {
                            committed.incrementAndGet();
                        }
                    }
                } catch (Throwable e) {
                    errors.add(e);
                }
            });
        }

        // A checker thread verifies the whole ledger again and again WHILE the transfers run.
        // Every snapshot must be consistent, even mid-storm.
        AtomicBoolean stormOver = new AtomicBoolean(false);
        AtomicInteger checks = new AtomicInteger();
        Queue<String> midStormViolations = new ConcurrentLinkedQueue<>();
        Thread checker = Thread.ofPlatform().daemon().start(() -> {
            while (!stormOver.get()) {
                midStormViolations.addAll(ledger.checkInvariants());
                checks.incrementAndGet();
            }
        });

        ready.await();
        start.countDown();
        pool.shutdown();
        boolean finished = pool.awaitTermination(20, TimeUnit.SECONDS);
        stormOver.set(true);
        checker.join();

        long[] deadlocked = ManagementFactory.getThreadMXBean().findDeadlockedThreads(); // null if none
        assertThat(finished)
                .as(
                        "all threads finished; the JVM reports %d deadlocked threads",
                        deadlocked == null ? 0 : deadlocked.length)
                .isTrue();
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(errors).as("exceptions thrown inside threads").isEmpty();

        List<Account> all = new ArrayList<>(wallets);
        all.add(bank);

        long rawTotal = 0;
        Set<Long> sequences = new HashSet<>();
        int entryCount = 0;
        for (Account account : all) {
            List<PostedEntry> history = ledger.history(account.id());
            long rawFromEntries =
                    history.stream().mapToLong(e -> e.amount().amount()).sum();
            Money stored = ledger.balance(account.id());

            softly.assertThat(stored)
                    .as("invariant 4: stored balance equals sum of entries, account %s", account.id())
                    .isEqualTo(account.type().balanceFrom(inr(rawFromEntries)));
            softly.assertThat(account.allowsBalance(account.type().balanceFrom(inr(rawFromEntries))))
                    .as(
                            "invariant 3: account %s stays above its floor, entries sum to %s",
                            account.id(), rawFromEntries)
                    .isTrue();

            rawTotal += rawFromEntries;
            entryCount += history.size();
            history.forEach(e -> sequences.add(e.sequence()));
        }

        softly.assertThat(rawTotal)
                .as("invariant 2: the whole ledger sums to zero")
                .isZero();
        softly.assertThat(entryCount)
                .as("no entry lost: 2 per committed transfer + 2 per funding")
                .isEqualTo(2 * committed.get() + 2 * WALLETS);
        softly.assertThat(sequences).as("every sequence number is unique").hasSize(entryCount);
        softly.assertThat(checks.get()).as("the checker ran during the storm").isPositive();
        softly.assertThat(midStormViolations).as("violations seen mid-storm").isEmpty();
        softly.assertThat(ledger.checkInvariants())
                .as("violations after the storm")
                .isEmpty();
        softly.assertAll();
    }

    private static Transfer payment(Account debit, Account credit, long amount) {
        return new Transfer(
                TransferId.newId(), List.of(new Entry(debit.id(), inr(amount)), new Entry(credit.id(), inr(-amount))));
    }

    /**
     * Daemon threads do not keep the JVM alive. If the threads deadlock, the test can still fail
     * and the JVM exit instead of hanging forever.
     */
    private static ThreadFactory daemonThreads() {
        return runnable -> {
            Thread thread = new Thread(runnable);
            thread.setDaemon(true);
            return thread;
        };
    }

    private static Money inr(long amount) {
        return new Money(amount, Currency.INR);
    }
}
