package io.github.sushil174.ledger.core;

import java.util.Objects;
import java.util.Optional;

/**
 * An account holding money in one currency. An entity: its identity is its id, so two accounts
 * are equal when their ids are equal, whatever their other fields say.
 */
public final class Account {

    private final AccountId id;
    private final Currency currency;
    private final AccountType type;
    private final Money floor; // null means no floor

    public Account(AccountId id, Currency currency, AccountType type) {
        this(id, currency, type, null);
    }

    public Account(AccountId id, Currency currency, AccountType type, Money floor) {
        this.id = Objects.requireNonNull(id, "id");
        this.currency = Objects.requireNonNull(currency, "currency");
        this.type = Objects.requireNonNull(type, "type");
        if (floor != null && floor.currency() != currency) {
            throw new IllegalArgumentException(
                    "Floor currency " + floor.currency() + " differs from account currency " + currency);
        }
        this.floor = floor;
    }

    public AccountId id() {
        return id;
    }

    public Currency currency() {
        return currency;
    }

    public AccountType type() {
        return type;
    }

    public Optional<Money> floor() {
        return Optional.ofNullable(floor);
    }

    /** Whether this account may have the given balance (as {@link AccountType#balanceFrom} reads it). */
    public boolean allowsBalance(Money balance) {
        if (balance.currency() != currency) {
            throw new IllegalArgumentException(
                    "Balance currency " + balance.currency() + " differs from account currency " + currency);
        }
        return floor == null || balance.amount() >= floor.amount();
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Account other && id.equals(other.id);
    }

    @Override
    public int hashCode() {
        return id.hashCode();
    }

    @Override
    public String toString() {
        return "Account[" + id + ", " + currency + ", " + type + (floor == null ? "" : ", floor " + floor) + "]";
    }
}
