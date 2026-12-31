package io.github.sushil174.ledger.core;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

/**
 * A ledger held in memory. Thread-safe: each account has its own lock, so transfers that share no
 * account run in parallel. A transfer holds the locks of all its accounts while it checks and writes.
 */
public final class InMemoryLedger {

    private enum HoldStatus {
        OPEN,
        CAPTURED,
        VOIDED
    }

    /** A hold and where it stands. Expiry is not a status: it is read from the clock (lazy expiry). */
    private record HoldRecord(Hold hold, HoldStatus status) {
        boolean isOpenAt(Instant now) {
            return status == HoldStatus.OPEN && !hold.isExpiredAt(now);
        }
    }

    /** Everything the ledger keeps for one account, guarded by its own lock. */
    private static final class AccountState {
        final Account account;
        final ReentrantLock lock = new ReentrantLock();
        final List<PostedEntry> entries = new ArrayList<>(); // guarded by lock
        final Map<HoldId, HoldRecord> holds = new HashMap<>(); // guarded by lock
        Money rawBalance; // guarded by lock; must equal summing entries

        AccountState(Account account) {
            this.account = account;
            this.rawBalance = new Money(0, account.currency());
        }

        /** Call with the lock held. */
        Money posted() {
            return account.type().balanceFrom(rawBalance);
        }

        /** Call with the lock held. The sum of holds still open at {@code now}. */
        Money pending(Instant now) {
            return holds.values().stream()
                    .filter(record -> record.isOpenAt(now))
                    .map(record -> record.hold().amount())
                    .reduce(new Money(0, account.currency()), Money::plus);
        }
    }

    /**
     * One call made with an idempotency key: what was asked, and its result. The result is a future
     * so that callers who arrive while the first call is still running can wait for it.
     */
    private record IdempotentCall(List<Entry> request, CompletableFuture<TransferResult> result) {}

    private final Clock clock;
    private final Map<IdempotencyKey, IdempotentCall> calls = new ConcurrentHashMap<>();
    private final Map<AccountId, AccountState> states = new ConcurrentHashMap<>();
    private final Map<HoldId, AccountId> holdIndex = new ConcurrentHashMap<>(); // which account holds it
    private final AtomicLong nextSequence = new AtomicLong(1);

    public InMemoryLedger(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public void open(Account account) {
        Objects.requireNonNull(account, "account");
        if (states.putIfAbsent(account.id(), new AccountState(account)) != null) {
            throw new DuplicateAccountException(account.id());
        }
    }

    public Optional<Account> findAccount(AccountId id) {
        // No lock: an Account is immutable and the map is concurrent.
        return Optional.ofNullable(states.get(id)).map(state -> state.account);
    }

    /** The balance as the account's type reads it: an asset's raw sum, a liability's negated. */
    public Money balance(AccountId id) {
        AccountState state = requireState(id);
        state.lock.lock();
        try {
            return state.posted();
        } finally {
            state.lock.unlock();
        }
    }

    /** Posted, pending and available, read together under the account's lock so they agree. */
    public AccountBalances balances(AccountId id) {
        AccountState state = requireState(id);
        state.lock.lock();
        try {
            Money posted = state.posted();
            Money pending = state.pending(clock.instant());
            return new AccountBalances(posted, pending, posted.minus(pending));
        } finally {
            state.lock.unlock();
        }
    }

    /**
     * Reserves {@code amount} on an account for {@code ttl}. The account's available balance drops by
     * the amount; its posted balance does not change.
     */
    public HoldResult placeHold(HoldId id, AccountId accountId, Money amount, Duration ttl) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(ttl, "ttl");
        if (ttl.isNegative() || ttl.isZero()) {
            throw new IllegalArgumentException("A hold must last a positive time, got " + ttl);
        }
        Hold hold = new Hold(id, accountId, amount, clock.instant().plus(ttl)); // validates the amount

        AccountState state = states.get(accountId);
        if (state == null) {
            return new HoldResult.Rejected(RejectionReason.ACCOUNT_NOT_FOUND, "Account not found: " + accountId);
        }
        if (amount.currency() != state.account.currency()) {
            return new HoldResult.Rejected(
                    RejectionReason.CURRENCY_MISMATCH,
                    "Account " + accountId + " holds " + state.account.currency() + ", hold is in "
                            + amount.currency());
        }
        if (holdIndex.putIfAbsent(id, accountId) != null) {
            throw new DuplicateHoldException(id);
        }

        state.lock.lock();
        try {
            Money availableAfter =
                    state.posted().minus(state.pending(clock.instant())).minus(amount);
            if (!state.account.allowsBalance(availableAfter)) {
                holdIndex.remove(id); // never placed, so the id may be used again
                return new HoldResult.Rejected(
                        RejectionReason.INSUFFICIENT_FUNDS,
                        "Account " + accountId + " available balance would be " + availableAfter.amount());
            }
            state.holds.put(id, new HoldRecord(hold, HoldStatus.OPEN));
            return new HoldResult.Placed(hold);
        } finally {
            state.lock.unlock();
        }
    }

