package com.ffroliva.tinyledger.ledger.application.port.in;

public interface RecordMovementUseCase {
    MovementResult deposit(Deposit cmd);

    MovementResult withdraw(Withdraw cmd);

    MovementResult transferAsset(AssetTransfer cmd);

    /** Sells one asset and buys another in the same account, atomically (see {@link AssetSwap}). */
    SwapResult swap(AssetSwap cmd);
}
