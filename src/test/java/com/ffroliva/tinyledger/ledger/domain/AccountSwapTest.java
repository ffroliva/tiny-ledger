package com.ffroliva.tinyledger.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ffroliva.tinyledger.ledger.application.port.in.AssetSwap;
import com.ffroliva.tinyledger.ledger.application.port.in.AssetTransfer;
import com.ffroliva.tinyledger.ledger.application.port.in.Deposit;
import com.ffroliva.tinyledger.ledger.application.port.in.OpenAccount;
import com.ffroliva.tinyledger.shared.AccountId;
import com.ffroliva.tinyledger.shared.Money;
import com.ffroliva.tinyledger.shared.error.InvalidAmountException;
import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Currency;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The aggregate decides a swap: it picks the lots, computes the result, and refuses what it cannot honour. */
class AccountSwapTest {

    private static final Currency USD = Currency.getInstance("USD");
    private static final Currency GBP = Currency.getInstance("GBP");
    private static final Instant T = Instant.parse("2026-12-21T12:00:00Z");
    private static final AssetClass ETF = AssetClass.EQUITY_ETF;

    private static Quantity q(String symbol, String amount) {
        return Quantity.of(symbol, ETF, amount);
    }

    private final AccountId id = AccountId.random();
    private final List<LedgerEvent> history =
            new ArrayList<>(Account.open(id, new OpenAccount("alice", "ACC", USD), T, null));

    private Account account() {
        return Account.rehydrate(history);
    }

    private void deposit(long minor) {
        history.addAll(
                account().deposit(new Deposit("alice", false, id, UUID.randomUUID(), new Money(USD, minor), null), T));
    }

    private void holding(String symbol, String amount, long basisMinor, String lotId, Instant at) {
        history.addAll(account()
                .transferAsset(
                        new AssetTransfer(
                                "alice",
                                false,
                                id,
                                UUID.randomUUID(),
                                "IN",
                                q(symbol, amount),
                                new Money(USD, basisMinor),
                                lotId,
                                null,
                                null),
                        at));
    }

    private AssetSwap swap(String outAmount, long proceeds, long cost) {
        return new AssetSwap(
                "alice",
                false,
                id,
                UUID.randomUUID(),
                q("VOO", outAmount),
                null,
                null,
                q("SCHX", "20"),
                new Money(USD, cost),
                null,
                new Money(USD, proceeds),
                "harvest");
    }

    private AssetSwapped swapped(List<MovementEvent> events) {
        assertThat(events).singleElement().isInstanceOf(AssetSwapped.class);
        return (AssetSwapped) events.getFirst();
    }

    private static String reasonOf(List<MovementEvent> events) {
        assertThat(events).singleElement().isInstanceOf(MovementRejected.class);
        return ((MovementRejected) events.getFirst()).reason();
    }

    @Test // a lot is addressed by id when its piece is consumed on replay, so an id names one lot
    void aTransferInReusingAHeldLotIdIsRefused() {
        holding("VOO", "10", 500_000, "X", T);
        long before = account().version();

        List<MovementEvent> events = account()
                .transferAsset(
                        new AssetTransfer(
                                "alice",
                                false,
                                id,
                                UUID.randomUUID(),
                                "IN",
                                q("VOO", "5"),
                                new Money(USD, 600),
                                "X",
                                null,
                                null),
                        T);

        assertThat(reasonOf(events)).isEqualTo("lot-id-conflict");
        assertThat(before).isEqualTo(account().version());
    }

    @Test // histories written before the guard may hold two lots under one id; consuming by id would be ambiguous
    void aSwapOfALotWhoseIdIsHeldTwiceIsRefusedInsteadOfCorruptingTheReplay() {
        deposit(100_000);
        for (long basis : new long[] {1_000, 600}) {
            Quantity amount = q("VOO", basis == 1_000 ? "10" : "5");
            history.add(new AssetTransferred(
                    id,
                    account().version() + 1,
                    T,
                    UUID.randomUUID(),
                    amount,
                    new Money(USD, basis),
                    List.of(new TaxLot("X", amount, new Money(USD, basis), T)),
                    null,
                    null,
                    new Money(USD, 100_000),
                    "alice"));
        }

        assertThat(reasonOf(account().swap(swap("15", 2_000, 100), T))).isEqualTo("lot-id-conflict");
    }