    /**
     * Posts a transfer, all or nothing. Every check runs before any entry is written, so a
     * rejected transfer changes nothing.
     */
    public TransferResult post(Transfer transfer) {
        Objects.requireNonNull(transfer, "transfer");

        // 1. Find every account. Accounts are never removed, so no lock is needed to look them up.
        List<AccountState> involved = new ArrayList<>();
        for (Entry entry : transfer.entries()) {
            AccountState state = states.get(entry.accountId());
            if (state == null) {
                return new TransferResult.Rejected(
                        RejectionReason.ACCOUNT_NOT_FOUND, "Account not found: " + entry.accountId());
            }
            involved.add(state);
        }

        // 2. Lock every account of the transfer (in id order: see lockAll), then check and write.
        List<AccountState> locked = lockAll(involved);
        try {
            return checkAndWrite(transfer, involved);
        } finally {
            unlockAll(locked);
        }
    }

    /**
     * Posts a transfer at most once per key. A retry with the same key and the same entries returns
     * the first call's result, even a rejection, and runs nothing. Callers who arrive while the first
     * call is running wait for its result. The same key with different entries is a client bug.
     */
    public TransferResult post(Transfer transfer, IdempotencyKey key) {
        Objects.requireNonNull(transfer, "transfer");
        Objects.requireNonNull(key, "key");

        // Compare entries, not the whole Transfer: a client rebuilding its request gets a new TransferId.
        IdempotentCall mine = new IdempotentCall(transfer.entries(), new CompletableFuture<>());

        // Atomically claim the key with a cheap placeholder. Not computeIfAbsent(key, k -> post(...)):
        // that would run the slow post while ConcurrentHashMap holds an internal lock on part of the map.
        IdempotentCall existing = calls.putIfAbsent(key, mine);
        if (existing != null) {
            if (!existing.request().equals(transfer.entries())) {
                throw new IdempotencyKeyReusedException(key);
            }
            return awaitResult(existing.result()); // done already, or wait for the first caller
        }

        // We claimed the key: run the transfer, outside the map.
        try {
            TransferResult result = post(transfer);
            mine.result().complete(result); // wakes every waiter
            return result;
        } catch (RuntimeException e) {
            calls.remove(key, mine); // an unexpected failure is not a result: let a retry run again
            mine.result().completeExceptionally(e);
            throw e;
        }
    }

    private static TransferResult awaitResult(CompletableFuture<TransferResult> result) {
        try {
            return result.join();
        } catch (CompletionException e) {
            // join() wraps the first caller's exception; rethrow the original.
            if (e.getCause() instanceof RuntimeException cause) {
                throw cause;
            }
            throw e;
        }
    }

