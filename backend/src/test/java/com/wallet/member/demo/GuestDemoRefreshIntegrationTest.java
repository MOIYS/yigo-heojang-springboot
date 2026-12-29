package com.wallet.member.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.wallet.boot.WalletApplication;
import com.wallet.engine.dto.SettlementCommand;
import com.wallet.engine.service.SettlementService;

@SpringBootTest(classes = WalletApplication.class)
@Transactional
class GuestDemoRefreshIntegrationTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final List<String> MEMBER_TABLES = List.of("user_card", "expense", "payment", "payment_qr",
        "point_wallet", "point_history", "membership_register", "member_term_agreement", "recommend_input",
        "notification", "simple_password_verification", "refresh_token", "member_personalization_category",
        "member_personalization_brand");
    private static final List<String> CARD_TABLES = List.of("user_card_benefit_selection", "user_card_monthly_state",
        "user_benefit_usage");
    private static final AtomicReference<Instant> NOW = new AtomicReference<>();

    @Autowired private DataSource dataSource;
    @Autowired private GuestDemoRefreshService refreshService;
    @Autowired private SettlementService settlementService;
    @Autowired private PlatformTransactionManager transactionManager;
    @MockitoSpyBean private GuestDemoData demoData;

    @TestBean(name = "systemClock", methodName = "testClock", enforceOverride = true)
    private Clock clock;

    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        jdbc = new JdbcTemplate(dataSource);
        at("2027-04-01T00:00:00");
        jdbc.update("UPDATE guest_demo_refresh SET last_refreshed_on = NULL WHERE id = 1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"2027-01-01T00:00:00", "2027-02-01T00:00:00", "2027-03-01T00:00:00",
        "2027-04-01T00:00:00", "2027-05-01T00:00:00", "2027-06-01T00:00:00", "2027-06-19T12:00:00",
        "2027-07-01T00:00:00", "2027-08-01T00:00:00", "2027-09-01T00:00:00", "2027-10-01T00:00:00",
        "2027-11-01T00:00:00", "2027-12-01T00:00:00"})
    @DisplayName("최근 5개월 거래를 현재까지 재생한 값이 정산 엔진으로 다시 계산한 값과 일치한다")
    void refreshIfDue_persistsReplayResults(String refreshTime) throws Exception {
        seedReferenceData();
        LocalDateTime now = at(refreshTime);
        refreshService.refreshIfDue();

        long guestId = guestId();
        assertThat(count("SELECT COUNT(*) FROM expense WHERE member_id = ? AND payment_date > ?", guestId, now))
            .isZero();
        YearMonth current = YearMonth.from(now);
        assertThat(jdbc.queryForList("""
            SELECT DISTINCT DATE_FORMAT(payment_date, '%Y-%m') FROM expense WHERE member_id = ? ORDER BY 1
            """, String.class, guestId)).hasSize(5).startsWith(current.minusMonths(4).toString())
            .endsWith(current.toString());
        assertThat(count("SELECT COUNT(*) FROM user_card WHERE member_id = ?", guestId)).isEqualTo(7);
        assertThat(snapshot(guestId).get("user_card_benefit_selection")).hasSize(10);
        assertThat(jdbc.queryForList("SELECT total_point FROM point_wallet WHERE member_id = ?", Long.class, guestId))
            .containsExactlyInAnyOrder(12_500L, 8_300L, 2_500L);
        assertThat(snapshot(guestId).get("point_history")).hasSize(7);
        assertThat(snapshot(guestId).get("membership_register")).hasSize(2);
        assertThat(snapshot(guestId).get("member_term_agreement")).hasSize(3);
        assertReplayMatches(guestId);
    }

    @Test
    @DisplayName("시행 전 약관 버전이 있어도 현재 버전에 동의하고 갱신을 완료한다")
    void refreshIfDue_agreesToCurrentTerms_whenFutureVersionExists() throws Exception {
        seedReferenceData();
        LocalDateTime nextVersionStartsAt = jdbc.queryForObject("SELECT NOW() + INTERVAL 30 DAY", LocalDateTime.class);
        Long termId = jdbc.queryForObject("SELECT term_id FROM term WHERE term_code = 'SERVICE_TERMS'", Long.class);
        Long currentVersionId = jdbc.queryForObject("""
            SELECT term_version_id FROM term_version WHERE term_id = ? AND effective_ended_at IS NULL
            """, Long.class, termId);
        jdbc.update("UPDATE term_version SET effective_ended_at = ? WHERE term_version_id = ?",
            nextVersionStartsAt, currentVersionId);
        jdbc.update("""
            INSERT INTO term_version (term_id, version, content, effective_started_at)
            VALUES (?, 'future-version', '시행 예정 약관', ?)
            """, termId, nextVersionStartsAt);

        refreshService.refreshIfDue();

        assertThat(jdbc.queryForList("""
            SELECT a.term_version_id FROM member_term_agreement a
            JOIN term_version v ON v.term_version_id = a.term_version_id
            WHERE a.member_id = ? AND v.term_id = ? AND a.is_agreed = TRUE
            """, Long.class, guestId(), termId)).containsExactly(currentVersionId);
        assertThat(lastRefreshDate()).isEqualTo(LocalDate.of(2027, 4, 1));
    }

    @Test
    @DisplayName("같은 날은 한 번만 처리하며 다음 날 갱신해도 데이터가 중복되지 않는다")
    void refreshIfDue_doesNotDuplicateRows() throws Exception {
        seedReferenceData();
        refreshService.refreshIfDue();
        long guestId = guestId();
        var first = snapshot(guestId);
        assertThat(first.get("member_personalization_category")).hasSize(2);
        assertThat(jdbc.queryForList("SELECT brand_name FROM member_personalization_brand WHERE member_id = ?",
            String.class, guestId)).containsExactlyInAnyOrder("스타벅스", "GS25", "CU");

        refreshService.refreshIfDue();
        assertThat(snapshot(guestId)).isEqualTo(first);

        at("2027-04-02T00:00:00");
        refreshService.refreshIfDue();
        assertThat(guestId()).isEqualTo(guestId);
        snapshot(guestId).forEach((table, rows) -> assertThat(rows).as(table).hasSize(first.get(table).size()));
        assertThat(jdbc.queryForList("SELECT brand_name FROM member_personalization_brand WHERE member_id = ?",
            String.class, guestId)).containsExactlyInAnyOrder("스타벅스", "GS25", "CU");
        assertThat(lastRefreshDate()).isEqualTo(LocalDate.of(2027, 4, 2));
    }

    @Test
    @DisplayName("재생성 도중 오류가 나면 직전 갱신의 데이터와 성공일이 복구된다")
    void refreshIfDue_restoresPreviousData_whenReplayFails() throws Exception {
        seedReferenceData();
        refreshService.refreshIfDue();
        long guestId = guestId();
        insertNotification(guestId);
        insertVerification(guestId);
        insertRefreshToken(guestId, "rollback-fixture");
        var before = snapshot(guestId);
        at("2027-05-01T00:00:00");
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new IllegalStateException("guest refresh rollback fixture");
        }).when(demoData).populate(eq(guestId), any(), any());

        var savepoint = new TransactionTemplate(transactionManager);
        savepoint.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
        assertThatThrownBy(() -> savepoint.executeWithoutResult(status -> refreshService.refreshIfDue()))
            .isInstanceOf(IllegalStateException.class).hasMessage("guest refresh rollback fixture");

        assertThat(snapshot(guestId)).isEqualTo(before);
        assertThat(lastRefreshDate()).isEqualTo(LocalDate.of(2027, 4, 1));
    }

    @Test
    @DisplayName("게스트 알림과 인증 이력만 정리하고 다른 회원의 데이터와 게스트 토큰을 보존한다")
    void refreshIfDue_preservesUnrelatedRows() throws Exception {
        seedReferenceData();
        refreshService.refreshIfDue();
        long guestId = guestId();
        long otherId = insertNormalMember();
        copyCards(guestId, otherId);
        insertNotification(otherId);
        insertVerification(otherId);
        insertRefreshToken(otherId, "ordinary-fixture");
        insertNotification(guestId);
        insertVerification(guestId);
        insertRefreshToken(guestId, "guest-fixture");
        var otherBefore = snapshot(otherId);
        var guestBefore = snapshot(guestId);

        at("2027-05-01T00:00:00");
        refreshService.refreshIfDue();

        assertThat(guestId()).isEqualTo(guestId);
        assertThat(snapshot(otherId)).isEqualTo(otherBefore);
        var refreshed = snapshot(guestId);
        assertThat(refreshed.get("notification")).isEmpty();
        assertThat(refreshed.get("simple_password_verification")).isEmpty();
        assertThat(refreshed.get("refresh_token")).isEqualTo(guestBefore.get("refresh_token"));
    }

    @Test
    @DisplayName("데모 이메일을 가진 일반 회원은 갱신 삭제 대상에서 제외된다")
    void refreshIfDue_preservesMember_whenGuestFlagIsFalse() throws Exception {
        seedReferenceData();
        refreshService.refreshIfDue();
        long memberId = guestId();
        jdbc.update("UPDATE member SET is_guest = FALSE WHERE member_id = ?", memberId);
        var before = snapshot(memberId);
        at("2027-05-01T00:00:00");

        var savepoint = new TransactionTemplate(transactionManager);
        savepoint.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
        assertThatThrownBy(() -> savepoint.executeWithoutResult(status -> refreshService.refreshIfDue()))
            .isInstanceOf(DuplicateKeyException.class);

        assertThat(snapshot(memberId)).isEqualTo(before);
    }

    @Test
    @DisplayName("기동 준비 이벤트가 지나간 갱신일을 보정한다")
    void refreshOnStartup_catchesUpMissedDay() throws Exception {
        seedReferenceData();
        refreshService.refreshIfDue();
        long guestId = guestId();
        at("2027-04-03T15:00:00");

        publishStartup();

        assertThat(lastRefreshDate()).isEqualTo(LocalDate.of(2027, 4, 3));
        assertThat(guestId()).isEqualTo(guestId);
        assertThat(count("SELECT COUNT(*) FROM expense WHERE member_id = ? AND payment_date = '2027-04-03 08:00:00'",
            guestId)).isEqualTo(1);
    }

    @Test
    @DisplayName("기동 시 필수 기준 데이터가 없으면 게스트를 만들지 않는다")
    void refreshOnStartup_skipsGuest_whenCatalogMissing() {
        jdbc.update("UPDATE card SET card_name = '게스트 테스트용 미등록 카드' WHERE card_name = 'ALL point 카드'");

        publishStartup();

        assertThat(count("SELECT COUNT(*) FROM member WHERE is_guest = TRUE")).isZero();
        assertThat(lastRefreshDate()).isNull();
    }

    @Test
    @DisplayName("기동 시 필요한 선택 혜택이 빠진 기준 데이터로는 게스트를 만들지 않는다")
    void refreshOnStartup_skipsGuest_whenSelectionMissing() throws Exception {
        seedReferenceData();
        jdbc.update("""
            UPDATE benefit SET is_active = 'N'
            WHERE card_id = (SELECT card_id FROM card WHERE card_name = 'YOU Wish 카드')
              AND option_group_code = 'WISH_PICK' AND option_key = 'DAILY'
            """);

        publishStartup();

        assertThat(count("SELECT COUNT(*) FROM member WHERE is_guest = TRUE")).isZero();
        assertThat(lastRefreshDate()).isNull();
    }

    private void assertReplayMatches(long guestId) {
        long replayId = insertNormalMember();
        copyCards(guestId, replayId);
        jdbc.update("""
            INSERT INTO user_card_benefit_selection (user_card_id, base_year_month, option_group_code, selected_option_key)
            SELECT target.user_card_id, s.base_year_month, s.option_group_code, s.selected_option_key
            FROM user_card_benefit_selection s JOIN user_card source ON source.user_card_id = s.user_card_id
            JOIN user_card target ON target.card_id = source.card_id AND target.member_id = ?
            WHERE source.member_id = ?
            """, replayId, guestId);
        var replaySteps = jdbc.query("""
            SELECT target.user_card_id, source.card_id, e.category_id, e.merchant_id, e.amount,
                   e.payment_type, e.is_interest_free, e.payment_date, e.applied_benefit_id, e.discount_amount
            FROM expense e JOIN user_card source ON source.user_card_id = e.user_card_id
            JOIN user_card target ON target.card_id = source.card_id AND target.member_id = ?
            WHERE e.member_id = ? ORDER BY e.payment_date, e.expense_id
            """, (rs, row) -> new ReplayStep(new SettlementCommand(rs.getLong(1), rs.getLong(2), rs.getLong(3),
                rs.getObject(4, Long.class), rs.getLong(5), rs.getString(6), "Y".equals(rs.getString(7)),
                rs.getObject(8, LocalDateTime.class)), rs.getObject(9, Long.class), rs.getLong(10)), replayId, guestId);
        for (var step : replaySteps) {
            var result = settlementService.applyPayment(step.command());
            assertThat(result.appliedBenefitId()).isEqualTo(step.benefitId());
            assertThat(result.discountAmount()).isEqualTo(step.discount());
        }
        assertEngineState("user_card_monthly_state", "s.base_year_month, s.prev_performance_amount, "
            + "s.current_performance_amount, s.shared_limit_used", guestId, replayId);
        assertEngineState("user_benefit_usage", "s.base_year_month, s.benefit_id, s.used_amount, s.used_count, "
            + "s.last_applied_date, s.daily_used_count, s.daily_used_amount", guestId, replayId);
    }

    private void assertEngineState(String table, String columns, long guestId, long replayId) {
        String sql = "SELECT c.card_id, " + columns + " FROM " + table
            + " s JOIN user_card c ON c.user_card_id = s.user_card_id WHERE c.member_id = ?";
        assertThat(jdbc.queryForList(sql, guestId))
            .containsExactlyInAnyOrderElementsOf(jdbc.queryForList(sql, replayId));
    }

    private void copyCards(long guestId, long otherId) {
        jdbc.update("""
            INSERT INTO user_card (member_id, card_id, masked_card_number, is_representative, registered_at)
            SELECT ?, card_id, masked_card_number, is_representative, registered_at FROM user_card WHERE member_id = ?
            """, otherId, guestId);
    }

    private Map<String, List<Map<String, Object>>> snapshot(long memberId) {
        var result = new LinkedHashMap<String, List<Map<String, Object>>>();
        for (String table : MEMBER_TABLES) {
            result.put(table, jdbc.queryForList("SELECT * FROM " + table + " WHERE member_id = ? ORDER BY 1", memberId));
        }
        for (String table : CARD_TABLES) {
            result.put(table, jdbc.queryForList("SELECT * FROM " + table + " WHERE user_card_id IN "
                + "(SELECT user_card_id FROM user_card WHERE member_id = ?) ORDER BY 1, 2, 3", memberId));
        }
        return result;
    }

    private void insertNotification(long memberId) {
        jdbc.update("""
            INSERT INTO notification (member_id, user_card_id, point_history_id, notification_type, title, content,
                                      deduplication_key)
            SELECT ?, (SELECT MIN(user_card_id) FROM user_card WHERE member_id = ?),
                (SELECT MIN(point_history_id) FROM point_history WHERE member_id = ?), 'TEST', 'fixture', 'fixture', 'test'
            """, memberId, memberId, memberId);
    }

    private void insertVerification(long memberId) {
        jdbc.update("""
            INSERT INTO simple_password_verification (member_id, verification_code_hash, verification_code_expires_at)
            VALUES (?, 'fixture-hash', '2027-12-01')
            """, memberId);
    }

    private void insertRefreshToken(long memberId, String tokenHash) {
        jdbc.update("""
            INSERT INTO refresh_token (member_id, token_hash, created_at, expires_at)
            VALUES (?, ?, '2027-04-01', '2027-12-01')
            """, memberId, tokenHash);
    }

    private long insertNormalMember() {
        String email = "guest-demo-replay@fixture.invalid";
        jdbc.update("INSERT INTO member (email, password_hash, name, nickname) VALUES (?, 'fixture', 'test', 'test')",
            email);
        return jdbc.queryForObject("SELECT member_id FROM member WHERE email = ? AND is_guest = FALSE", Long.class,
            email);
    }

    private void seedReferenceData() throws Exception {
        if (count("SELECT COUNT(*) FROM card WHERE card_name = 'ALL point 카드'") > 0) {
            return;
        }
        var connection = DataSourceUtils.getConnection(dataSource);
        try {
            for (String filename : List.of("90_seed_reference_data.sql", "91_seed_card_benefit.sql")) {
                // 운영 시드를 테스트 트랜잭션 안에서 실행해 다른 테스트에 남기지 않는다.
                String sql = Files.readString(Path.of("db", filename))
                    .replaceAll("(?m)^(START TRANSACTION|COMMIT);$", "");
                var resource = new ByteArrayResource(sql.getBytes(StandardCharsets.UTF_8), filename);
                ScriptUtils.executeSqlScript(connection, new EncodedResource(resource, StandardCharsets.UTF_8));
            }
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
        }
    }

    private void publishStartup() {
        try (var startup = new AnnotationConfigApplicationContext()) {
            startup.getEnvironment().getPropertySources().addFirst(
                new MapPropertySource("guest-demo-test", Map.of("demo.guest.enabled", "true")));
            startup.registerBean(GuestDemoRefreshService.class, () -> refreshService);
            startup.register(GuestDemoScheduler.class);
            startup.refresh();
            startup.publishEvent(new ApplicationReadyEvent(new SpringApplication(WalletApplication.class),
                new String[0], startup, Duration.ZERO));
        }
    }

    private long guestId() {
        return jdbc.queryForObject("SELECT member_id FROM member WHERE is_guest = TRUE", Long.class);
    }

    private LocalDate lastRefreshDate() {
        return jdbc.queryForObject("SELECT last_refreshed_on FROM guest_demo_refresh WHERE id = 1", LocalDate.class);
    }

    private long count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    private static Clock testClock() {
        NOW.set(LocalDateTime.parse("2027-04-01T00:00:00").atZone(SEOUL).toInstant());
        return new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
            @Override public Instant instant() { return NOW.get(); }
        };
    }

    private LocalDateTime at(String value) {
        LocalDateTime dateTime = LocalDateTime.parse(value);
        NOW.set(dateTime.atZone(SEOUL).toInstant());
        return dateTime;
    }

    private record ReplayStep(SettlementCommand command, Long benefitId, long discount) {
    }
}
