package com.ffroliva.tinyledger.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.ffroliva.tinyledger.shared.AccountId;
import com.ffroliva.tinyledger.shared.Money;
import com.ffroliva.tinyledger.shared.TenantId;
import java.time.Instant;
import java.util.Currency;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Version 2 of the canonical form: the five-field header, then the stream's tenant, then the payload.
 * Expectations are built by hand from the documented encoding ({@code length:value}, {@code -1:} for
 * absent), so they fail when the format changes and not merely when the output does.
 */
class EventCanonicalFormV2Test {

    private static final AccountId ID = new AccountId(UUID.fromString("00000000-0000-0000-0000-000000000001"));
    private static final UUID MOVEMENT = UUID.fromString("00000000-0000-0000-0000-0000000000ff");
    private static final Instant WHEN = Instant.ofEpochSecond(1_700_000_000L, 123_456_789);
    private static final String HEADER_ID = "36:00000000-0000-0000-0000-000000000001";
    private static final String HEADER_WHEN = "20:1700000000.123456789";
    private static final String UID = "36:00000000-0000-0000-0000-0000000000ff";
    private static final Currency GBP = Currency.getInstance("GBP");
    private static final TenantId T1 = TenantId.of("t-1");

    @Test
    void theVersionConstantIsTwoAndVersionOneIsUntouched() {
        assertThat(EventCanonicalForm.V2).isEqualTo(2);
        assertThat(EventCanonicalForm.V1).isEqualTo(1);
    }

    @Test
    void v2HashesTheStreamTenantRightAfterTheHeader() {
        MoneyDeposited event =
                new MoneyDeposited(ID, 2, WHEN, MOVEMENT, new Money(GBP, 100), "rent", new Money(GBP, 500), "bob");

        assertThat(EventCanonicalForm.ofV2(event, T1))
                .isEqualTo("14:MoneyDeposited" + HEADER_ID + "1:2" + HEADER_WHEN + "3:bob"
                        + "3:t-1" // the tenant, hashed here and nowhere else
                        + UID
                        + "7:GBP 100"
                        + "4:rent"
                        + "7:GBP 500");
    }

    @Test
    void v2OfAnAbsentTenantUsesTheNullEncodingAndDiffersFromAnyRealTenant() {
        MoneyDeposited event =
                new MoneyDeposited(ID, 2, WHEN, MOVEMENT, new Money(GBP, 100), "rent", new Money(GBP, 500), "bob");

        String legacy = EventCanonicalForm.ofV2(event, null);

        assertThat(legacy).contains("3:bob" + "-1:" + UID);
        assertThat(legacy).isNotEqualTo(EventCanonicalForm.ofV2(event, T1));
    }

    @Test
    void v2DiffersFromV1ForTheSameEventSoAVerifierCannotConfuseThem() {
        MoneyDeposited event =
                new MoneyDeposited(ID, 2, WHEN, MOVEMENT, new Money(GBP, 100), "rent", new Money(GBP, 500), "bob");

        assertThat(EventCanonicalForm.ofV2(event, null)).isNotEqualTo(EventCanonicalForm.of(event));
    }

    @Test
    void v2OfAnAssetSwappedIsFrozen() {
        Quantity voo = new Quantity("VOO", AssetClass.EQUITY_ETF, 10_000_000);
        Quantity schx = new Quantity("SCHX", AssetClass.EQUITY_ETF, 20_000_000);
        Money basis = new Money(GBP, 500_000);
        AssetSwapped event = new AssetSwapped(
                ID,
                4,
                WHEN,
                MOVEMENT,
                voo,
                List.of(new TaxLot("L1", voo, basis, WHEN)),
                TaxLotSelector.HIFO,
                schx,
                new TaxLot("L2", schx, new Money(GBP, 470_000), WHEN),
                new Money(GBP, 460_000),
                basis,
                new Money(GBP, -40_000),
                new Money(GBP, 470_000),
                "harvest",
                new Money(GBP, 990_000),
                "carol");

        assertThat(EventCanonicalForm.ofV2(event, T1))
                .isEqualTo("12:AssetSwapped" + HEADER_ID + "1:4" + HEADER_WHEN + "5:carol"
                        + "3:t-1"
                        + UID
                        + "23:VOO EQUITY_ETF 10000000" // sold
                        + "1:1" // consumed lot count, then the lot's four components
                        + "2:L1"
                        + "23:VOO EQUITY_ETF 10000000"
                        + "10:GBP 500000"
                        + HEADER_WHEN
                        + "4:HIFO"
                        + "24:SCHX EQUITY_ETF 20000000" // bought
                        + "1:1" // the acquired lot, encoded as a list of one
                        + "2:L2"
                        + "24:SCHX EQUITY_ETF 20000000"
                        + "10:GBP 470000"
                        + HEADER_WHEN
                        + "10:GBP 460000" // proceeds
                        + "10:GBP 500000" // basis consumed
                        + "10:GBP -40000" // realised P&L
                        + "10:GBP 470000" // purchase cost
                        + "7:harvest"
                        + "10:GBP 990000");
    }

