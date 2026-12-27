package com.ffroliva.tinyledger.ledger.adapter.in.web;

import com.ffroliva.tinyledger.api.generated.model.Account;
import com.ffroliva.tinyledger.api.generated.model.AssetClassEnum;
import com.ffroliva.tinyledger.api.generated.model.AssetSwapRecord;
import com.ffroliva.tinyledger.api.generated.model.AssetSwapRequest;
import com.ffroliva.tinyledger.api.generated.model.AssetTransaction;
import com.ffroliva.tinyledger.api.generated.model.AssetTransferRequest;
import com.ffroliva.tinyledger.api.generated.model.Balance;
import com.ffroliva.tinyledger.api.generated.model.Money;
import com.ffroliva.tinyledger.api.generated.model.MovementAmount;
import com.ffroliva.tinyledger.api.generated.model.MovementRequest;
import com.ffroliva.tinyledger.api.generated.model.OpenAccountRequest;
import com.ffroliva.tinyledger.api.generated.model.SwapBoughtView;
import com.ffroliva.tinyledger.api.generated.model.SwapPurchaseLeg;
import com.ffroliva.tinyledger.api.generated.model.SwapSaleLeg;
import com.ffroliva.tinyledger.api.generated.model.SwapSoldView;
import com.ffroliva.tinyledger.api.generated.model.TaxLotDto;
import com.ffroliva.tinyledger.api.generated.model.TaxLotSelectorEnum;
import com.ffroliva.tinyledger.api.generated.model.Transaction;
import com.ffroliva.tinyledger.ledger.application.port.in.AssetSwap;
import com.ffroliva.tinyledger.ledger.application.port.in.AssetTransfer;
import com.ffroliva.tinyledger.ledger.application.port.in.MovementResult;
import com.ffroliva.tinyledger.ledger.application.port.in.OpenAccount;
import com.ffroliva.tinyledger.ledger.application.port.in.OpenedAccount;
import com.ffroliva.tinyledger.ledger.application.port.in.StrongBalance;
import com.ffroliva.tinyledger.ledger.domain.AssetClass;
import com.ffroliva.tinyledger.ledger.domain.AssetSwapped;
import com.ffroliva.tinyledger.ledger.domain.MovementType;
import com.ffroliva.tinyledger.ledger.domain.Quantity;
import com.ffroliva.tinyledger.ledger.domain.TaxLot;
import com.ffroliva.tinyledger.ledger.domain.TaxLotSelector;
import com.ffroliva.tinyledger.shared.AccountId;
import com.ffroliva.tinyledger.shared.error.InvalidAmountException;
import java.net.URI;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * Spec §4.6: the inbound web adapter owns wire DTO ↔ command and result ↔ response DTO, as hand-written
 * static functions. The generated {@code model.Money} and the domain {@code shared.Money} are different
 * shapes with the same fields; this is the only place that knows both.
 *
 * <p><strong>On {@code java:S4449} and the three suppressions below.</strong> Switching the generator to
 * {@code useJspecify} stamps the generated API package {@code @NullMarked}, which is the point — it makes
 * nullness an explicit contract instead of an assumption. It also makes every unannotated parameter
 * implicitly non-null, and openapi-generator 7.24.0 does not yet annotate constructor parameters or fluent
 * setters for properties the schema marks optional (upstream: OpenAPITools/openapi-generator#23683 and
 * #24338). So the generated declaration is stricter than {@code docs/api/openapi.yaml} actually is, and
 * Sonar reads six correct calls as violations.
 *
 * <p>Suppressed rather than worked around, because both alternatives are worse. Guarding the fluent
 * setters would only silence the three call sites that <em>are</em> optional and would leave the
 * constructor arguments, which cannot be skipped, still flagged; passing a non-null placeholder instead
 * would change the response body. {@code reference} and {@code balanceAfter} are optional in the spec and
 * null is their correct value.
 *
 * <p><strong>What invalidates these suppressions:</strong> the generator learning to emit
 * {@code @Nullable} on optional constructor parameters and setters. When that lands, delete all three and
 * let the rule answer again — if it stays quiet, the contract finally matches the schema; if it fires, the
 * finding is real and this comment was wrong.
 */
final class LedgerApiMapper {

    private LedgerApiMapper() {}

    static OpenAccount toCommand(OpenAccountRequest request, String caller) {
        return new OpenAccount(
                caller, request.getName(), com.ffroliva.tinyledger.shared.Money.currencyOf(request.getCurrency()));
    }

    static Account toAccount(OpenedAccount opened, OpenAccountRequest request, String caller) {
        return new Account(
                opened.accountId().value(), request.getName(), request.getCurrency(), at(opened.createdAt()), caller);
    }

    static com.ffroliva.tinyledger.shared.Money toMoney(MovementAmount amount) {
        return com.ffroliva.tinyledger.shared.Money.of(amount.getCurrency(), amount.getMinorUnits());
    }

    static com.ffroliva.tinyledger.shared.Money toMoney(Money money) {
        return money == null
                ? null
                : com.ffroliva.tinyledger.shared.Money.of(money.getCurrency(), money.getMinorUnits());
    }

    static Money toMoney(com.ffroliva.tinyledger.shared.Money money) {
        return money == null ? null : new Money(money.currency().getCurrencyCode(), money.minorUnits());
    }

    @SuppressWarnings("java:S4449")
    static Balance toBalance(StrongBalance balance) {
        return new Balance(
                balance.accountId().value(), toMoney(balance.amount()), at(balance.asOf()), balance.streamVersion());
    }

    static AssetTransfer toCommand(
            UUID accountUid, UUID transferUid, AssetTransferRequest request, String caller, boolean callerIsAdmin) {
        Quantity qty = toQuantity(request.getAssetSymbol(), request.getAssetClass(), request.getQuantity());
        TaxLotSelector selector = toSelector(request.getSelector());
        com.ffroliva.tinyledger.shared.Money costBasis = toMoney(request.getCostBasis());

        return new AssetTransfer(
                caller,
                callerIsAdmin,
                new AccountId(accountUid),
                transferUid,
                request.getDirection().name(),
                qty,
                costBasis,
                request.getLotId(),
                selector,
                request.getReference());
    }

    static AssetSwap toSwapCommand(
            UUID accountUid, UUID swapUid, AssetSwapRequest request, String caller, boolean callerIsAdmin) {
        SwapSaleLeg sold = request.getSold();
        SwapPurchaseLeg bought = request.getBought();
        return new AssetSwap(
                caller,
                callerIsAdmin,
                new AccountId(accountUid),
                swapUid,
                toQuantity(sold.getAssetSymbol(), sold.getAssetClass(), sold.getQuantity()),
                sold.getLotId(),
                toSelector(sold.getSelector()),
                toQuantity(bought.getAssetSymbol(), bought.getAssetClass(), bought.getQuantity()),
                toMoney(bought.getCost()),
                bought.getLotId(),
                toMoney(request.getProceeds()),
                request.getReference());
    }

    private static Quantity toQuantity(String symbol, AssetClassEnum assetClass, String amount) {
        AssetClass domainClass;
        try {
            domainClass = AssetClass.valueOf(assetClass.name());
        } catch (RuntimeException e) {
            throw new InvalidAmountException("invalid assetClass: " + assetClass);
        }
        try {
            return Quantity.of(symbol, domainClass, amount);
        } catch (IllegalArgumentException e) {
            throw new InvalidAmountException("invalid quantity: " + amount);
        }
    }

    private static TaxLotSelector toSelector(TaxLotSelectorEnum selector) {
        if (selector == null) return null;
        try {
            return TaxLotSelector.valueOf(selector.name());
        } catch (RuntimeException e) {
            throw new InvalidAmountException("invalid selector: " + selector);
        }
    }

    @SuppressWarnings("java:S4449")
    static Transaction toTransaction(MovementResult result, MovementRequest request) {
        return new Transaction(
                        result.movementUid(),
                        result.accountId().value(),
                        Transaction.TypeEnum.fromValue(result.type().name()),
                        direction(result.type()),
                        toMoney(result.amount()),
                        toMoney(result.balanceAfter()),
                        Transaction.StatusEnum.SETTLED,
                        at(result.occurredAt()),
                        at(result.occurredAt()))
                .reference(request.getReference());
    }

    @SuppressWarnings("java:S4449")
    static AssetTransaction toAssetTransaction(MovementResult result, AssetTransferRequest request) {
        AssetClass assetClass = AssetClass.valueOf(request.getAssetClass().name());
        Quantity qty = result.quantity() != null
                ? (result.quantity().isNegative() ? result.quantity().negated() : result.quantity())
                : Quantity.of(request.getAssetSymbol(), assetClass, request.getQuantity());

        List<TaxLotDto> lots = result.taxLots() != null
                ? result.taxLots().stream().map(LedgerApiMapper::toLotDto).toList()
                : List.of();

        return new AssetTransaction(
                        result.movementUid(),
                        result.accountId().value(),
                        AssetTransaction.TypeEnum.ASSET_TRANSFER,
                        AssetTransaction.DirectionEnum.fromValue(
                                request.getDirection().name()),
                        request.getAssetSymbol(),
                        request.getAssetClass(),
                        qty.toDecimal().toPlainString(),
                        toMoney(result.amount()),
                        AssetTransaction.StatusEnum.SETTLED,
                        at(result.occurredAt()),
                        at(result.occurredAt()))
                .taxLots(lots)
                .balanceAfter(toMoney(result.balanceAfter()))
                .reference(request.getReference());
    }

    @SuppressWarnings("java:S4449")
    static AssetSwapRecord toAssetSwapRecord(AssetSwapped swap) {
        return new AssetSwapRecord(
                        swap.movementUid(),
                        swap.accountId().value(),
                        AssetSwapRecord.TypeEnum.ASSET_SWAP,
                        new SwapSoldView(
                                swap.out().symbol(),
                                AssetClassEnum.fromValue(swap.out().assetClass().name()),
                                swap.out().toDecimal().toPlainString(),
                                swap.consumedLots().stream()
                                        .map(LedgerApiMapper::toLotDto)
                                        .toList()),
                        new SwapBoughtView(
                                swap.in().symbol(),
                                AssetClassEnum.fromValue(swap.in().assetClass().name()),
                                swap.in().toDecimal().toPlainString(),
                                toLotDto(swap.acquiredLot())),
                        toMoney(swap.proceeds()),
                        toMoney(swap.basisConsumed()),
                        toMoney(swap.realisedPnl()),
                        toMoney(swap.purchaseCost()),
                        toMoney(swap.balanceAfter()),
                        AssetSwapRecord.StatusEnum.SETTLED,
                        at(swap.occurredAt()))
                .reference(swap.reference());
    }

    private static TaxLotDto toLotDto(TaxLot lot) {
        return new TaxLotDto(
                lot.lotId(),
                lot.remaining().toDecimal().toPlainString(),
                toMoney(lot.costBasis()),
                at(lot.acquiredAt()));
    }

    /**
     * Spec §6.3/§6.5: a refusal is a 422 whose {@code type} is the rejection reason — and it replays as the
     * same 422, which is why {@code REJECTED_REPLAYED} lands here too.
     */
    static ErrorResponseException rejection(MovementResult result) {
        return problem(
                HttpStatus.UNPROCESSABLE_CONTENT,
                "/errors/" + result.rejectionReason(),
                switch (result.rejectionReason()) {
                    case "insufficient-funds" -> "Insufficient funds";
                    case "insufficient-holding" -> "Insufficient holding";
                    case "currency-mismatch" -> "Currency mismatch";
                    case "asset-mismatch" -> "Asset mismatch";
                    case "lot-id-conflict" -> "Lot id conflict";
                    default -> "Movement rejected";
                });
    }

    static ErrorResponseException problem(HttpStatus status, String type, String title) {
        ProblemDetail body = ProblemDetail.forStatus(status);
        body.setType(URI.create(type));
        body.setTitle(title);
        return new ErrorResponseException(status, body, null);
    }

    private static Transaction.DirectionEnum direction(MovementType type) {
        return type == MovementType.DEPOSIT ? Transaction.DirectionEnum.IN : Transaction.DirectionEnum.OUT;
    }

    private static OffsetDateTime at(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
