package io.github.sushil174.ledger.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.statistics.Statistics;

/**
 * Runs random programs of operations against the ledger and a simple model of it, and checks after
 * every step that both gave the same outcome, every balance matches and every invariant holds.
 *
 * <p>Accounts, holds and keys are small indexes into fixed pools so that operations keep colliding.
 * Account 0 is the bank (an asset with no floor); accounts 1 to 3 are wallets (liabilities, floor 0).
 */
class LedgerStateProperties {

    private static final int BANK = 0;
    private static final int ACCOUNTS = 4;
    private static final int HOLDS = 5;
    private static final int KEYS = 3;
    private static final List<String> EVERY_OUTCOME = List.of(
            "Committed",
            "Placed",
            "Voided",
            "ClockAdvanced",
            "Rejected INSUFFICIENT_FUNDS",
            "Rejected HOLD_NOT_FOUND",
            "Rejected HOLD_NOT_OPEN",
            "Rejected HOLD_EXPIRED",
            "throws IdempotencyKeyReusedException",
            "throws DuplicateHoldException",
            "throws IllegalArgumentException");

    sealed interface Op {
        /** Raw +amount on {@code debit}, raw -amount on {@code credit}. */
        record Post(int debit, int credit, long amount) implements Op {}

        record PostWithKey(int key, int debit, int credit, long amount) implements Op {}

        record PlaceHold(int hold, int account, long amount, int ttlSeconds) implements Op {}

        record Capture(int hold, int destination) implements Op {}

        record VoidHold(int hold) implements Op {}

        record AdvanceClock(int seconds) implements Op {}
    }

    @Property(tries = 10_000)
    void ledgerAgreesWithTheModelAfterEveryStep(@ForAll("programs") List<Op> program) {
        RealLedger real = new RealLedger();
        Model model = new Model();
        for (int wallet = 1; wallet < ACCOUNTS; wallet++) {
            Op fund = new Op.Post(BANK, wallet, 1000);
            real.apply(fund);
            model.apply(fund);
        }

        for (int step = 1; step <= program.size(); step++) {
            Op op = program.get(step - 1);
            String expected = model.apply(op);
            String actual = real.apply(op);
            Statistics.label("outcomes").collect(expected);

            assertThat(actual).as("step %d %s: outcome", step, op).isEqualTo(expected);
            for (int account = 0; account < ACCOUNTS; account++) {
                AccountBalances balances = real.ledger.balances(real.accounts[account]);
                assertThat(List.of(
                                balances.posted().amount(),
                                balances.pending().amount(),
                                balances.available().amount()))
                        .as("step %d %s: account %d [posted, pending, available]", step, op, account)
                        .containsExactly(model.posted(account), model.pending(account), model.available(account));
            }
            assertThat(real.ledger.checkInvariants())
                    .as("step %d %s: invariants", step, op)
                    .isEmpty();
        }
        Statistics.label("outcomes").coverage(checker -> {
            for (String outcome : EVERY_OUTCOME) {
                checker.check(outcome).count(c -> c > 0);
            }
        });
    }

    @Provide
    Arbitrary<List<Op>> programs() {
        Arbitrary<Integer> account = Arbitraries.integers().between(0, ACCOUNTS - 1);
        Arbitrary<Integer> hold = Arbitraries.integers().between(0, HOLDS - 1);
        Arbitrary<Integer> key = Arbitraries.integers().between(0, KEYS - 1);
        Arbitrary<Long> amount = Arbitraries.longs().between(1, 1000);

        Arbitrary<Op.Post> post =
                Combinators.combine(account, account, amount).as(Op.Post::new).filter(p -> p.debit() != p.credit());
        Arbitrary<Op.PostWithKey> postWithKey = Combinators.combine(key, account, account, amount)
                .as(Op.PostWithKey::new)
                .filter(p -> p.debit() != p.credit());
        Arbitrary<Op.PlaceHold> placeHold = Combinators.combine(
                        hold, account, amount, Arbitraries.integers().between(1, 30))
                .as(Op.PlaceHold::new);
        Arbitrary<Op.Capture> capture = Combinators.combine(hold, account).as(Op.Capture::new);
        Arbitrary<Op.VoidHold> voidHold = hold.map(Op.VoidHold::new);
        Arbitrary<Op.AdvanceClock> advance =
                Arbitraries.integers().between(1, 20).map(Op.AdvanceClock::new);

        return Arbitraries.<Op>oneOf(post, postWithKey, placeHold, capture, voidHold, advance)
                .list()
                .ofMinSize(1)
                .ofMaxSize(40);
    }

