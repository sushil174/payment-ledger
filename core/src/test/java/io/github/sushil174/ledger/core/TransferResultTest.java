package io.github.sushil174.ledger.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class TransferResultTest {

    /** How a caller handles a result: a switch with no default, so the compiler checks every case is covered. */
    private static String describe(TransferResult result) {
        return switch (result) {
            case TransferResult.Committed(Transfer transfer) ->
                "committed " + transfer.entries().size() + " entries";
            case TransferResult.Rejected(RejectionReason reason, String detail) -> "rejected: " + reason;
        };
    }

    private static Transfer deposit() {
        return new Transfer(
                TransferId.newId(),
                List.of(
                        new Entry(AccountId.newId(), new Money(500, Currency.INR)),
                        new Entry(AccountId.newId(), new Money(-500, Currency.INR))));
    }

    @Test
    void committedCarriesTheTransfer() {
        Transfer transfer = deposit();
        TransferResult result = new TransferResult.Committed(transfer);

        assertThat(describe(result)).isEqualTo("committed 2 entries");
    }

    @Test
    void rejectedCarriesAReasonAndDetail() {
        TransferResult result =
                new TransferResult.Rejected(RejectionReason.INSUFFICIENT_FUNDS, "wallet balance would be -100");

        assertThat(describe(result)).isEqualTo("rejected: INSUFFICIENT_FUNDS");
    }

    @Test
    void everyReasonHasAMessage() {
        for (RejectionReason reason : RejectionReason.values()) {
            assertThat(reason.message()).isNotBlank();
        }
    }

    @Test
    void refusesNulls() {
        assertThatThrownBy(() -> new TransferResult.Committed(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new TransferResult.Rejected(null, "x")).isInstanceOf(NullPointerException.class);
    }
}