    @Test
    void v2IsInjectiveOverEveryFieldOfASwap() {
        Set<String> seen = new HashSet<>();
        seen.add(EventCanonicalForm.ofV2(swap(base()), T1));
        List<Spec> variations = List.of(
                base().version(5),
                base().at(WHEN.plusNanos(1)),
                base().uid(UUID.fromString("00000000-0000-0000-0000-0000000000fe")),
                base().proceeds(460_001),
                base().cost(470_001),
                base().reference("harvest "),
                base().reference(null),
                base().selector(null),
                base().selector(TaxLotSelector.FIFO),
                base().actor("dave"),
                base().acquiredId("L3"),
                base().consumedId("L0"),
                base().balance(990_001));
        for (Spec variation : variations) {
            assertThat(seen.add(EventCanonicalForm.ofV2(swap(variation), T1)))
                    .as("a swap that differs in %s must hash differently", variation)
                    .isTrue();
        }
        assertThat(seen.add(EventCanonicalForm.ofV2(swap(base()), TenantId.of("t-2"))))
                .as("the tenant is part of the preimage")
                .isTrue();
    }

    @Test
    void v2CoversEveryEventTypeWithoutADefaultArm() {
        Quantity q = new Quantity("VOO", AssetClass.EQUITY_ETF, 1_000_000);
        List<LedgerEvent> everyType = List.of(
                new AccountOpened(ID, 1, WHEN, "alice", "ACC", GBP, T1),
                new MoneyDeposited(ID, 2, WHEN, MOVEMENT, new Money(GBP, 1), "r", new Money(GBP, 1), "bob"),
                new MoneyWithdrawn(ID, 3, WHEN, MOVEMENT, new Money(GBP, 1), "r", new Money(GBP, 0), "bob"),
                new AssetTransferred(
                        ID,
                        4,
                        WHEN,
                        MOVEMENT,
                        q,
                        new Money(GBP, 10),
                        List.of(new TaxLot("l", q, new Money(GBP, 10), WHEN)),
                        null,
                        "r",
                        new Money(GBP, 0),
                        "bob"),
                swap(base()),
                new MovementRejected(ID, 6, WHEN, MOVEMENT, MovementType.WITHDRAWAL, new Money(GBP, 9), "why", "bob"));

        for (LedgerEvent event : everyType) {
            String form = EventCanonicalForm.ofV2(event, T1);
            String type = event.eventType();
            assertThat(form).as(type).startsWith(type.length() + ":" + type);
            assertThat(form)
                    .as(type + " carries the tenant after the five-field header")
                    .contains("3:t-1");
        }
        assertThat(everyType.stream().map(LedgerEvent::eventType).distinct().count())
                .as("every sealed event type is exercised")
                .isEqualTo(6);
    }

    // ---- a swap built from a spec, so each field can be varied on its own -------------------------

    private static Spec base() {
        return new Spec();
    }

    private static final class Spec {
        long version = 4;
        Instant at = WHEN;
        UUID uid = MOVEMENT;
        long proceeds = 460_000;
        long cost = 470_000;
        String reference = "harvest";
        TaxLotSelector selector = TaxLotSelector.HIFO;
        String actor = "carol";
        String acquiredId = "L2";
        String consumedId = "L1";
        long balance = 990_000;

        Spec version(long v) {
            version = v;
            return this;
        }

        Spec at(Instant v) {
            at = v;
            return this;
        }

        Spec uid(UUID v) {
            uid = v;
            return this;
        }

        Spec proceeds(long v) {
            proceeds = v;
            return this;
        }

        Spec cost(long v) {
            cost = v;
            return this;
        }

        Spec reference(String v) {
            reference = v;
            return this;
        }

        Spec selector(TaxLotSelector v) {
            selector = v;
            return this;
        }

        Spec actor(String v) {
            actor = v;
            return this;
        }

        Spec acquiredId(String v) {
            acquiredId = v;
            return this;
        }

        Spec consumedId(String v) {
            consumedId = v;
            return this;
        }

        Spec balance(long v) {
            balance = v;
            return this;
        }

        @Override
        public String toString() {
            return "version=%d at=%s uid=%s proceeds=%d cost=%d reference=%s selector=%s actor=%s acquired=%s consumed=%s balance=%d"
                    .formatted(
                            version,
                            at,
                            uid,
                            proceeds,
                            cost,
                            reference,
                            selector,
                            actor,
                            acquiredId,
                            consumedId,
                            balance);
        }
    }

    private static AssetSwapped swap(Spec s) {
        Quantity voo = new Quantity("VOO", AssetClass.EQUITY_ETF, 10_000_000);
        Quantity schx = new Quantity("SCHX", AssetClass.EQUITY_ETF, 20_000_000);
        Money basis = new Money(GBP, 500_000);
        return new AssetSwapped(
                ID,
                s.version,
                s.at,
                s.uid,
                voo,
                List.of(new TaxLot(s.consumedId, voo, basis, s.at)),
                s.selector,
                schx,
                new TaxLot(s.acquiredId, schx, new Money(GBP, s.cost), s.at),
                new Money(GBP, s.proceeds),
                basis,
                new Money(GBP, s.proceeds - 500_000),
                new Money(GBP, s.cost),
                s.reference,
                new Money(GBP, s.balance),
                s.actor);
    }
}
