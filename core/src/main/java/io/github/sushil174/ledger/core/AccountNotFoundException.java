package io.github.sushil174.ledger.core;

/** An account id the ledger does not know. Maps to HTTP 404 in the API. */
public final class AccountNotFoundException extends LedgerException {

    private final AccountId accountId;

    public AccountNotFoundException(AccountId accountId) {
        super("Account not found: " + accountId);
        this.accountId = accountId;
    }

    public AccountId accountId() {
        return accountId;
    }
}
