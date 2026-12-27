package com.ffroliva.tinyledger.ledger.adapter.out.postgres;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.ffroliva.tinyledger.ledger.domain.AssetClass;
import com.ffroliva.tinyledger.ledger.domain.AssetTransferred;
import com.ffroliva.tinyledger.ledger.domain.MoneyDeposited;
import com.ffroliva.tinyledger.ledger.domain.MovementEvent;
import com.ffroliva.tinyledger.ledger.domain.Quantity;
import com.ffroliva.tinyledger.ledger.domain.SwapFixtures;
import com.ffroliva.tinyledger.ledger.domain.TaxLot;
import com.ffroliva.tinyledger.ledger.domain.TaxLotSelector;
import com.ffroliva.tinyledger.shared.AccountId;
import com.ffroliva.tinyledger.shared.Money;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * The unique index on {@code events.client_movement_uid} and {@code findByMovementUid} are the only
 * replay guard a movement has. An event type whose uid is not written to that column is invisible to
 * both, so a replayed request books it twice. This pins, without a database, that every movement
 * event type hands its uid to the INSERT.
 */
class PostgresEventStoreMovementUidTest {

    private static final Instant NOW = Instant.parse("2026-08-03T12:00:00Z");
    private static final Currency GBP = Currency.getInstance("GBP");

    private final JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
    private final PostgresEventStore store = new PostgresEventStore(jdbcTemplate, new ObjectMapper());

    @Test
    void aDepositWritesItsMovementUidToTheClientMovementUidColumn() {
        UUID uid = UUID.randomUUID();
        AccountId id = AccountId.random();
        MovementEvent deposit =
                new MoneyDeposited(id, 2, NOW, uid, new Money(GBP, 100), null, new Money(GBP, 100), null);

        assertThat(uidWrittenFor(id, deposit)).isEqualTo(uid);
    }

    @Test
    void anAssetTransferWritesItsMovementUidToTheClientMovementUidColumn() {
        UUID uid = UUID.randomUUID();
        AccountId id = AccountId.random();
        Quantity tenShares = Quantity.of("VOO", AssetClass.EQUITY_ETF, "10.000000");
        MovementEvent transfer = new AssetTransferred(
                id,
                2,
                NOW,
                uid,
                tenShares,
                new Money(GBP, 4_000_00),
                List.of(new TaxLot("lot-1", tenShares, new Money(GBP, 4_000_00), NOW)),
                TaxLotSelector.FIFO,
                "buy VOO",
                new Money(GBP, 0),
                "alice");

        assertThat(uidWrittenFor(id, transfer)).isEqualTo(uid);
    }

    @Test
    void anAssetSwapWritesItsMovementUidToTheClientMovementUidColumn() {
        AccountId id = AccountId.random();
        MovementEvent swap = SwapFixtures.swap(id, 2, NOW, GBP, 460_000, 470_000, 990_000);

        assertThat(uidWrittenFor(id, swap)).isEqualTo(swap.movementUid());
    }

    /** The last bind argument of the INSERT is {@code client_movement_uid}. */
    private UUID uidWrittenFor(AccountId id, MovementEvent event) {
        given(jdbcTemplate.queryForObject(anyString(), eq(Long.class), eq(id.value())))
                .willReturn(1L);
        store.append(id, 1, List.of(event));

        ArgumentCaptor<Object> bound = ArgumentCaptor.forClass(Object.class);
        verify(jdbcTemplate)
                .update(
                        anyString(),
                        bound.capture(),
                        bound.capture(),
                        bound.capture(),
                        bound.capture(),
                        bound.capture(),
                        bound.capture());
        List<Object> args = new ArrayList<>(bound.getAllValues());
        return (UUID) args.get(args.size() - 1);
    }
}
