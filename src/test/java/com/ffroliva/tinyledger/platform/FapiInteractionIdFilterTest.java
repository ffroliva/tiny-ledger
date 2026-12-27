package com.ffroliva.tinyledger.platform;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class FapiInteractionIdFilterTest {

    private final FapiInteractionIdFilter filter = new FapiInteractionIdFilter();

    private String echoed(String supplied) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (supplied != null) {
            request.addHeader(FapiInteractionIdFilter.HEADER, supplied);
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response.getHeader(FapiInteractionIdFilter.HEADER);
    }

    @Test
    void aValidUuidIsEchoedUnchanged() throws Exception {
        String supplied = "3f2504e0-4f89-41d3-9a0c-0305e82c3301";
        assertThat(echoed(supplied)).isEqualTo(supplied);
    }

    @Test
    void aNewlineBearingValueIsReplacedNotEchoed() throws Exception {
        // "zzz" is not a hex digit, so it cannot appear in the replacement UUID by chance. The
        // marker used to be "abc", which is valid hex: about one random UUID in 140 contains it,
        // and this assertion then failed with no change to the code.
        String forged = "zzz\nWARN  forged log line";
        assertThat(echoed(forged))
                .doesNotContain("\n")
                .isNotEqualTo(forged)
                .doesNotContain("zzz")
                .matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    }

    @Test
    void anOverlongValueIsReplaced() throws Exception {
        assertThat(echoed("x".repeat(4096))).hasSize(36);
    }

    @Test
    void aNonUuidValueIsReplacedWithAMintedUuid() throws Exception {
        assertThat(echoed("not-a-uuid")).matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    }

    @Test
    void anAbsentHeaderStillMints() throws Exception {
        assertThat(echoed(null)).hasSize(36);
    }
}