    /**
     * Captures an open hold: moves its whole amount from the held account to {@code destination}.
     * Fails if the hold was already captured or voided, or has expired. Capturing into the account
     * that holds the hold is a caller bug and throws, whatever state the hold is in.
     */
    public TransferResult capture(HoldId holdId, AccountId destination) {
        Objects.requireNonNull(holdId, "holdId");
        Objects.requireNonNull(destination, "destination");

        AccountId holder = holdIndex.get(holdId);
        if (holder == null) {
            return new TransferResult.Rejected(RejectionReason.HOLD_NOT_FOUND, "Hold not found: " + holdId);
        }
        if (holder.equals(destination)) {
            throw new IllegalArgumentException(
                    "Cannot capture hold " + holdId + " into the account that holds it: " + holder);
        }
        AccountState source = states.get(holder);
        AccountState target = states.get(destination);
        if (target == null) {
            return new TransferResult.Rejected(RejectionReason.ACCOUNT_NOT_FOUND, "Account not found: " + destination);
        }

        List<AccountState> locked = lockAll(List.of(source, target));
        try {
            HoldRecord record = source.holds.get(holdId);
            RejectionReason closed = whyNotOpen(record, clock.instant());
            if (closed != null) {
                return new TransferResult.Rejected(closed, closed.message() + ": " + holdId);
            }

            // The hold is in balance terms; turn "the source's balance drops by amount" into raw entries.
            Money sourceRaw =
                    source.account.type().rawFrom(record.hold().amount().negate());
            Transfer transfer = new Transfer(
                    TransferId.newId(),
                    List.of(new Entry(holder, sourceRaw), new Entry(destination, sourceRaw.negate())));

            // Close the hold first so its money is no longer pending, then post through the normal checks.
            source.holds.put(holdId, new HoldRecord(record.hold(), HoldStatus.CAPTURED));
            TransferResult result = checkAndWrite(transfer, List.of(source, target));
            if (result instanceof TransferResult.Rejected) {
                source.holds.put(holdId, record); // nothing was written: reopen the hold
            }
            return result;
        } finally {
            unlockAll(locked);
        }
    }

    /** Releases an open hold without moving any money. */
    public HoldResult voidHold(HoldId holdId) {
        Objects.requireNonNull(holdId, "holdId");
        AccountId holder = holdIndex.get(holdId);
        if (holder == null) {
            return new HoldResult.Rejected(RejectionReason.HOLD_NOT_FOUND, "Hold not found: " + holdId);
        }
        AccountState state = states.get(holder);
        state.lock.lock();
        try {
            HoldRecord record = state.holds.get(holdId);
            RejectionReason closed = whyNotOpen(record, clock.instant());
            if (closed != null) {
                return new HoldResult.Rejected(closed, closed.message() + ": " + holdId);
            }
            state.holds.put(holdId, new HoldRecord(record.hold(), HoldStatus.VOIDED));
            return new HoldResult.Voided(record.hold());
        } finally {
            state.lock.unlock();
        }
    }

    /** Call with the hold's account locked. Null if the hold is open; otherwise why it is not. */
    private static RejectionReason whyNotOpen(HoldRecord record, Instant now) {
        if (record == null) {
            // placeHold publishes the id in holdIndex before it stores the record, so a capture or void
            // racing a placeHold can find the id but no record yet. The hold does not exist yet.
            return RejectionReason.HOLD_NOT_FOUND;
        }
        if (record.status() != HoldStatus.OPEN) {
            return RejectionReason.HOLD_NOT_OPEN;
        }
        if (record.hold().isExpiredAt(now)) {
            return RejectionReason.HOLD_EXPIRED;
        }
        return null;
    }

    /**
     * Locks the given accounts in ascending id order and returns them in that order. One global
     * order for every thread means no circular wait, so no deadlock; locking in the order a
     * transfer lists its entries deadlocks (A->B and B->A at the same moment).
     */
    private static List<AccountState> lockAll(List<AccountState> accounts) {
        List<AccountState> lockOrder = accounts.stream()
                .sorted(Comparator.comparing(state -> state.account.id()))
                .toList();
        for (AccountState state : lockOrder) {
            state.lock.lock();
        }
        return lockOrder;
    }

    /** Release order does not matter: unlocking never blocks. */
    private static void unlockAll(List<AccountState> locked) {
        for (AccountState state : locked) {
            state.lock.unlock();
        }
    }

    /** Runs with every account of the transfer locked. {@code involved.get(i)} is entry i's account. */
    private TransferResult checkAndWrite(Transfer transfer, List<AccountState> involved) {
        List<Entry> entries = transfer.entries();
        Instant now = clock.instant(); // one reading for the whole transfer: holds and postedAt agree

        // Check every entry. Return at the first problem, before anything is written.
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            Account account = involved.get(i).account;
            if (account.currency() != transfer.currency()) {
                return new TransferResult.Rejected(
                        RejectionReason.CURRENCY_MISMATCH,
                        "Account " + account.id() + " holds " + account.currency() + ", transfer is in "
                                + transfer.currency());
            }
            // Safe to check one entry at a time: a transfer names each account at most once.
            // The floor applies to the AVAILABLE balance, so held money cannot be spent twice.
            AccountState state = involved.get(i);
            Money availableAfter = account.type()
                    .balanceFrom(state.rawBalance.plus(entry.amount()))
                    .minus(state.pending(now));
            if (!account.allowsBalance(availableAfter)) {
                return new TransferResult.Rejected(
                        RejectionReason.INSUFFICIENT_FUNDS,
                        "Account " + account.id() + " available balance would be " + availableAfter.amount());
            }
        }

