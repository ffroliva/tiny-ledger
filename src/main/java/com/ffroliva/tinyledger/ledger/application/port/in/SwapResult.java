package com.ffroliva.tinyledger.ledger.application.port.in;

import com.ffroliva.tinyledger.ledger.domain.AssetSwapped;

/**
 * The outcome of recording a swap. {@code movement} is the same summary every other movement returns,
 * so tracing, metrics and the response table treat a swap like any other write; {@code swap} is the
 * recorded event, with the figures the ledger computed, and is {@code null} when the swap was refused.
 */
public record SwapResult(MovementResult movement, AssetSwapped swap) {}