    @Test // replay applies the recorded pieces; a rule re-run would take the dearer lot instead of the named one
    void aNamedLotThatIsNotTheRuleChoiceStillReplaysAgainstTheNamedLot() {
        deposit(100_000);
        holding("VOO", "10", 500_000, "CHEAP", T);
        holding("VOO", "10", 900_000, "DEAR", T.plusSeconds(1));
        AssetSwap named = new AssetSwap(
                "alice",
                false,
                id,
                UUID.randomUUID(),
                q("VOO", "4"),
                "CHEAP",
                null,
                q("SCHX", "20"),
                new Money(USD, 1_000),
                null,
                new Money(USD, 1_000),
                null);
        history.addAll(account().swap(named, T.plusSeconds(2)));

        List<TaxLot> lots = Account.rehydrate(history).lots("VOO", ETF);

        assertThat(lots)
                .extracting(
                        lot -> lot.lotId() + ":" + lot.remaining().toDecimal().toPlainString())
                .containsExactlyInAnyOrder("CHEAP:6.000000", "DEAR:10.000000");
    }

    @Test // a blank named lot is the same as none, as a blank bought-lot id already is
    void aBlankNamedLotIsTreatedAsNoNamedLot() {
        deposit(100_000);
        holding("VOO", "10", 500_000, "L1", T);
        AssetSwap blank = new AssetSwap(
                "alice",
                false,
                id,
                UUID.randomUUID(),
                q("VOO", "10"),
                " ",
                null,
                q("SCHX", "20"),
                new Money(USD, 1_000),
                null,
                new Money(USD, 1_000),
                null);

        assertThat(swapped(account().swap(blank, T)).consumedLots()).hasSize(1);
    }

    @Test
    void realisedPnlIsProceedsMinusTheConsumedBasis() {
        deposit(100_000);
        holding("VOO", "10", 500_000, "L1", T);

        // proceeds and cost differ on purpose: P&L is proceeds minus basis, not cost minus basis
        AssetSwapped event = swapped(account().swap(swap("10", 530_000, 520_000), T));

        assertThat(event.basisConsumed()).isEqualTo(new Money(USD, 500_000));
        assertThat(event.realisedPnl()).isEqualTo(new Money(USD, 30_000));
        assertThat(event.purchaseCost()).isEqualTo(new Money(USD, 520_000));
        assertThat(event.balanceAfter()).isEqualTo(new Money(USD, 110_000));
    }

    @Test
    void aLossIsNegative() {
        deposit(100_000);
        holding("VOO", "10", 500_000, "L1", T);

        AssetSwapped event = swapped(account().swap(swap("10", 460_000, 470_000), T));

        assertThat(event.realisedPnl()).isEqualTo(new Money(USD, -40_000));
    }

    @Test
    void theEventCarriesTheNextVersionTheCallerAndTheSelectorUsed() {
        holding("VOO", "10", 500_000, "L1", T);
        Account account = account();

        AssetSwapped event = swapped(account.swap(swap("10", 460_000, 460_000), T));

        assertThat(event.version()).isEqualTo(account.version() + 1);
        assertThat(event.actor()).isEqualTo("alice");
        assertThat(event.selector()).isEqualTo(TaxLotSelector.HIFO);
    }

    @Test
    void theSaleProceedsFundThePurchaseSoNoSeparateCashIsNeeded() {
        holding("VOO", "10", 500_000, "L1", T);

        AssetSwapped event = swapped(account().swap(swap("10", 460_000, 460_000), T));

        assertThat(event.balanceAfter()).isEqualTo(new Money(USD, 0));
    }

    @Test
    void aSwapThatOverdrawsCashIsRejectedAndTouchesNothing() {
        deposit(1_000);
        holding("VOO", "10", 500_000, "L1", T);
        Account account = account();

        List<MovementEvent> events = account.swap(swap("10", 460_000, 470_000), T);

        assertThat(reasonOf(events)).isEqualTo("insufficient-funds");
        assertThat(((MovementRejected) events.getFirst()).type()).isEqualTo(MovementType.ASSET_SWAP);
    }

    @Test
    void anOutLegLargerThanTheHoldingIsRejected() {
        holding("VOO", "10", 500_000, "L1", T);

        assertThat(reasonOf(account().swap(swap("10.000001", 460_000, 460_000), T)))
                .isEqualTo("insufficient-holding");
    }

    @Test
    void sellingSomethingTheAccountNeverHeldIsRejected() {
        assertThat(reasonOf(account().swap(swap("1", 46_000, 46_000), T))).isEqualTo("insufficient-holding");
    }

    @Test
    void aCurrencyMismatchOnProceedsIsRejected() {
        holding("VOO", "10", 500_000, "L1", T);
        AssetSwap wrong = new AssetSwap(
                "alice",
                false,
                id,
                UUID.randomUUID(),
                q("VOO", "10"),
                null,
                null,
                q("SCHX", "20"),
                new Money(USD, 460_000),
                null,
                new Money(GBP, 460_000),
                null);

        assertThat(reasonOf(account().swap(wrong, T))).isEqualTo("currency-mismatch");
    }

