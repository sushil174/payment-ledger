package io.github.sushil174.ledger.core;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * A ledger held in memory. Thread-safe: every public method holds the ledger's single lock
 * ({@code synchronized} on {@code this}), so only one thread reads or writes at a time.
 */
public final class InMemoryLedger {

    /** Everything the ledger keeps for one account. */
    private static final class AccountState {
        final Account account;
        final List<PostedEntry> entries = new ArrayList<>();
        Money rawBalance; // the running sum of entries; must always equal summing them

        AccountState(Account account) {
            this.account = account;
            this.rawBalance = new Money(0, account.currency());
        }
    }

    private final Clock clock;
    private final Map<AccountId, AccountState> states = new HashMap<>();
    private long nextSequence = 1;

    public InMemoryLedger(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public synchronized void open(Account account) {
        Objects.requireNonNull(account, "account");
        if (states.putIfAbsent(account.id(), new AccountState(account)) != null) {
            throw new DuplicateAccountException(account.id());
        }
    }

    public synchronized Optional<Account> findAccount(AccountId id) {
        return Optional.ofNullable(states.get(id)).map(state -> state.account);
    }

    /** The balance as the account's type reads it: an asset's raw sum, a liability's negated. */
    public synchronized Money balance(AccountId id) {
        AccountState state = requireState(id);
        return state.account.type().balanceFrom(state.rawBalance);
    }

    /**
     * Posts a transfer, all or nothing. Every check runs before any entry is written, so a
     * rejected transfer changes nothing.
     */
    public synchronized TransferResult post(Transfer transfer) {
        Objects.requireNonNull(transfer, "transfer");

        // 1. Check every entry. Return at the first problem, before anything is written.
        for (Entry entry : transfer.entries()) {
            AccountState state = states.get(entry.accountId());
            if (state == null) {
                return new TransferResult.Rejected(
                        RejectionReason.ACCOUNT_NOT_FOUND, "Account not found: " + entry.accountId());
            }
            Account account = state.account;
            if (account.currency() != transfer.currency()) {
                return new TransferResult.Rejected(RejectionReason.CURRENCY_MISMATCH,
                        "Account " + account.id() + " holds " + account.currency()
                                + ", transfer is in " + transfer.currency());
            }
            // Safe to check one entry at a time: a transfer names each account at most once.
            Money newBalance = account.type().balanceFrom(state.rawBalance.plus(entry.amount()));
            if (!account.allowsBalance(newBalance)) {
                return new TransferResult.Rejected(RejectionReason.INSUFFICIENT_FUNDS,
                        "Account " + account.id() + " balance would be " + newBalance.amount());
            }
        }

        // 2. All checks passed: write every entry and move every balance.
        Instant now = clock.instant();
        for (Entry entry : transfer.entries()) {
            AccountState state = states.get(entry.accountId());
            state.entries.add(new PostedEntry(nextSequence++, transfer.id(), entry.accountId(), entry.amount(), now));
            state.rawBalance = state.rawBalance.plus(entry.amount());
        }
        return new TransferResult.Committed(transfer);
    }

    /** The account's entries, newest first. A copy: the caller cannot change the ledger through it. */
    public synchronized List<PostedEntry> history(AccountId id) {
        return List.copyOf(requireState(id).entries.reversed());
    }

    private AccountState requireState(AccountId id) {
        AccountState state = states.get(id);
        if (state == null) {
            throw new AccountNotFoundException(id);
        }
        return state;
    }
}
