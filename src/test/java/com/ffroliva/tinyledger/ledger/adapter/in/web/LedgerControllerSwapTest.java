package com.ffroliva.tinyledger.ledger.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ffroliva.tinyledger.ledger.application.port.in.AssetSwap;
import com.ffroliva.tinyledger.ledger.application.port.in.MovementResult;
import com.ffroliva.tinyledger.ledger.application.port.in.OpenAccountUseCase;
import com.ffroliva.tinyledger.ledger.application.port.in.Outcome;
import com.ffroliva.tinyledger.ledger.application.port.in.QueryStrongBalanceUseCase;
import com.ffroliva.tinyledger.ledger.application.port.in.RecordMovementUseCase;
import com.ffroliva.tinyledger.ledger.application.port.in.SwapResult;
import com.ffroliva.tinyledger.ledger.domain.AssetSwapped;
import com.ffroliva.tinyledger.ledger.domain.MovementType;
import com.ffroliva.tinyledger.ledger.domain.SwapFixtures;
import com.ffroliva.tinyledger.ledger.domain.TaxLotSelector;
import com.ffroliva.tinyledger.platform.CallerPrincipal;
import com.ffroliva.tinyledger.shared.AccountId;
import com.ffroliva.tinyledger.shared.Money;
import java.time.Instant;
import java.util.Currency;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** {@code PUT /asset-swaps/{swapUid}} as HTTP facts: the response table of §6.3 and the catalogue of §6.5. */
@WebMvcTest(LedgerController.class)
class LedgerControllerSwapTest {

    private static final UUID ACCOUNT = UUID.fromString("f91e6c0e-1f3d-4b2a-9c77-0b1c2d3e4f50");
    private static final UUID SWAP = UUID.fromString("8b0c1d2e-3f40-4152-8637-4a5b6c7d8e9f");
    private static final Instant NOW = Instant.parse("2026-12-21T12:00:00Z");
    private static final Currency GBP = Currency.getInstance("GBP");

    private static final String BODY = """
            {
              "sold": {"assetSymbol": "VOO", "assetClass": "EQUITY_ETF", "quantity": "10", "lotId": "L1"},
              "bought": {"assetSymbol": "SCHX", "assetClass": "EQUITY_ETF", "quantity": "20",
                         "cost": {"currency": "GBP", "minorUnits": 470000}, "lotId": "L2"},
              "proceeds": {"currency": "GBP", "minorUnits": 460000},
              "realisedPnl": {"currency": "GBP", "minorUnits": 999999},
              "reference": "harvest"
            }""";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private OpenAccountUseCase openAccount;

    @MockitoBean
    private RecordMovementUseCase recordMovement;

    @MockitoBean
    private QueryStrongBalanceUseCase strongBalance;

    @MockitoBean
    private CallerPrincipal callerPrincipal;

    @BeforeEach
    void caller() {
        given(callerPrincipal.current()).willReturn("captain-nemo");
    }

    private static AssetSwapped event() {
        return SwapFixtures.swap(new AccountId(ACCOUNT), 3, NOW, GBP, 460_000, 470_000, 990_000);
    }

    private static SwapResult answer(Outcome outcome) {
        AssetSwapped swap = event();
        return new SwapResult(
                new MovementResult(
                        swap.accountId(),
                        swap.movementUid(),
                        MovementType.ASSET_SWAP,
                        swap.version(),
                        swap.proceeds(),
                        swap.balanceAfter(),
                        swap.occurredAt(),
                        outcome,
                        null),
                swap);
    }

    private static SwapResult refusal(Outcome outcome, String reason) {
        return new SwapResult(
                new MovementResult(
                        new AccountId(ACCOUNT),
                        SWAP,
                        MovementType.ASSET_SWAP,
                        3,
                        Money.of("GBP", 0),
                        null,
                        NOW,
                        outcome,
                        reason),
                null);
    }

