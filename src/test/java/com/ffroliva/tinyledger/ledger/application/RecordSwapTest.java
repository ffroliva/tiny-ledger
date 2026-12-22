package com.ffroliva.tinyledger.ledger.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ffroliva.tinyledger.ledger.application.error.AccountNotFoundException;
import com.ffroliva.tinyledger.ledger.application.error.IdempotencyConflictException;
import com.ffroliva.tinyledger.ledger.application.error.OwnershipException;
import com.ffroliva.tinyledger.ledger.application.port.in.AssetSwap;
import com.ffroliva.tinyledger.ledger.application.port.in.AssetTransfer;
import com.ffroliva.tinyledger.ledger.application.port.in.Deposit;
import com.ffroliva.tinyledger.ledger.application.port.in.OpenAccount;
import com.ffroliva.tinyledger.ledger.application.port.in.Outcome;
import com.ffroliva.tinyledger.ledger.application.port.in.SwapResult;
import com.ffroliva.tinyledger.ledger.application.usecase.OpenAccountService;
import com.ffroliva.tinyledger.ledger.application.usecase.RecordMovementService;
import com.ffroliva.tinyledger.ledger.domain.AssetClass;
import com.ffroliva.tinyledger.ledger.domain.AssetSwapped;
import com.ffroliva.tinyledger.ledger.domain.LedgerEvent;
import com.ffroliva.tinyledger.ledger.domain.MovementType;
import com.ffroliva.tinyledger.ledger.domain.Quantity;
import com.ffroliva.tinyledger.ledger.domain.TaxLotSelector;
import com.ffroliva.tinyledger.shared.AccountId;
import com.ffroliva.tinyledger.shared.Money;
import com.ffroliva.tinyledger.shared.TenantId;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The swap pipeline: authorise, answer a replay, decide, append once, publish. */
class RecordSwapTest {

    private static final Currency GBP = Currency.getInstance("GBP");
    private static final Instant NOW = Instant.parse("2026-12-21T12:00:00Z");

    private final RecordMovementServiceTest.FakeStore store = new RecordMovementServiceTest.FakeStore();
    private final List<LedgerEvent> published = new ArrayList<>();
    private final RecordMovementService service =
            new RecordMovementService(store, published::add, () -> NOW, () -> TenantId.of("t-test"));
    private final OpenAccountService openService = new OpenAccountService(
            store, published::add, () -> NOW, UUID::randomUUID, owner -> 0, () -> TenantId.of("t-test"), 1);

    private AccountId opened;

    @BeforeEach
    void fundedAccount() {
        opened = openService.open(new OpenAccount("alice", "ACC-001", GBP)).accountId();
        service.deposit(new Deposit("alice", false, opened, UUID.randomUUID(), new Money(GBP, 10_000), null));
        service.transferAsset(new AssetTransfer(
                "alice",
                false,
                opened,
                UUID.randomUUID(),
                "IN",
                Quantity.of("VOO", AssetClass.EQUITY_ETF, "10"),
                new Money(GBP, 500_000),
                "L1",
                null,
                null));
    }

    private AssetSwap swap(String caller, UUID uid, long proceeds) {
        return new AssetSwap(
                caller,
                false,
                opened,
                uid,
                Quantity.of("VOO", AssetClass.EQUITY_ETF, "10"),
                null,
                null,
                Quantity.of("SCHX", AssetClass.EQUITY_ETF, "20"),
                new Money(GBP, 460_000),
                null,
                new Money(GBP, proceeds),
                "harvest");
    }

    @Test
    void aSwapIsCreatedPublishedAndCarriesTheRealisedResult() {
        int before = published.size();

        SwapResult result = service.swap(swap("alice", UUID.randomUUID(), 460_000));

        assertThat(result.movement().outcome()).isEqualTo(Outcome.CREATED);
        assertThat(result.movement().type()).isEqualTo(MovementType.ASSET_SWAP);
        assertThat(result.swap().realisedPnl()).isEqualTo(new Money(GBP, -40_000));
        assertThat(result.movement().balanceAfter()).isEqualTo(new Money(GBP, 10_000));
        assertThat(published).hasSize(before + 1).last().isInstanceOf(AssetSwapped.class);
    }

    @Test
    void replayingTheSameRequestReturnsTheOriginalWithoutASecondSwap() {
        UUID uid = UUID.randomUUID();
        SwapResult first = service.swap(swap("alice", uid, 460_000));
        int streamLength = store.read(opened).size();
        int publishedCount = published.size();

        SwapResult replay = service.swap(swap("alice", uid, 460_000));

        assertThat(replay.movement().outcome()).isEqualTo(Outcome.REPLAYED);
        assertThat(replay.swap()).isEqualTo(first.swap());
        assertThat(store.read(opened)).hasSize(streamLength);
        assertThat(published).hasSize(publishedCount);
    }

    @Test
    void theSameUidWithDifferentProceedsIsAnIdempotencyConflict() {
        UUID uid = UUID.randomUUID();
        service.swap(swap("alice", uid, 460_000));

        assertThatThrownBy(() -> service.swap(swap("alice", uid, 450_000)))
                .isInstanceOf(IdempotencyConflictException.class)
                .extracting("movementUid")
                .isEqualTo(uid);
    }

    @Test
    void aSwapReusingAnotherMovementsUidIsAnIdempotencyConflict() {
        UUID depositUid = UUID.randomUUID();
        service.deposit(new Deposit("alice", false, opened, depositUid, new Money(GBP, 1), null));

        assertThatThrownBy(() -> service.swap(swap("alice", depositUid, 460_000)))
                .isInstanceOf(IdempotencyConflictException.class);
    }

