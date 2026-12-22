package io.github.sushil174.ledger.core;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;


public record Transfer (TransferId id, List<Entry> entries) {
    public Transfer {
        Objects.requireNonNull(id, "id");
        entries = List.copyOf(entries);

        if(entries.size() < 2) {
            throw new IllegalArgumentException("A transfer need at least 2 entries, got " + entries.size());
        }

        Currency currency = entries.getFirst().amount().currency();
        Set<AccountId> seen = new HashSet<>();

        Money sum = new Money(0, currency);

        for(Entry entry: entries) {
            if (entry.amount().currency() != currency) {
                throw new IllegalArgumentException(
                    "All entries must share one currency: "
                    + currency + " and " + entry.amount().currency()
                );
            }   

            if (!seen.add(entry.accountId())) {
                throw new IllegalArgumentException(
                    "Account " + entry.accountId() + " appears more than once"
                );
            }

            sum = sum.plus(entry.amount());

        }



        if (!sum.isZero()) {
            throw new IllegalArgumentException(
                "Entries must sum to zero, but sum to " + sum.amount()
            );
        }

    }

    public Currency currency() {
        return entries.getFirst().amount().currency();
    }
}











