package com.ffroliva.tinyledger.ledger.application.support;

import com.ffroliva.tinyledger.ledger.application.error.IdempotencyConflictException;
import com.ffroliva.tinyledger.ledger.application.port.in.AssetSwap;
import com.ffroliva.tinyledger.ledger.application.port.in.MovementResult;
import com.ffroliva.tinyledger.ledger.application.port.in.Outcome;
import com.ffroliva.tinyledger.ledger.application.port.in.SwapResult;
import com.ffroliva.tinyledger.ledger.application.port.out.ClockPort;
import com.ffroliva.tinyledger.ledger.application.port.out.EventPublisherPort;
import com.ffroliva.tinyledger.ledger.application.port.out.EventStorePort;
import com.ffroliva.tinyledger.ledger.domain.Account;
import com.ffroliva.tinyledger.ledger.domain.AssetSwapped;
import com.ffroliva.tinyledger.ledger.domain.MovementEvent;
import com.ffroliva.tinyledger.ledger.domain.MovementRejected;
import com.ffroliva.tinyledger.ledger.domain.MovementType;
import com.ffroliva.tinyledger.ledger.domain.TaxLot;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The write pipeline for one swap, in the order spec §4.1/§6.3 fixes for every movement: authorise,
 * answer a replay, decide, append once, publish. It is separate from {@link RecordMovementService}
 * because a swap's replay is judged against a different payload, and its answer carries the computed
 * figures a deposit has no use for.
 */
public final class SwapRecorder {

    private final EventStorePort store;
    private final EventPublisherPort publisher;
    private final ClockPort clock;
    private final AccountLoader accounts;

    public SwapRecorder(EventStorePort store, EventPublisherPort publisher, ClockPort clock, AccountLoader accounts) {
        this.store = store;
        this.publisher = publisher;
        this.clock = clock;
        this.accounts = accounts;
    }

    public SwapResult record(AssetSwap cmd) {
        Account account = accounts.authorised(cmd.caller(), cmd.callerIsAdmin(), cmd.accountId());
        Optional<MovementEvent> existing = store.findByMovementUid(cmd.movementUid()); // after authz
        if (existing.isPresent()) return replayOf(existing.get(), cmd);
        List<MovementEvent> events = account.swap(cmd, clock.now());
        try {
            store.append(cmd.accountId(), account.version(), events);
        } catch (com.ffroliva.tinyledger.ledger.application.error.DuplicateMovementException _) {
            return replayOf(store.findByMovementUid(cmd.movementUid()).orElseThrow(), cmd);
        }
        events.forEach(publisher::publish);
        return resultOf(events.getFirst(), Outcome.CREATED, Outcome.REJECTED);
    }

    private SwapResult replayOf(MovementEvent event, AssetSwap cmd) {
        boolean samePayload = switch (event) {
            case AssetSwapped s -> s.accountId().equals(cmd.accountId()) && matches(s, cmd);
            case MovementRejected r -> r.accountId().equals(cmd.accountId()) && r.type() == MovementType.ASSET_SWAP;
            default -> false;
        };
        if (!samePayload) throw new IdempotencyConflictException(event.movementUid());
        return resultOf(event, Outcome.REPLAYED, Outcome.REJECTED_REPLAYED);
    }

    /** Compares only what the request states: a lot id it left out is not a field it can contradict. */
    private static boolean matches(AssetSwapped s, AssetSwap cmd) {
        return s.out().equals(cmd.out())
                && s.in().equals(cmd.in())
                && s.proceeds().equals(cmd.proceeds())
                && s.purchaseCost().equals(cmd.cost())
                && Objects.equals(s.reference(), cmd.reference())
                && (!named(cmd)
                        ? cmd.selector() == null || cmd.selector() == s.selector()
                        : s.consumedLots().stream().map(TaxLot::lotId).allMatch(cmd.outLotId()::equals))
                && (cmd.inLotId() == null
                        || cmd.inLotId().isBlank()
                        || s.acquiredLot().lotId().equals(cmd.inLotId()));
    }

    private static boolean named(AssetSwap cmd) {
        return cmd.outLotId() != null && !cmd.outLotId().isBlank();
    }

    private static SwapResult resultOf(MovementEvent event, Outcome created, Outcome rejected) {
        return switch (event) {
            case AssetSwapped s ->
                new SwapResult(
                        new MovementResult(
                                s.accountId(),
                                s.movementUid(),
                                MovementType.ASSET_SWAP,
                                s.version(),
                                s.proceeds(),
                                s.balanceAfter(),
                                s.occurredAt(),
                                created,
                                null),
                        s);
            case MovementRejected r ->
                new SwapResult(
                        new MovementResult(
                                r.accountId(),
                                r.movementUid(),
                                r.type(),
                                r.version(),
                                r.amount(),
                                null,
                                r.occurredAt(),
                                rejected,
                                r.reason()),
                        null);
            default -> throw new IllegalStateException("a swap never produces " + event.eventType());
        };
    }
}