    @Test
    void aForeignCallerIsRefusedBeforeAnyIdempotencyAnswer() {
        UUID uid = UUID.randomUUID();
        service.swap(swap("alice", uid, 460_000));

        assertThatThrownBy(() -> service.swap(swap("mallory", uid, 460_000))).isInstanceOf(OwnershipException.class);
    }

    @Test
    void anAdminMayActForTheOwner() {
        AssetSwap asAdmin = new AssetSwap(
                "root",
                true,
                opened,
                UUID.randomUUID(),
                Quantity.of("VOO", AssetClass.EQUITY_ETF, "10"),
                null,
                null,
                Quantity.of("SCHX", AssetClass.EQUITY_ETF, "20"),
                new Money(GBP, 460_000),
                null,
                new Money(GBP, 460_000),
                null);

        assertThat(service.swap(asAdmin).movement().outcome()).isEqualTo(Outcome.CREATED);
    }

    @Test
    void anUnknownAccountIsNotFound() {
        AssetSwap lost = new AssetSwap(
                "alice",
                false,
                AccountId.random(),
                UUID.randomUUID(),
                Quantity.of("VOO", AssetClass.EQUITY_ETF, "10"),
                null,
                null,
                Quantity.of("SCHX", AssetClass.EQUITY_ETF, "20"),
                new Money(GBP, 460_000),
                null,
                new Money(GBP, 460_000),
                null);

        assertThatThrownBy(() -> service.swap(lost)).isInstanceOf(AccountNotFoundException.class);
    }

    @Test
    void aRefusedSwapIsRecordedAndReplaysAsTheSameRefusal() {
        UUID uid = UUID.randomUUID();
        AssetSwap tooMuch = new AssetSwap(
                "alice",
                false,
                opened,
                uid,
                Quantity.of("VOO", AssetClass.EQUITY_ETF, "11"),
                null,
                null,
                Quantity.of("SCHX", AssetClass.EQUITY_ETF, "20"),
                new Money(GBP, 460_000),
                null,
                new Money(GBP, 460_000),
                null);

        SwapResult first = service.swap(tooMuch);
        SwapResult again = service.swap(tooMuch);

        assertThat(first.movement().outcome()).isEqualTo(Outcome.REJECTED);
        assertThat(first.movement().rejectionReason()).isEqualTo("insufficient-holding");
        assertThat(first.swap()).isNull();
        assertThat(again.movement().outcome()).isEqualTo(Outcome.REJECTED_REPLAYED);
        assertThat(store.read(opened).stream().filter(e -> e instanceof AssetSwapped))
                .isEmpty();
    }

    private AssetSwap variant(UUID uid, String outLot, TaxLotSelector selector) {
        return new AssetSwap(
                "alice",
                false,
                opened,
                uid,
                Quantity.of("VOO", AssetClass.EQUITY_ETF, "10"),
                outLot,
                selector,
                Quantity.of("SCHX", AssetClass.EQUITY_ETF, "20"),
                new Money(GBP, 460_000),
                null,
                new Money(GBP, 460_000),
                "harvest");
    }

    @Test
    void theSameUidWithAnotherSelectorIsAnIdempotencyConflict() {
        UUID uid = UUID.randomUUID();
        service.swap(variant(uid, null, TaxLotSelector.HIFO));

        assertThat(service.swap(variant(uid, null, TaxLotSelector.HIFO))
                        .movement()
                        .outcome())
                .isEqualTo(Outcome.REPLAYED);
        assertThat(service.swap(variant(uid, null, null)).movement().outcome())
                .as("a request that states no selector cannot contradict the recorded one")
                .isEqualTo(Outcome.REPLAYED);
        assertThatThrownBy(() -> service.swap(variant(uid, null, TaxLotSelector.FIFO)))
                .isInstanceOf(IdempotencyConflictException.class);
    }

    @Test
    void theSameUidNamingAnotherSoldLotIsAnIdempotencyConflict() {
        UUID uid = UUID.randomUUID();
        service.swap(variant(uid, "L1", null));

        assertThatThrownBy(() -> service.swap(variant(uid, "L2", null)))
                .isInstanceOf(IdempotencyConflictException.class);
    }

    @Test
    void aNamedLotOrBoughtLotIdMismatchOnReplayIsAConflict() {
        UUID uid = UUID.randomUUID();
        AssetSwap withLot = new AssetSwap(
                "alice",
                false,
                opened,
                uid,
                Quantity.of("VOO", AssetClass.EQUITY_ETF, "10"),
                "L1",
                null,
                Quantity.of("SCHX", AssetClass.EQUITY_ETF, "20"),
                new Money(GBP, 460_000),
                "BOUGHT",
                new Money(GBP, 460_000),
                "harvest");
        service.swap(withLot);
        AssetSwap otherBoughtLot = new AssetSwap(
                "alice",
                false,
                opened,
                uid,
                withLot.out(),
                "L1",
                null,
                withLot.in(),
                withLot.cost(),
                "OTHER",
                withLot.proceeds(),
                "harvest");

        assertThat(service.swap(withLot).movement().outcome()).isEqualTo(Outcome.REPLAYED);
        assertThatThrownBy(() -> service.swap(otherBoughtLot)).isInstanceOf(IdempotencyConflictException.class);
    }
}
