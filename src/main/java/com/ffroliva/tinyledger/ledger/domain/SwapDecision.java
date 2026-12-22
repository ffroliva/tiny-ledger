package com.ffroliva.tinyledger.ledger.domain;

import com.ffroliva.tinyledger.ledger.application.port.in.AssetSwap;
import com.ffroliva.tinyledger.ledger.domain.policy.OverdraftPolicy;
import com.ffroliva.tinyledger.shared.AccountId;
import com.ffroliva.tinyledger.shared.Money;
import com.ffroliva.tinyledger.shared.error.InvalidAmountException;
import java.time.Instant;
import java.util.Currency;
import java.util.List;

/**
 * Decides one {@link AssetSwap} against an account's state: which lots are sold, what the sale and the
 * purchase leave behind, and whether the account can honour it. Pure: it reads the state it is handed
 * and returns the events, so deciding a swap never changes an aggregate (replay does that, from the
 * event alone).
 *
 * <p>A malformed request (a non-positive quantity, a negative amount) is an exception, like every other
 * movement. A well-formed request the account cannot honour is a {@link MovementRejected} with a
 * catalogued reason, recorded rather than thrown.
 */
final class SwapDecision {

    private SwapDecision() {}

    /** What the account holds and owes at the moment of the decision. */
    record State(
            AccountId id,
            long version,
            Currency currency,
            Money balance,
            List<TaxLot> soldAssetLots,
            List<TaxLot> boughtAssetLots) {}

    static List<MovementEvent> decide(State state, AssetSwap cmd, Instant now) {
        Quantity out = cmd.out();
        Quantity in = cmd.in();
        if (!out.isPositive() || !in.isPositive()) {
            throw new InvalidAmountException("quantity must be positive");
        }
        if (cmd.proceeds().isNegative() || cmd.cost().isNegative()) {
            throw new InvalidAmountException("amount must not be negative");
        }
        Money none = new Money(state.currency(), 0);
        if (out.assetClass() == AssetClass.CURRENCY
                || in.assetClass() == AssetClass.CURRENCY
                || (out.symbol().equals(in.symbol()) && out.assetClass() == in.assetClass())) {
            return reject(state, cmd, now, none, "asset-mismatch");
        }
        if (!state.currency().equals(cmd.proceeds().currency())) {
            return reject(state, cmd, now, cmd.proceeds(), "currency-mismatch");
        }
        if (!state.currency().equals(cmd.cost().currency())) {
            return reject(state, cmd, now, cmd.cost(), "currency-mismatch");
        }

        boolean named = cmd.outLotId() != null && !cmd.outLotId().isBlank();
        List<TaxLot> candidates = !named
                ? state.soldAssetLots()
                : state.soldAssetLots().stream()
                        .filter(lot -> lot.lotId().equals(cmd.outLotId()))
                        .toList();
        long available = candidates.stream()
                .mapToLong(lot -> lot.remaining().microUnits())
                .sum();
        if (available < out.microUnits()) {
            return reject(state, cmd, now, none, "insufficient-holding");
        }
        TaxLotSelector selector = cmd.selector() != null ? cmd.selector() : TaxLotSelector.HIFO;
        List<TaxLot> consumed = selector.select(candidates, out).consumed();

        if (consumed.stream()
                .anyMatch(piece -> state.soldAssetLots().stream()
                                .filter(lot -> lot.lotId().equals(piece.lotId()))
                                .count()
                        > 1)) {
            // Histories written before lot ids were unique can hold two lots under one id. Replay finds a
            // consumed piece by id, so it could not tell them apart: refuse rather than record a swap that
            // would not replay.
            return reject(state, cmd, now, none, "lot-id-conflict");
        }
        String boughtLotId = cmd.inLotId() != null && !cmd.inLotId().isBlank()
                ? cmd.inLotId()
                : cmd.movementUid().toString();
        if (state.boughtAssetLots().stream().anyMatch(lot -> lot.lotId().equals(boughtLotId))) {
            return reject(state, cmd, now, none, "lot-id-conflict");
        }

        Money balanceAfter = state.balance().plus(cmd.proceeds()).minus(cmd.cost());
        if (!OverdraftPolicy.permits(balanceAfter)) {
            return reject(state, cmd, now, cmd.cost(), "insufficient-funds");
        }

        Money basisConsumed = consumed.stream().map(TaxLot::costBasis).reduce(none, Money::plus);
        return List.of(new AssetSwapped(
                state.id(),
                state.version() + 1,
                now,
                cmd.movementUid(),
                out,
                consumed,
                named ? null : selector,
                in,
                new TaxLot(boughtLotId, in, cmd.cost(), now),
                cmd.proceeds(),
                basisConsumed,
                cmd.proceeds().minus(basisConsumed),
                cmd.cost(),
                cmd.reference(),
                balanceAfter,
                cmd.caller()));
    }

    private static List<MovementEvent> reject(State state, AssetSwap cmd, Instant now, Money amount, String reason) {
        return List.of(new MovementRejected(
                state.id(),
                state.version() + 1,
                now,
                cmd.movementUid(),
                MovementType.ASSET_SWAP,
                amount,
                reason,
                cmd.caller()));
    }
}
