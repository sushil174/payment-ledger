package io.github.sushil174.ledger.core;

/** An attempt to open an account with an id that is already in use. */
public final class DuplicateAccountException extends LedgerException {

    private final AccountId accountId;

    public DuplicateAccountException(AccountId accountId) {
        super("Account already exists: " + accountId);
        this.accountId = accountId;
    }

    public AccountId accountId() {
        return accountId;
    }
}
