package com.ffroliva.tinyledger.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.ffroliva.tinyledger.testsupport.AbstractIntegrationTest;
import com.jayway.jsonpath.JsonPath;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Spec §6.3 for the two asset endpoints, over HTTP and on Postgres: repeating a PUT answers 200 with the
 * original body and books nothing. It belongs at this layer because the in-memory store always kept the
 * uid; only the Postgres row lost it.
 *
 * <p>All 20 charged writes, four per test, are {@code mallory}'s: {@code alice}'s budget has only 10 to
 * spare (see {@link AbstractIntegrationTest#LOWERED_WRITE_LIMIT}).
 */
class AssetReplayIT extends AbstractIntegrationTest {

    private static final String BUY_TEN_VOO = """
            {"direction":"IN","assetSymbol":"VOO","assetClass":"EQUITY_ETF","quantity":"10",
             "costBasis":{"currency":"GBP","minorUnits":400000},"lotId":"L1","reference":"opening position"}""";

    private static final String MOVE_FOUR_VOO_OUT = """
            {"direction":"OUT","assetSymbol":"VOO","assetClass":"EQUITY_ETF","quantity":"4",
             "selector":"FIFO","reference":"to another broker"}""";

    /** Sells every VOO share the account holds, so deciding it a second time can only refuse it. */
    private static final String SWAP_ALL_VOO = """
            {"sold":{"assetSymbol":"VOO","assetClass":"EQUITY_ETF","quantity":"10","lotId":"L1"},
             "bought":{"assetSymbol":"SCHX","assetClass":"EQUITY_ETF","quantity":"20",
                       "cost":{"currency":"GBP","minorUnits":460000},"lotId":"L2"},
             "proceeds":{"currency":"GBP","minorUnits":460000},"reference":"harvest"}""";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private String token;
    private String accountUid;

    @BeforeEach
    void anAccountHoldingTenShares() throws Exception {
        token = bearer("mallory");
        String opened = send(post("/api/v1/accounts"), """
                {"name":"ACC-REPLAY","currency":"GBP"}""", 201);
        accountUid = JsonPath.read(opened, "$.accountUid");
        putAsset("asset-transfers", UUID.randomUUID(), BUY_TEN_VOO, 201);
    }

    @Test
    void aReplayedSwapAnswers200WithTheOriginalBodyAndBooksNothing() throws Exception {
        assertReplayed("asset-swaps", SWAP_ALL_VOO);
    }

    @Test
    void aReplayedTransferInAnswers200WithTheOriginalBodyAndBooksNothing() throws Exception {
        assertReplayed("asset-transfers", BUY_TEN_VOO.replace("L1", "L9"));
    }

    @Test
    void aReplayedTransferOutAnswers200WithTheOriginalBodyAndBooksNothing() throws Exception {
        assertReplayed("asset-transfers", MOVE_FOUR_VOO_OUT);
    }

    /**
     * A known limit, not a wish: a row written before the uid was recorded stays unrecognised, because
     * nothing rewrites it. The replay is decided afresh, so a swap of the whole holding is refused.
     */
    @Test
    void aSwapStoredWithoutItsUidIsDecidedAgainAndRefused() throws Exception {
        UUID uid = UUID.randomUUID();
        putAsset("asset-swaps", uid, SWAP_ALL_VOO, 201);
        forgetUid(uid);

        putAsset("asset-swaps", uid, SWAP_ALL_VOO, 422);
    }

    /** The costlier half of the same limit: while enough shares remain, the replay is booked again. */
    @Test
    void aTransferOutStoredWithoutItsUidIsBookedASecondTime() throws Exception {
        UUID uid = UUID.randomUUID();
        putAsset("asset-transfers", uid, MOVE_FOUR_VOO_OUT, 201);
        forgetUid(uid);
        int before = eventCount();

        putAsset("asset-transfers", uid, MOVE_FOUR_VOO_OUT, 201);

        assertThat(eventCount()).isEqualTo(before + 1);
    }

    private void assertReplayed(String resource, String body) throws Exception {
        UUID uid = UUID.randomUUID();
        String original = putAsset(resource, uid, body, 201);
        int before = eventCount();

        assertThat(putAsset(resource, uid, body, 200)).isEqualTo(original);
        assertThat(eventCount()).isEqualTo(before);
    }

    /** Puts the row in the state the earlier store left it in. */
    private void forgetUid(UUID uid) {
        assertThat(jdbcTemplate.update(
                        "UPDATE events SET client_movement_uid = NULL WHERE client_movement_uid = ?", uid))
                .isEqualTo(1);
    }

    private int eventCount() {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM events WHERE aggregate_id = ?", Integer.class, UUID.fromString(accountUid));
    }

    private String putAsset(String resource, UUID uid, String body, int expectedStatus) throws Exception {
        return send(put("/api/v1/accounts/{a}/{r}/{u}", accountUid, resource, uid), body, expectedStatus);
    }

    private String send(MockHttpServletRequestBuilder request, String body, int expectedStatus) throws Exception {
        MockHttpServletResponse response = mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn()
                .getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(expectedStatus);
        return response.getContentAsString();
    }
}
