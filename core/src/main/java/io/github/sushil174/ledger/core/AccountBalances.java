package io.github.sushil174.ledger.core;

/**
 * An account's three balances, read together under the account's lock so they agree:
 * posted (the sum of entries), pending (open holds) and available (posted minus pending).
 */
public record AccountBalances(Money posted, Money pending, Money available) {}
