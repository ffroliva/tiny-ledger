package com.ffroliva.tinyledger.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Fails when a decision in {@code docs/security/controls.md} has outlived its end date.
 *
 * <p>The name matches no default pattern of Surefire or Failsafe, on purpose: {@code verify} never runs
 * this class, so a date cannot turn a pull request red. {@code base-image-currency.yml} names it with
 * {@code -Dtest}, and {@code surefire.failIfNoSpecifiedTests} turns a stale name there into a failure.
 */
class ControlsRegisterExpiry {

    @Test
    void noDecisionIsPastItsEndDate() throws IOException {
        List<String> page = Files.readAllLines(ControlsRegister.PAGE);

        // First, or a page that no longer parses would hold no expired point and read as current.
        assertThat(ControlsRegister.violations(page)).isEmpty();
        assertThat(ControlsRegister.expired(page, LocalDate.now(ZoneOffset.UTC)))
                .as("open points to decide again in %s", ControlsRegister.PAGE)
                .isEmpty();
    }
}
