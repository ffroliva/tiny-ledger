package com.ffroliva.tinyledger.notification.application;

import com.ffroliva.tinyledger.ledger.domain.AccountOpened;
import com.ffroliva.tinyledger.ledger.domain.LedgerEvent;
import com.ffroliva.tinyledger.ledger.domain.MoneyDeposited;
import com.ffroliva.tinyledger.ledger.domain.MoneyWithdrawn;
import com.ffroliva.tinyledger.ledger.domain.MovementRejected;
import com.ffroliva.tinyledger.shared.Money;
import java.util.Optional;
import java.util.UUID;

/**
 * Spec §3/P8: plain class, no Spring — a single movement at or above the threshold is
 * {@code LARGE_MOVEMENT}; every rejection is {@code MOVEMENT_REJECTED} regardless of size;
 * {@code AccountOpened} never notifies.
 */
public class NotificationRules {
    private final long largeMovementThresholdMinorUnits;

    public NotificationRules(long largeMovementThresholdMinorUnits) {
        this.largeMovementThresholdMinorUnits = largeMovementThresholdMinorUnits;
    }

    public Optional<Notification> evaluate(LedgerEvent event) {
        return switch (event) {
            case MovementRejected r -> Optional.of(notify(r.movementUid(), r, "MOVEMENT_REJECTED", r.amount()));
            case MoneyDeposited d
            when isLarge(d.amount().minorUnits()) ->
                Optional.of(notify(d.movementUid(), d, "LARGE_MOVEMENT", d.amount()));
            case MoneyWithdrawn w
            when isLarge(w.amount().minorUnits()) ->
                Optional.of(notify(w.movementUid(), w, "LARGE_MOVEMENT", w.amount()));
            case com.ffroliva.tinyledger.ledger.domain.AssetTransferred a
            when isLarge(a.costBasis().minorUnits()) ->
                Optional.of(notify(a.movementUid(), a, "LARGE_MOVEMENT", a.costBasis()));
            case com.ffroliva.tinyledger.ledger.domain.AssetSwapped s
            when isLarge(Math.max(s.proceeds().minorUnits(), s.purchaseCost().minorUnits())) ->
                Optional.of(notify(
                        s.movementUid(),
                        s,
                        "LARGE_MOVEMENT",
                        s.proceeds().minorUnits() >= s.purchaseCost().minorUnits() ? s.proceeds() : s.purchaseCost()));
            case AccountOpened _ -> Optional.empty();
            default -> Optional.empty();
        };
    }

    private boolean isLarge(long minorUnits) {
        return minorUnits >= largeMovementThresholdMinorUnits;
    }

    private static Notification notify(UUID movementUid, LedgerEvent event, String kind, Money amount) {
        return new Notification(movementUid, event.accountId(), kind, amount, event.occurredAt());
    }
}
