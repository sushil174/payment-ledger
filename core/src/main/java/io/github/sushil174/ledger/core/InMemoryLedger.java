package io.github.sushil174.ledger.core;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

/**
 * A ledger held in memory. Thread-safe: each account has its own lock, so transfers that share no
 * account run in parallel. A transfer holds the locks of all its accounts while it checks and writes.
 */
public final class InMemoryLedger {

    /** Everything the ledger keeps for one account, guarded by its own lock. */
    private static final class AccountState {
        final Account account;
        final ReentrantLock lock = new ReentrantLock();
        final List<PostedEntry> entries = new ArrayList<>(); // guarded by lock
        Money rawBalance; // guarded by lock; must equal summing entries

        AccountState(Account account) {
            this.account = account;
            this.rawBalance = new Money(0, account.currency());
        }
    }

    private final Clock clock;
    private final Map<AccountId, AccountState> states = new ConcurrentHashMap<>();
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
            return state.account.type().balanceFrom(state.rawBalance);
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

        // 2. Lock every account of the transfer, always in ascending id order. One global order for
        //    every thread means no circular wait, so no deadlock. Locking in entry order deadlocks
        //    (A->B and B->A at the same moment). Release order does not matter: unlocking never blocks.
        List<AccountState> lockOrder = involved.stream()
                .sorted(Comparator.comparing(state -> state.account.id()))
                .toList();

        for (AccountState state : lockOrder) {
            state.lock.lock();
        }

        try {
            return checkAndWrite(transfer, involved);
        } finally {
            for (AccountState state : lockOrder) {
                state.lock.unlock();
            }
        }
    }

    /** Runs with every account of the transfer locked. {@code involved.get(i)} is entry i's account. */
    private TransferResult checkAndWrite(Transfer transfer, List<AccountState> involved) {
        List<Entry> entries = transfer.entries();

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
            Money newBalance =
                    account.type().balanceFrom(involved.get(i).rawBalance.plus(entry.amount()));
            if (!account.allowsBalance(newBalance)) {
                return new TransferResult.Rejected(
                        RejectionReason.INSUFFICIENT_FUNDS,
                        "Account " + account.id() + " balance would be " + newBalance.amount());
            }
        }

        // All checks passed: write every entry and move every balance.
        Instant now = clock.instant();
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

    private AccountState requireState(AccountId id) {
        AccountState state = states.get(id);
        if (state == null) {
            throw new AccountNotFoundException(id);
        }
        return state;
    }
}
