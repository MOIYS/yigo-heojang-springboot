package com.wallet.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import java.util.TimeZone;

import javax.sql.DataSource;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(classes = WalletApplication.class)
class TimeZoneIntegrationTest {

    @Autowired
    private DataSource dataSource;

    @Test
    @DisplayName("애플리케이션이 기동하면 JVM 기본 시간대는 KST이다")
    void start_setsJvmDefaultTimeZoneToSeoul() {
        assertThat(TimeZone.getDefault().getID()).isEqualTo("Asia/Seoul");
    }

    @Test
    @DisplayName("애플리케이션 DB 세션의 시간은 UTC보다 9시간 빠르다")
    void connect_usesUtcPlusNineInDatabaseSession() throws SQLException {
        try (var connection = dataSource.getConnection();
             var statement = connection.createStatement();
             var result = statement.executeQuery(
                 "SELECT @@session.time_zone, TIMESTAMPDIFF(HOUR, UTC_TIMESTAMP(), NOW())")) {
            assertThat(result.next()).isTrue();
            assertThat(result.getString(1)).isEqualTo("+09:00");
            assertThat(result.getInt(2)).isEqualTo(9);
        }
    }
}
