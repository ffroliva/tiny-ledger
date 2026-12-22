package com.ffroliva.tinyledger.ledger.domain;

/**
 * A canonical-form version was asked to encode an event it was never defined for. Hashing such an event
 * under that version would either omit it or produce a digest no later version could reproduce, so the
 * only safe answer is to refuse by name.
 */
public final class UnsupportedCanonicalFormException extends RuntimeException {

    public UnsupportedCanonicalFormException(int version, String eventType) {
        super("canonical form version %d cannot encode %s; use a later version".formatted(version, eventType));
    }
}
