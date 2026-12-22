package com.ffroliva.tinyledger.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ffroliva.tinyledger.shared.AccountId;
import com.ffroliva.tinyledger.shared.Money;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The event is the permanent record of a swap, so its constructor refuses any combination of figures
 * that does not add up. The ledger computes realised P&L; a stored event whose P&L disagrees with its
 * own proceeds and basis would be a forged number, and the type makes that unrepresentable.
 */
class AssetSwappedTest {

    private static final Currency USD = Currency.getInstance("USD");
    private static final Instant T = Instant.parse("2026-12-21T12:00:00Z");
    private static final AccountId ACCOUNT = AccountId.random();

    private static Quantity shares(String symbol, String amount) {
        return Quantity.of(symbol, AssetClass.EQUITY_ETF, amount);
    }

    private static TaxLot lot(String id, String symbol, String amount, long basisMinor) {
        return new TaxLot(id, shares(symbol, amount), new Money(USD, basisMinor), T.minusSeconds(86_400));
    }

    /** Sell 10 VOO that cost $5,000.00, for $4,600.00; buy 20 SCHX for $4,600.00. A $400.00 loss. */
    private static AssetSwapped valid() {
        return build(
                shares("VOO", "10"),
                List.of(lot("L1", "VOO", "10", 500_000)),
                shares("SCHX", "20"),
                lot("L2", "SCHX", "20", 460_000),
                new Money(USD, 460_000),
                new Money(USD, 500_000),
                new Money(USD, -40_000),
                new Money(USD, 460_000));
    }

    private static AssetSwapped build(
            Quantity out,
            List<TaxLot> consumed,
            Quantity in,
            TaxLot acquired,
            Money proceeds,
            Money basisConsumed,
            Money realisedPnl,
            Money purchaseCost) {
        return new AssetSwapped(
                ACCOUNT,
                3,
                T,
                UUID.randomUUID(),
                out,
                consumed,
                TaxLotSelector.HIFO,
                in,
                acquired,
                proceeds,
                basisConsumed,
                realisedPnl,
                purchaseCost,
                "harvest",
                new Money(USD, 1_000),
                "alice");
    }

    @Test
    void aConsistentSwapIsAccepted() {
        AssetSwapped swap = valid();
        assertThat(swap.eventType()).isEqualTo("AssetSwapped");
        assertThat(swap.realisedPnl()).isEqualTo(new Money(USD, -40_000));
    }

    @Test
    void netCashIsProceedsMinusPurchaseCost() {
        assertThat(valid().netCash()).isEqualTo(new Money(USD, 0));
    }

    @Test
    void cashMovedIsTheSizeOfTheNetCashWhicheverWayItWent() {
        AssetSwapped paysOut = SwapFixtures.swap(ACCOUNT, 3, T, USD, 460_000, 470_000, 990_000);
        AssetSwapped paysIn = SwapFixtures.swap(ACCOUNT, 3, T, USD, 470_000, 460_000, 1_010_000);
        assertThat(paysOut.netCash()).isEqualTo(new Money(USD, -10_000));
        assertThat(paysOut.cashMoved()).isEqualTo(new Money(USD, 10_000));
        assertThat(paysIn.cashMoved()).isEqualTo(new Money(USD, 10_000));
    }

    @Test
    void theConsumedLotsAreDefensivelyCopied() {
        java.util.ArrayList<TaxLot> mutable = new java.util.ArrayList<>(List.of(lot("L1", "VOO", "10", 500_000)));
        AssetSwapped swap = build(
                shares("VOO", "10"),
                mutable,
                shares("SCHX", "20"),
                lot("L2", "SCHX", "20", 460_000),
                new Money(USD, 460_000),
                new Money(USD, 500_000),
                new Money(USD, -40_000),
                new Money(USD, 460_000));
        mutable.clear();
        assertThat(swap.consumedLots()).hasSize(1);
    }

    @Test
    void realisedPnlThatIsNotProceedsMinusBasisIsRefused() {
        assertThatThrownBy(() -> build(
                        shares("VOO", "10"),
                        List.of(lot("L1", "VOO", "10", 500_000)),
                        shares("SCHX", "20"),
                        lot("L2", "SCHX", "20", 460_000),
                        new Money(USD, 460_000),
                        new Money(USD, 500_000),
                        new Money(USD, -39_999),
                        new Money(USD, 460_000)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("realised P&L");
    }

    @Test
    void consumedLotsThatDoNotSumToTheQuantitySoldAreRefused() {
        assertThatThrownBy(() -> build(
                        shares("VOO", "10"),
                        List.of(lot("L1", "VOO", "9.999999", 500_000)),
                        shares("SCHX", "20"),
                        lot("L2", "SCHX", "20", 460_000),
                        new Money(USD, 460_000),
                        new Money(USD, 500_000),
                        new Money(USD, -40_000),
                        new Money(USD, 460_000)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("quantity sold");
    }

    @Test
    void consumedBasisThatDoesNotMatchTheStatedBasisIsRefused() {
        assertThatThrownBy(() -> build(
                        shares("VOO", "10"),
                        List.of(lot("L1", "VOO", "10", 499_999)),
                        shares("SCHX", "20"),
                        lot("L2", "SCHX", "20", 460_000),
                        new Money(USD, 460_000),
                        new Money(USD, 500_000),
                        new Money(USD, -40_000),
                        new Money(USD, 460_000)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("basis consumed");
    }

    @Test
    void anAcquiredLotThatIsNotTheQuantityBoughtAtThePurchaseCostIsRefused() {
        assertThatThrownBy(() -> build(
                        shares("VOO", "10"),
                        List.of(lot("L1", "VOO", "10", 500_000)),
                        shares("SCHX", "20"),
                        lot("L2", "SCHX", "20", 459_999),
                        new Money(USD, 460_000),
                        new Money(USD, 500_000),
                        new Money(USD, -40_000),
                        new Money(USD, 460_000)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("acquired lot");
    }

    @Test
    void sellingAndBuyingTheSameAssetIsNotASwap() {
        assertThatThrownBy(() -> build(
                        shares("VOO", "10"),
                        List.of(lot("L1", "VOO", "10", 500_000)),
                        shares("VOO", "10"),
                        lot("L2", "VOO", "10", 460_000),
                        new Money(USD, 460_000),
                        new Money(USD, 500_000),
                        new Money(USD, -40_000),
                        new Money(USD, 460_000)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("different asset");
    }

    @Test
    void aNonPositiveQuantityIsRefused() {
        assertThatThrownBy(() -> build(
                        shares("VOO", "0"),
                        List.of(lot("L1", "VOO", "10", 500_000)),
                        shares("SCHX", "20"),
                        lot("L2", "SCHX", "20", 460_000),
                        new Money(USD, 460_000),
                        new Money(USD, 500_000),
                        new Money(USD, -40_000),
                        new Money(USD, 460_000)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aSwapMustConsumeAtLeastOneLot() {
        assertThatThrownBy(() -> build(
                        shares("VOO", "10"),
                        List.of(),
                        shares("SCHX", "20"),
                        lot("L2", "SCHX", "20", 460_000),
                        new Money(USD, 460_000),
                        new Money(USD, 0),
                        new Money(USD, 460_000),
                        new Money(USD, 460_000)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
