package com.ffroliva.tinyledger.ledger.application.support;

import com.ffroliva.tinyledger.ledger.application.error.AccountNotFoundException;
import com.ffroliva.tinyledger.ledger.application.error.OwnershipException;
import com.ffroliva.tinyledger.ledger.application.error.TenantIsolationException;
import com.ffroliva.tinyledger.ledger.application.port.out.EventStorePort;
import com.ffroliva.tinyledger.ledger.application.port.out.TenantResolverPort;
import com.ffroliva.tinyledger.ledger.domain.Account;
import com.ffroliva.tinyledger.ledger.domain.LedgerEvent;
import com.ffroliva.tinyledger.shared.AccountId;
import java.util.List;

/**
 * Loads an account for a write and refuses a caller who may not touch it. Every write goes through here
 * first, so the order is one decision made once: the stream exists, it belongs to the caller's tenant,
 * and the caller owns it (or is an admin). Idempotency is answered only after this, never before.
 */
public final class AccountLoader {

    private final EventStorePort store;
    private final TenantResolverPort tenantResolver;

    public AccountLoader(EventStorePort store, TenantResolverPort tenantResolver) {
        this.store = store;
        this.tenantResolver = tenantResolver;
    }

    public Account authorised(String caller, boolean callerIsAdmin, AccountId accountId) {
        List<LedgerEvent> history = store.read(accountId);
        if (history.isEmpty()) throw new AccountNotFoundException(accountId);
        Account account = Account.rehydrate(history);
        // Tenant first, and independently — the same term, in the same position, as the strong read
        // (StrongBalanceService): evaluated before ownership so the admin disjunct below widens the
        // ownership term only, never the tenant boundary. A null tenant (a stream opened before
        // tenancy) fails closed rather than matching everyone.
        if (!tenantResolver.currentTenant().equals(account.tenantId())) {
            throw new TenantIsolationException(accountId);
        }
        // §6.4 D1: the role check already ran in the filter chain (SecurityConfig, ledger:writer).
        // This is the ownership term alone — ledger:admin widens it, and only it. The role term is
        // untouched: an admin without ledger:writer never reaches this line at all (N15, Task 5).
        if (!account.owner().equals(caller) && !callerIsAdmin) throw new OwnershipException(caller, accountId);
        return account;
    }
}
