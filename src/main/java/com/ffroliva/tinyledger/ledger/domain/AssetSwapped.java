package com.ffroliva.tinyledger.ledger.domain;

import com.ffroliva.tinyledger.shared.AccountId;
import com.ffroliva.tinyledger.shared.Money;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * One asset sold and another bought inside a single account, recorded as one event so the sale, the
 * purchase and the realised result are atomic: a stream either holds the whole swap or none of it.
 *
 * <p>Cash moves by {@code proceeds - purchaseCost}; {@code balanceAfter} records the result.
 * {@code realisedPnl} is computed by the aggregate from the lots it consumed, never supplied by a
 * caller, and this constructor refuses any combination of figures that does not add up, so a stored
 * event cannot carry a P&amp;L that disagrees with its own proceeds and basis.
 *
 * <p>{@code selector} is the rule that picked the consumed lots, or {@code null} when the caller named
 * a specific lot. {@code consumedLots} is the truth either way, and replay uses it directly.
 */
public record AssetSwapped(
        AccountId accountId,
        long version,
        Instant occurredAt,
        UUID movementUid,
        Quantity out,
        List<TaxLot> consumedLots,
        TaxLotSelector selector,
        Quantity in,
        TaxLot acquiredLot,
        Money proceeds,
        Money basisConsumed,
        Money realisedPnl,
        Money purchaseCost,
        String reference,
        Money balanceAfter,
        String actor)
        implements MovementEvent {

    public static final String TYPE = "AssetSwapped";

    public AssetSwapped {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(movementUid, "movementUid");
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(in, "in");
        Objects.requireNonNull(acquiredLot, "acquiredLot");
        Objects.requireNonNull(proceeds, "proceeds");
        Objects.requireNonNull(basisConsumed, "basisConsumed");
        Objects.requireNonNull(realisedPnl, "realisedPnl");
        Objects.requireNonNull(purchaseCost, "purchaseCost");
        Objects.requireNonNull(balanceAfter, "balanceAfter");
        consumedLots = List.copyOf(Objects.requireNonNull(consumedLots, "consumedLots"));
        requireConsistent(out, consumedLots, in, acquiredLot, proceeds, basisConsumed, realisedPnl, purchaseCost);
    }

    private static void requireConsistent(
            Quantity out,
            List<TaxLot> consumedLots,
            Quantity in,
            TaxLot acquiredLot,
            Money proceeds,
            Money basisConsumed,
            Money realisedPnl,
            Money purchaseCost) {
        if (!out.isPositive() || !in.isPositive()) {
            throw new IllegalArgumentException("a swap sells and buys a positive quantity");
        }
        if (out.symbol().equals(in.symbol()) && out.assetClass() == in.assetClass()) {
            throw new IllegalArgumentException("a swap buys a different asset from the one it sells");
        }
        if (consumedLots.isEmpty()) {
            throw new IllegalArgumentException("a swap consumes at least one lot");
        }
        Quantity consumedQuantity = consumedLots.stream()
                .map(TaxLot::remaining)
                .reduce(Quantity.zero(out.symbol(), out.assetClass()), Quantity::plus);
        if (!consumedQuantity.equals(out)) {
            throw new IllegalArgumentException("consumed lots hold %s, not the quantity sold %s"
                    .formatted(consumedQuantity.toDecimal(), out.toDecimal()));
        }
        Money consumedBasis = consumedLots.stream()
                .map(TaxLot::costBasis)
                .reduce(new Money(basisConsumed.currency(), 0), Money::plus);
        if (!consumedBasis.equals(basisConsumed)) {
            throw new IllegalArgumentException("consumed lots carry %d, not the basis consumed %d"
                    .formatted(consumedBasis.minorUnits(), basisConsumed.minorUnits()));
        }
        if (!acquiredLot.remaining().equals(in) || !acquiredLot.costBasis().equals(purchaseCost)) {
            throw new IllegalArgumentException("the acquired lot must be the quantity bought at the purchase cost");
        }
        if (!proceeds.minus(basisConsumed).equals(realisedPnl)) {
            throw new IllegalArgumentException("realised P&L must be proceeds minus the basis consumed");
        }
        if (proceeds.isNegative() || purchaseCost.isNegative()) {
            throw new IllegalArgumentException("proceeds and purchase cost cannot be negative");
        }
    }

    /** The cash that actually moved: positive when the sale returned more than the purchase cost. */
    public Money netCash() {
        return proceeds.minus(purchaseCost);
    }

    /** The size of the cash movement, whichever way it went. Never negative. */
    public Money cashMoved() {
        Money net = netCash();
        return new Money(net.currency(), Math.abs(net.minorUnits()));
    }

    @Override
    public String eventType() {
        return TYPE;
    }
}
