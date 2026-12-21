package com.ffroliva.tinyledger.ledger.application.port.in;

import com.ffroliva.tinyledger.ledger.domain.Quantity;
import com.ffroliva.tinyledger.ledger.domain.TaxLotSelector;
import com.ffroliva.tinyledger.shared.AccountId;
import com.ffroliva.tinyledger.shared.Money;
import java.util.UUID;

/**
 * Sell {@code out} and buy {@code in} inside one account, as one atomic movement.
 *
 * <p>{@code proceeds} is what the sale actually returned and {@code cost} is what the purchase actually
 * cost, both as totals in the account currency: the caller rounds once, so the ledger never multiplies
 * a price. There is deliberately no field for realised P&amp;L or for the basis consumed. The aggregate
 * computes both from the lots it consumes, and a number a caller could supply is a number the ledger
 * would have to trust.
 *
 * <p>{@code outLotId} names the one lot to sell from (a tax-loss harvest sells a specific lot); when it
 * is {@code null}, {@code selector} chooses (default {@code HIFO}). {@code inLotId} names the lot that
 * the purchase opens and defaults to the movement uid.
 */
public record AssetSwap(
        String caller,
        boolean callerIsAdmin,
        AccountId accountId,
        UUID movementUid,
        Quantity out,
        String outLotId,
        TaxLotSelector selector,
        Quantity in,
        Money cost,
        String inLotId,
        Money proceeds,
        String reference) {}