        // All checks passed: write every entry and move every balance.
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            AccountState state = involved.get(i);
            long sequence = nextSequence.getAndIncrement(); // shared by all accounts: atomic, not a lock
            state.entries.add(new PostedEntry(sequence, transfer.id(), entry.accountId(), entry.amount(), now));
            state.rawBalance = state.rawBalance.plus(entry.amount());
        }
        return new TransferResult.Committed(transfer);
    }

    /** The account's entries, newest first. A copy: the caller cannot change the ledger through it. */
    public List<PostedEntry> history(AccountId id) {
        AccountState state = requireState(id);
        state.lock.lock();
        try {
            return List.copyOf(state.entries.reversed());
        } finally {
            state.lock.unlock();
        }
    }

    /**
     * Checks invariants 1 to 5 over a consistent snapshot and returns every violation found (empty
     * means healthy). Locks every account, in id order, before reading anything: reading accounts one
     * at a time would see some accounts before a transfer and others after it, and report false
     * alarms. While it runs, every transfer waits.
     */
    public List<String> checkInvariants() {
        List<AccountState> locked = lockAll(List.copyOf(states.values()));
        try {
            Instant now = clock.instant();
            List<String> violations = new ArrayList<>();
            Map<Currency, Long> rawTotalByCurrency = new EnumMap<>(Currency.class);
            Map<TransferId, Long> sumByTransfer = new HashMap<>();
            Set<Long> sequences = new HashSet<>();

            for (AccountState state : locked) {
                AccountId id = state.account.id();
                long sumOfEntries = 0;
                long previousSequence = Long.MIN_VALUE;
                for (PostedEntry entry : state.entries) {
                    long amount = entry.amount().amount();
                    sumOfEntries = Math.addExact(sumOfEntries, amount);
                    sumByTransfer.merge(entry.transferId(), amount, Math::addExact);
                    if (entry.sequence() <= previousSequence) {
                        violations.add("invariant 5: account " + id + " entry " + entry.sequence()
                                + " is out of order after " + previousSequence);
                    }
                    previousSequence = entry.sequence();
                    if (!sequences.add(entry.sequence())) {
                        violations.add("invariant 5: sequence " + entry.sequence() + " is used twice");
                    }
                }

                if (sumOfEntries != state.rawBalance.amount()) {
                    violations.add("invariant 4: account " + id + " stores raw balance " + state.rawBalance.amount()
                            + " but its entries sum to " + sumOfEntries);
                }
                Money available = state.posted().minus(state.pending(now));
                if (!state.account.allowsBalance(available)) {
                    violations.add("invariant 3: account " + id + " available balance " + available.amount()
                            + " is below its floor");
                }
                rawTotalByCurrency.merge(state.account.currency(), state.rawBalance.amount(), Math::addExact);
            }

            rawTotalByCurrency.forEach((currency, total) -> {
                if (total != 0) {
                    violations.add("invariant 2: " + currency + " balances sum to " + total + ", not 0");
                }
            });
            sumByTransfer.forEach((transferId, sum) -> {
                if (sum != 0) {
                    violations.add("invariant 1: transfer " + transferId + " sums to " + sum + ", not 0");
                }
            });
            return violations;
        } finally {
            unlockAll(locked);
        }
    }

    /**
     * For tests only: changes an account's stored balance without an entry, as a lost update would,
     * so tests can prove {@link #checkInvariants()} notices.
     */
    void skewRawBalanceForTesting(AccountId id, long rawDelta) {
        AccountState state = requireState(id);
        state.lock.lock();
        try {
            state.rawBalance = state.rawBalance.plus(new Money(rawDelta, state.account.currency()));
        } finally {
            state.lock.unlock();
        }
    }

    private AccountState requireState(AccountId id) {
        AccountState state = states.get(id);
        if (state == null) {
            throw new AccountNotFoundException(id);
        }
        return state;
    }
}
