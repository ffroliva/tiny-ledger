package com.ffroliva.tinyledger.ledger.domain;

import com.ffroliva.tinyledger.shared.AccountId;
import com.ffroliva.tinyledger.shared.Money;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.UUID;

/** A well-formed {@link AssetSwapped} for tests that care about what happens to it, not how it is built. */
public final class SwapFixtures {

    private SwapFixtures() {}

    /**
     * Sells 10 VOO whose lot cost {@code 500_000} minor units for {@code proceeds}, and buys 20 SCHX for
     * {@code purchaseCost}. Realised P&amp;L is therefore {@code proceeds - 500_000}.
     */
    public static AssetSwapped swap(
            AccountId id,
            long version,
            Instant at,
            Currency currency,
            long proceeds,
            long purchaseCost,
            long balanceAfter) {
        Quantity sold = Quantity.of("VOO", AssetClass.EQUITY_ETF, "10");
        Quantity bought = Quantity.of("SCHX", AssetClass.EQUITY_ETF, "20");
        Money basis = new Money(currency, 500_000);
        return new AssetSwapped(
                id,
                version,
                at,
                UUID.randomUUID(),
                sold,
                List.of(new TaxLot("L1", sold, basis, at.minusSeconds(1))), // acquired before it was sold
                TaxLotSelector.HIFO,
                bought,
                new TaxLot("L2", bought, new Money(currency, purchaseCost), at),
                new Money(currency, proceeds),
                basis,
                new Money(currency, proceeds).minus(basis),
                new Money(currency, purchaseCost),
                "harvest",
                new Money(currency, balanceAfter),
                "alice");
    }
}
