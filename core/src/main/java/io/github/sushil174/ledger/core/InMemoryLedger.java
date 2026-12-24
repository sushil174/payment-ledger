package io.github.sushil174.ledger.core;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;


public final class InMemoryLedger {
    private final Clock clock;
    private final Map<AccountId, Account> accounts = new HashMap<>();
    private final Map<AccountId, List<PostedEntry>> entriesByAccount = new HashMap<>();
    private long nextSequence = 1;

    public InMemoryLedger(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public void open(Account account) {
        Objects.requireNonNull(account, "account");
        if(accounts.putIfAbsent(account.id(), account) != null) {
            throw new DuplicateAccountException(account.id());
        }
        entriesByAccount.put(account.id(), new ArrayList<>());
    }

    public Optional<Account> findAccount(AccountId id) {
        return Optional.ofNullable(accounts.get(id));
    }

    public Money balance(AccountId id) {
        Account account = requireAccount(id);
        return account.type().balanceFrom(rawSum(account));
    }  

    public TransferResult post(Transfer transfer) {

        Objects.requireNonNull(transfer, "transfer");

        for(Entry entry : transfer.entries()) {
            Optional<Account> found = findAccount(entry.accountId());

            if(found.isEmpty()) {
                return new TransferResult.Rejected(
                    RejectionReason.ACCOUNT_NOT_FOUND, "Account not found: " + entry.accountId());
            }

            Account account = found.get();
            if(account.currency() != transfer.currency()) {
                return new TransferResult.Rejected(RejectionReason.CURRENCY_MISMATCH,
                    "Account " + account.id() + " holds " + account.currency()
                    + ", transfer is in " + transfer.currency());
            }

            // Safe to check one entry at a time: a transfer names each account at most once.

            Money newBalance = account.type().balanceFrom(rawSum(account).plus(entry.amount()));

            if (!account.allowsBalance(newBalance)) {
                return new TransferResult.Rejected(RejectionReason.INSUFFICIENT_FUNDS,
                    "Account " + account.id() + " balance would be " + newBalance.amount());
            }
        }

        Instant now = clock.instant();
        for(Entry entry : transfer.entries()) {
            entriesByAccount.get(entry.accountId()).add(
                new PostedEntry(nextSequence++, transfer.id(), entry.accountId(), entry.amount(), now));
        }

        return new TransferResult.Committed(transfer);
    } 

    private Money rawSum(Account account) {
    return entriesByAccount.get(account.id()).stream()
            .map(PostedEntry::amount)
            .reduce(new Money(0, account.currency()), Money::plus);
    }

    public List<PostedEntry> history(AccountId id) {
        requireAccount(id);
        return List.copyOf(entriesByAccount.get(id).reversed());
    }

    private Account requireAccount(AccountId id) {
        return findAccount(id).orElseThrow(() -> new AccountNotFoundException(id));
    }

}