    private org.springframework.test.web.servlet.ResultActions swap(String body) throws Exception {
        return mvc.perform(put("/api/v1/accounts/{a}/asset-swaps/{s}", ACCOUNT, SWAP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    @Test
    void aNewSwapIsCreatedAndReturnsTheFiguresTheLedgerComputed() throws Exception {
        given(recordMovement.swap(any())).willReturn(answer(Outcome.CREATED));

        // the request body above carries a realisedPnl of 999999: it is not a field of the request, so it is
        // ignored, and the response states the ledger's own figure
        swap(BODY)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("ASSET_SWAP"))
                .andExpect(jsonPath("$.accountUid").value(ACCOUNT.toString()))
                .andExpect(jsonPath("$.sold.assetSymbol").value("VOO"))
                .andExpect(jsonPath("$.sold.quantity").value("10.000000"))
                .andExpect(jsonPath("$.sold.consumedLots[0].lotId").value("L1"))
                .andExpect(jsonPath("$.bought.assetSymbol").value("SCHX"))
                .andExpect(jsonPath("$.bought.acquiredLot.lotId").value("L2"))
                .andExpect(jsonPath("$.bought.acquiredLot.costBasis.minorUnits").value(470000))
                .andExpect(jsonPath("$.proceeds.minorUnits").value(460000))
                .andExpect(jsonPath("$.basisConsumed.minorUnits").value(500000))
                .andExpect(jsonPath("$.realisedPnl.minorUnits").value(-40000))
                .andExpect(jsonPath("$.purchaseCost.minorUnits").value(470000))
                .andExpect(jsonPath("$.balanceAfter.minorUnits").value(990000))
                .andExpect(jsonPath("$.status").value("SETTLED"));
    }

    @Test
    void aReplayIsAnOkWithTheOriginalAnswer() throws Exception {
        given(recordMovement.swap(any())).willReturn(answer(Outcome.REPLAYED));

        swap(BODY).andExpect(status().isOk()).andExpect(jsonPath("$.type").value("ASSET_SWAP"));
    }

    @Test
    void aRefusalIsA422WhoseTypeIsTheReasonAndReplaysAsTheSame422() throws Exception {
        given(recordMovement.swap(any())).willReturn(refusal(Outcome.REJECTED, "insufficient-funds"));
        swap(BODY)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.type").value("/errors/insufficient-funds"));

        given(recordMovement.swap(any())).willReturn(refusal(Outcome.REJECTED_REPLAYED, "insufficient-holding"));
        swap(BODY)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.type").value("/errors/insufficient-holding"));
    }

    @Test
    void aLotIdConflictIsNamedInItsOwnRight() throws Exception {
        given(recordMovement.swap(any())).willReturn(refusal(Outcome.REJECTED, "lot-id-conflict"));

        swap(BODY)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.type").value("/errors/lot-id-conflict"))
                .andExpect(jsonPath("$.title").value("Lot id conflict"));
    }

    @Test
    void theCommandCarriesTheResolvedCallerAndEveryStatedField() throws Exception {
        given(recordMovement.swap(any())).willReturn(answer(Outcome.CREATED));
        ArgumentCaptor<AssetSwap> captured = ArgumentCaptor.forClass(AssetSwap.class);

        swap(BODY).andExpect(status().isCreated());

        verify(recordMovement).swap(captured.capture());
        AssetSwap cmd = captured.getValue();
        assertThat(cmd.caller()).isEqualTo("captain-nemo");
        assertThat(cmd.accountId()).isEqualTo(new AccountId(ACCOUNT));
        assertThat(cmd.movementUid()).isEqualTo(SWAP);
        assertThat(cmd.out().symbol()).isEqualTo("VOO");
        assertThat(cmd.out().toDecimal()).isEqualByComparingTo("10");
        assertThat(cmd.outLotId()).isEqualTo("L1");
        assertThat(cmd.in().symbol()).isEqualTo("SCHX");
        assertThat(cmd.in().toDecimal()).isEqualByComparingTo("20");
        assertThat(cmd.inLotId()).isEqualTo("L2");
        assertThat(cmd.cost()).isEqualTo(Money.of("GBP", 470_000));
        assertThat(cmd.proceeds()).isEqualTo(Money.of("GBP", 460_000));
        assertThat(cmd.reference()).isEqualTo("harvest");
        assertThat(cmd.selector()).isNull();
    }

    @Test
    void aSelectorIsPassedThrough() throws Exception {
        given(recordMovement.swap(any())).willReturn(answer(Outcome.CREATED));
        ArgumentCaptor<AssetSwap> captured = ArgumentCaptor.forClass(AssetSwap.class);

        swap(BODY.replace("\"lotId\": \"L1\"", "\"selector\": \"FIFO\""));

        verify(recordMovement).swap(captured.capture());
        assertThat(captured.getValue().selector()).isEqualTo(TaxLotSelector.FIFO);
        assertThat(captured.getValue().outLotId()).isNull();
    }

    @Test
    void aQuantityFinerThanSixDecimalsIsABadRequest() throws Exception {
        swap(BODY.replace("\"quantity\": \"10\"", "\"quantity\": \"10.0000001\""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/errors/invalid-amount"));
    }

    @Test
    void aMissingLegIsABadRequest() throws Exception {
        swap("""
                {"sold": {"assetSymbol": "VOO", "assetClass": "EQUITY_ETF", "quantity": "10"},
                 "proceeds": {"currency": "GBP", "minorUnits": 1}}""").andExpect(status().isBadRequest());
    }
}