    @Test
    void aCurrencyMismatchOnCostIsRejected() {
        holding("VOO", "10", 500_000, "L1", T);
        AssetSwap wrong = new AssetSwap(
                "alice",
                false,
                id,
                UUID.randomUUID(),
                q("VOO", "10"),
                null,
                null,
                q("SCHX", "20"),
                new Money(GBP, 460_000),
                null,
                new Money(USD, 460_000),
                null);

        assertThat(reasonOf(account().swap(wrong, T))).isEqualTo("currency-mismatch");
    }

    @Test
    void aCashLegIsNotAnAssetSwap() {
        AssetSwap cashLeg = new AssetSwap(
                "alice",
                false,
                id,
                UUID.randomUUID(),
                Quantity.of("USD", AssetClass.CURRENCY, "10"),
                null,
                null,
                q("SCHX", "20"),
                new Money(USD, 460_000),
                null,
                new Money(USD, 460_000),
                null);

        assertThat(reasonOf(account().swap(cashLeg, T))).isEqualTo("asset-mismatch");
    }

    @Test
    void buyingTheAssetThatIsBeingSoldIsRejected() {
        holding("VOO", "10", 500_000, "L1", T);
        AssetSwap same = new AssetSwap(
                "alice",
                false,
                id,
                UUID.randomUUID(),
                q("VOO", "10"),
                null,
                null,
                q("VOO", "10"),
                new Money(USD, 460_000),
                null,
                new Money(USD, 460_000),
                null);

        assertThat(reasonOf(account().swap(same, T))).isEqualTo("asset-mismatch");
    }

    @Test
    void aNonPositiveQuantityOrNegativeAmountIsAMalformedRequest() {
        holding("VOO", "10", 500_000, "L1", T);
        Account account = account();

        assertThatThrownBy(() -> account.swap(swap("0", 1, 1), T)).isInstanceOf(InvalidAmountException.class);
        assertThatThrownBy(() -> account.swap(swap("10", -1, 1), T)).isInstanceOf(InvalidAmountException.class);
        assertThatThrownBy(() -> account.swap(swap("10", 1, -1), T)).isInstanceOf(InvalidAmountException.class);
    }

    @Test
    void aNamedLotIsSoldInPreferenceToTheSelector() {
        holding("VOO", "10", 900_000, "HIGH", T); // HIFO would pick this one
        holding("VOO", "10", 500_000, "LOW", T.plusSeconds(60));
        AssetSwap named = new AssetSwap(
                "alice",
                false,
                id,
                UUID.randomUUID(),
                q("VOO", "10"),
                "LOW",
                null,
                q("SCHX", "20"),
                new Money(USD, 450_000),
                null,
                new Money(USD, 460_000),
                null);

        AssetSwapped event = swapped(account().swap(named, T));

        assertThat(event.consumedLots()).extracting(TaxLot::lotId).containsExactly("LOW");
        assertThat(event.realisedPnl()).isEqualTo(new Money(USD, -40_000));
        assertThat(event.selector()).isNull();
    }

    @Test
    void aNamedLotThatIsMissingOrHoldsTooLittleIsRejected() {
        holding("VOO", "5", 250_000, "SMALL", T);
        holding("VOO", "10", 500_000, "BIG", T.plusSeconds(60));
        AssetSwap tooSmall = new AssetSwap(
                "alice",
                false,
                id,
                UUID.randomUUID(),
                q("VOO", "10"),
                "SMALL",
                null,
                q("SCHX", "20"),
                new Money(USD, 460_000),
                null,
                new Money(USD, 460_000),
                null);
        AssetSwap missing = new AssetSwap(
                "alice",
                false,
                id,
                UUID.randomUUID(),
                q("VOO", "1"),
                "NOPE",
                null,
                q("SCHX", "20"),
                new Money(USD, 46_000),
                null,
                new Money(USD, 46_000),
                null);

        assertThat(reasonOf(account().swap(tooSmall, T))).isEqualTo("insufficient-holding");
        assertThat(reasonOf(account().swap(missing, T))).isEqualTo("insufficient-holding");
    }

    @Test
    void theBoughtLotIsNamedByTheCallerOrDefaultsToTheMovementUid() {
        holding("VOO", "20", 1_000_000, "L1", T);
        UUID uid = UUID.randomUUID();
        AssetSwap defaulted = new AssetSwap(
                "alice",
                false,
                id,
                uid,
                q("VOO", "10"),
                null,
                null,
                q("SCHX", "20"),
                new Money(USD, 460_000),
                null,
                new Money(USD, 460_000),
                null);
        AssetSwap named = new AssetSwap(
                "alice",
                false,
                id,
                UUID.randomUUID(),
                q("VOO", "10"),
                null,
                null,
                q("SCHX", "20"),
                new Money(USD, 460_000),
                "BOUGHT-1",
                new Money(USD, 460_000),
                null);

        assertThat(swapped(account().swap(defaulted, T)).acquiredLot().lotId()).isEqualTo(uid.toString());
        assertThat(swapped(account().swap(named, T)).acquiredLot().lotId()).isEqualTo("BOUGHT-1");
    }

