package com.wallet.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

class ClockConfigTest {
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final String CLOCK_DATE_PROPERTY = "test.clock.date";

    private final ClockConfig clockConfig = new ClockConfig();

    @Test
    @DisplayName("기본 시계는 한국 표준시를 밀리초 정밀도로 제공한다")
    void systemClock_usesMillisecondPrecisionInKst() {
        assertMillisecondPrecisionInKst(clockConfig.systemClock());
    }

    @Test
    @ResourceLock(Resources.SYSTEM_PROPERTIES)
    @DisplayName("로컬 시계는 밀리초 정밀도로 설정한 한국 표준시 날짜를 사용한다")
    void localClock_usesConfiguredDateWithMillisecondPrecision() {
        LocalDate configuredDate = LocalDate.now(KST).plusDays(7);
        String previousValue = System.setProperty(CLOCK_DATE_PROPERTY, configuredDate.toString());
        try {
            Clock clock = clockConfig.localClock();

            assertMillisecondPrecisionInKst(clock);
            assertThat(LocalDate.now(clock)).isEqualTo(configuredDate);
        } finally {
            if (previousValue == null) {
                System.clearProperty(CLOCK_DATE_PROPERTY);
            } else {
                System.setProperty(CLOCK_DATE_PROPERTY, previousValue);
            }
        }
    }

    private void assertMillisecondPrecisionInKst(Clock clock) {
        assertThat(clock.getZone()).isEqualTo(KST);
        assertThat(clock.instant().getNano() % 1_000_000).isZero();
    }
}
