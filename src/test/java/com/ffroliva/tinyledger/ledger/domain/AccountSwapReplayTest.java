package com.ffroliva.tinyledger.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ffroliva.tinyledger.ledger.application.port.in.AssetTransfer;
import com.ffroliva.tinyledger.ledger.application.port.in.Deposit;
import com.ffroliva.tinyledger.ledger.application.port.in.OpenAccount;
import com.ffroliva.tinyledger.shared.AccountId;
import com.ffroliva.tinyledger.shared.Money;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A stored {@link AssetSwapped} must rebuild exactly the lots and cash the aggregate held when it was written. */
class AccountSwapReplayTest {

    private static final Currency USD = Currency.getInstance("USD");
    private static final Instant T = Instant.parse("2026-12-21T12:00:00Z");
    private static final Quantity SOLD_ALL = Quantity.of("VOO", AssetClass.EQUITY_ETF, "10");
    private static final Quantity BOUGHT = Quantity.of("SCHX", AssetClass.EQUITY_ETF, "20");

    /** $10,000.00 cash and a 10-share VOO lot (id {@code L1}) that cost $5,000.00. Version 3. */
    private static List<LedgerEvent> funded() {
        AccountId id = AccountId.random();
        List<LedgerEvent> history = new ArrayList<>(Account.open(id, new OpenAccount("alice", "ACC", USD), T, null));
        history.addAll(Account.rehydrate(history)
                .deposit(new Deposit("alice", false, id, UUID.randomUUID(), new Money(USD, 1_000_000), null), T));
        history.addAll(Account.rehydrate(history)
                .transferAsset(
                        new AssetTransfer(
                                "alice",
                                false,
                                id,
                                UUID.randomUUID(),
                                "IN",
                                SOLD_ALL,
                                new Money(USD, 500_000),
                                "L1",
                                null,
                                null),
                        T));
        return history;
    }

    private static AssetSwapped swapOf(
            List<LedgerEvent> history, Quantity out, TaxLot consumed, long proceedsMinor, long costMinor) {
        TaxLot acquired = new TaxLot("L2", BOUGHT, new Money(USD, costMinor), T);
        return new AssetSwapped(
                history.getFirst().accountId(),
                history.size() + 1,
                T,
                UUID.randomUUID(),
                out,
                List.of(consumed),
                TaxLotSelector.HIFO,
                BOUGHT,
                acquired,
                new Money(USD, proceedsMinor),
                consumed.costBasis(),
                new Money(USD, proceedsMinor).minus(consumed.costBasis()),
                new Money(USD, costMinor),
                "harvest",
                new Money(USD, 1_000_000 + proceedsMinor - costMinor),
                "alice");
    }

    @Test
    void replayConsumesTheSoldLotAndAcquiresTheBoughtOne() {
        List<LedgerEvent> history = funded();
        TaxLot l1 = new TaxLot("L1", SOLD_ALL, new Money(USD, 500_000), T);
        history.add(swapOf(history, SOLD_ALL, l1, 460_000, 450_000));

        Account account = Account.rehydrate(history);

        assertThat(account.holding("VOO", AssetClass.EQUITY_ETF).microUnits()).isZero();
        assertThat(account.lots("VOO", AssetClass.EQUITY_ETF)).isEmpty();
        assertThat(account.holding("SCHX", AssetClass.EQUITY_ETF)).isEqualTo(BOUGHT);
        assertThat(account.costBasis("SCHX", AssetClass.EQUITY_ETF)).isEqualTo(new Money(USD, 450_000));
        assertThat(account.balance()).isEqualTo(new Money(USD, 1_010_000));
        assertThat(account.version()).isEqualTo(4);
    }

    @Test
    void replayLeavesTheUnsoldRemainderOfAPartlyConsumedLot() {
        List<LedgerEvent> history = funded();
        Quantity four = Quantity.of("VOO", AssetClass.EQUITY_ETF, "4");
        TaxLot soldPiece = new TaxLot("L1", four, new Money(USD, 200_000), T);
        history.add(swapOf(history, four, soldPiece, 180_000, 180_000));

        Account account = Account.rehydrate(history);

        assertThat(account.lots("VOO", AssetClass.EQUITY_ETF))
                .containsExactly(
                        new TaxLot("L1", Quantity.of("VOO", AssetClass.EQUITY_ETF, "6"), new Money(USD, 300_000), T));
    }

    @Test
    void replayOfASwapThatConsumesALotTheAccountNeverHeldFailsLoudly() {
        List<LedgerEvent> history = funded();
        TaxLot phantom = new TaxLot("NOPE", SOLD_ALL, new Money(USD, 500_000), T);
        history.add(swapOf(history, SOLD_ALL, phantom, 460_000, 450_000));

        assertThatThrownBy(() -> Account.rehydrate(history))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("NOPE");
    }
}