    @Test
    void aBoughtLotIdThatTheAccountAlreadyHoldsIsRejected() {
        holding("VOO", "10", 500_000, "L1", T);
        holding("SCHX", "5", 100_000, "DUP", T);
        AssetSwap dup = new AssetSwap(
                "alice",
                false,
                id,
                UUID.randomUUID(),
                q("VOO", "10"),
                null,
                null,
                q("SCHX", "20"),
                new Money(USD, 460_000),
                "DUP",
                new Money(USD, 460_000),
                null);

        assertThat(reasonOf(account().swap(dup, T))).isEqualTo("lot-id-conflict");
    }

    @Test
    void decidingASwapDoesNotChangeTheAggregate() {
        holding("VOO", "10", 500_000, "L1", T);
        Account account = account();
        long version = account.version();

        account.swap(swap("10", 460_000, 460_000), T);

        assertThat(account.version()).isEqualTo(version);
        assertThat(account.holding("VOO", ETF)).isEqualTo(q("VOO", "10"));
        assertThat(account.holding("SCHX", ETF).microUnits()).isZero();
    }

    @Test
    void theRequestHasNoFieldForRealisedPnlOrBasis() {
        assertThat(Arrays.stream(AssetSwap.class.getRecordComponents()).map(RecordComponent::getName))
                .noneMatch(name -> name.toLowerCase().contains("pnl")
                        || name.toLowerCase().contains("realised")
                        || name.toLowerCase().contains("basis"));
    }

    @Test
    void aSwapConservesQuantityAndBasisExactlyAcrossRandomLotsAndSizes() {
        Random random = new Random(20261221L);
        for (int round = 0; round < 300; round++) {
            AccountId rid = AccountId.random();
            List<LedgerEvent> h = new ArrayList<>(Account.open(rid, new OpenAccount("alice", "ACC", USD), T, null));
            int lots = 1 + random.nextInt(4);
            long heldMicro = 0;
            long heldBasis = 0;
            for (int i = 0; i < lots; i++) {
                long micro = 1 + random.nextInt(5_000_000);
                long basis = random.nextInt(2_000_000);
                heldMicro += micro;
                heldBasis += basis;
                Quantity quantity = new Quantity("VOO", ETF, micro);
                h.addAll(Account.rehydrate(h)
                        .transferAsset(
                                new AssetTransfer(
                                        "alice",
                                        false,
                                        rid,
                                        UUID.randomUUID(),
                                        "IN",
                                        quantity,
                                        new Money(USD, basis),
                                        "L" + i,
                                        null,
                                        null),
                                T.plusSeconds(i)));
            }
            long sellMicro = 1 + (long) (random.nextDouble() * (heldMicro - 1));
            TaxLotSelector selector = random.nextBoolean() ? TaxLotSelector.FIFO : TaxLotSelector.HIFO;
            AssetSwap cmd = new AssetSwap(
                    "alice",
                    false,
                    rid,
                    UUID.randomUUID(),
                    new Quantity("VOO", ETF, sellMicro),
                    null,
                    selector,
                    q("SCHX", "1"),
                    new Money(USD, 0),
                    null,
                    new Money(USD, 0),
                    null);

            AssetSwapped event = swapped(Account.rehydrate(h).swap(cmd, T.plusSeconds(100)));
            h.add(event);
            Account after = Account.rehydrate(h);

            long remainingMicro = after.holding("VOO", ETF).microUnits();
            long remainingBasis = after.costBasis("VOO", ETF).minorUnits();
            assertThat(event.out().microUnits() + remainingMicro)
                    .as("quantity, round %d", round)
                    .isEqualTo(heldMicro);
            assertThat(event.basisConsumed().minorUnits() + remainingBasis)
                    .as("basis, round %d", round)
                    .isEqualTo(heldBasis);
        }
    }

    @Test
    void anIndivisibleBasisIsSplitWithoutLosingACent() {
        // $100,000.00 over 3 shares does not divide: one third is 3_333_333.33 minor units.
        holding("VOO", "3", 10_000_000, "L1", T);

        AssetSwapped event = swapped(account().swap(swap("1", 3_300_000, 3_300_000), T));
        history.add(event);
        Account after = account();

        assertThat(event.basisConsumed().minorUnits()
                        + after.costBasis("VOO", ETF).minorUnits())
                .isEqualTo(10_000_000);
        assertThat(event.basisConsumed()).isEqualTo(new Money(USD, 3_333_333));
    }
}