    /** The real ledger, with the fixed pools of accounts, hold ids and keys the program refers to. */
    private static final class RealLedger {
        final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        final InMemoryLedger ledger = new InMemoryLedger(clock);
        final AccountId[] accounts = new AccountId[ACCOUNTS];
        final HoldId[] holds = new HoldId[HOLDS];
        final IdempotencyKey[] keys = new IdempotencyKey[KEYS];

        RealLedger() {
            for (int i = 0; i < ACCOUNTS; i++) {
                accounts[i] = AccountId.newId();
                ledger.open(
                        i == BANK
                                ? new Account(accounts[i], Currency.INR, AccountType.ASSET)
                                : new Account(accounts[i], Currency.INR, AccountType.LIABILITY, inr(0)));
            }
            for (int i = 0; i < HOLDS; i++) {
                holds[i] = HoldId.newId();
            }
            for (int i = 0; i < KEYS; i++) {
                keys[i] = new IdempotencyKey("key-" + i);
            }
        }

        String apply(Op op) {
            try {
                return switch (op) {
                    case Op.Post p -> describe(ledger.post(transfer(p.debit(), p.credit(), p.amount())));
                    case Op.PostWithKey p ->
                        describe(ledger.post(transfer(p.debit(), p.credit(), p.amount()), keys[p.key()]));
                    case Op.PlaceHold h ->
                        describe(ledger.placeHold(
                                holds[h.hold()],
                                accounts[h.account()],
                                inr(h.amount()),
                                Duration.ofSeconds(h.ttlSeconds())));
                    case Op.Capture c -> describe(ledger.capture(holds[c.hold()], accounts[c.destination()]));
                    case Op.VoidHold v -> describe(ledger.voidHold(holds[v.hold()]));
                    case Op.AdvanceClock a -> {
                        clock.advance(Duration.ofSeconds(a.seconds()));
                        yield "ClockAdvanced";
                    }
                };
            } catch (RuntimeException e) {
                return "throws " + e.getClass().getSimpleName();
            }
        }

        private Transfer transfer(int debit, int credit, long amount) {
            return new Transfer(
                    TransferId.newId(),
                    List.of(new Entry(accounts[debit], inr(amount)), new Entry(accounts[credit], inr(-amount))));
        }

        private static String describe(TransferResult result) {
            return switch (result) {
                case TransferResult.Committed c -> "Committed";
                case TransferResult.Rejected r -> "Rejected " + r.reason();
            };
        }

        private static String describe(HoldResult result) {
            return switch (result) {
                case HoldResult.Placed p -> "Placed";
                case HoldResult.Voided v -> "Voided";
                case HoldResult.Rejected r -> "Rejected " + r.reason();
            };
        }

        private static Money inr(long amount) {
            return new Money(amount, Currency.INR);
        }
    }

    /** What the ledger should do, written as plainly as possible: longs, indexes, no locks. */
    private static final class Model {
        enum Status {
            OPEN,
            CAPTURED,
            VOIDED
        }

        record ModelHold(int account, long amount, long expiresAt, Status status) {
            ModelHold with(Status newStatus) {
                return new ModelHold(account, amount, expiresAt, newStatus);
            }
        }

        record KeyedCall(Op.PostWithKey request, String outcome) {}

