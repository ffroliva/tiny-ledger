package com.ffroliva.tinyledger.ledger.domain;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ffroliva.tinyledger.shared.AccountId;
import com.ffroliva.tinyledger.shared.Money;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Version 1 of the canonical form is frozen and never learned to encode a swap. A stream that holds an
 * {@code AssetSwapped} must therefore fail to hash under version 1, loudly and by name, rather than
 * produce a digest that omits the event or one that a later version would not reproduce.
 */
class EventCanonicalFormSwapTest {

    private static final Currency USD = Currency.getInstance("USD");
    private static final Instant T = Instant.parse("2026-12-21T12:00:00Z");

    private static AssetSwapped swap() {
        Quantity voo = Quantity.of("VOO", AssetClass.EQUITY_ETF, "10");
        Quantity schx = Quantity.of("SCHX", AssetClass.EQUITY_ETF, "20");
        return new AssetSwapped(
                AccountId.random(),
                3,
                T,
                UUID.randomUUID(),
                voo,
                List.of(new TaxLot("L1", voo, new Money(USD, 500_000), T)),
                TaxLotSelector.HIFO,
                schx,
                new TaxLot("L2", schx, new Money(USD, 460_000), T),
                new Money(USD, 460_000),
                new Money(USD, 500_000),
                new Money(USD, -40_000),
                new Money(USD, 460_000),
                "harvest",
                new Money(USD, 1_000),
                "alice");
    }

    @Test
    void version1RejectsAnAssetSwappedLoudly() {
        assertThatThrownBy(() -> EventCanonicalForm.of(swap()))
                .isInstanceOf(UnsupportedCanonicalFormException.class)
                .hasMessageContaining("version 1")
                .hasMessageContaining("AssetSwapped");
    }
}