        final long[] raw = new long[ACCOUNTS];
        final Map<Integer, ModelHold> holds = new HashMap<>();
        final Map<Integer, KeyedCall> keyed = new HashMap<>();
        long now = 0; // seconds since the start

        String apply(Op op) {
            return switch (op) {
                case Op.Post p -> post(p.debit(), p.credit(), p.amount());
                case Op.PostWithKey p -> postWithKey(p);
                case Op.PlaceHold h -> placeHold(h);
                case Op.Capture c -> capture(c);
                case Op.VoidHold v -> voidHold(v);
                case Op.AdvanceClock a -> {
                    now += a.seconds();
                    yield "ClockAdvanced";
                }
            };
        }

        long posted(int account) {
            return account == BANK ? raw[account] : -raw[account];
        }

        long pending(int account) {
            long sum = 0;
            for (ModelHold hold : holds.values()) {
                if (hold.account() == account && hold.status() == Status.OPEN && now < hold.expiresAt()) {
                    sum += hold.amount();
                }
            }
            return sum;
        }

        long available(int account) {
            return posted(account) - pending(account);
        }

        private boolean allows(int account, long available) {
            return account == BANK || available >= 0;
        }

        private long availableAfter(int account, long rawChange) {
            long newRaw = raw[account] + rawChange;
            return (account == BANK ? newRaw : -newRaw) - pending(account);
        }

        private String post(int debit, int credit, long amount) {
            if (!allows(debit, availableAfter(debit, amount)) || !allows(credit, availableAfter(credit, -amount))) {
                return "Rejected INSUFFICIENT_FUNDS";
            }
            raw[debit] += amount;
            raw[credit] -= amount;
            return "Committed";
        }

        private String postWithKey(Op.PostWithKey p) {
            KeyedCall first = keyed.get(p.key());
            if (first == null) {
                String outcome = post(p.debit(), p.credit(), p.amount());
                keyed.put(p.key(), new KeyedCall(p, outcome));
                return outcome;
            }
            return first.request().equals(p) ? first.outcome() : "throws IdempotencyKeyReusedException";
        }

        private String placeHold(Op.PlaceHold h) {
            if (holds.containsKey(h.hold())) {
                return "throws DuplicateHoldException";
            }
            if (!allows(h.account(), available(h.account()) - h.amount())) {
                return "Rejected INSUFFICIENT_FUNDS";
            }
            holds.put(h.hold(), new ModelHold(h.account(), h.amount(), now + h.ttlSeconds(), Status.OPEN));
            return "Placed";
        }

        private String capture(Op.Capture c) {
            ModelHold hold = holds.get(c.hold());
            if (hold != null && hold.account() == c.destination()) {
                return "throws IllegalArgumentException";
            }
            String closed = whyClosed(hold);
            if (closed != null) {
                return closed;
            }
            // The holder's balance drops by the amount; for the bank (an asset) that is a raw decrease.
            long holderRawChange = hold.account() == BANK ? -hold.amount() : hold.amount();
            holds.put(c.hold(), hold.with(Status.CAPTURED)); // no longer pending
            String outcome = post(hold.account(), c.destination(), holderRawChange);
            if (!outcome.equals("Committed")) {
                holds.put(c.hold(), hold);
            }
            return outcome;
        }

        private String voidHold(Op.VoidHold v) {
            ModelHold hold = holds.get(v.hold());
            String closed = whyClosed(hold);
            if (closed != null) {
                return closed;
            }
            holds.put(v.hold(), hold.with(Status.VOIDED));
            return "Voided";
        }

        private String whyClosed(ModelHold hold) {
            if (hold == null) {
                return "Rejected HOLD_NOT_FOUND";
            }
            if (hold.status() != Status.OPEN) {
                return "Rejected HOLD_NOT_OPEN";
            }
            if (now >= hold.expiresAt()) {
                return "Rejected HOLD_EXPIRED";
            }
            return null;
        }
    }
}
