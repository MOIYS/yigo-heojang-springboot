-- Run through load-scale-seed.sh. The notification statement is repeated in the same session.
-- Deliberately feed invalid JSON to MySQL on a failed guard so the batch client stops.
DO CASE
    WHEN BINARY DATABASE() = 'wallet_perf' THEN 0
    ELSE JSON_LENGTH('Scale seed requires the wallet_perf database')
END;

DO CASE
    WHEN @base_date IS NOT NULL AND DAYOFMONTH(@base_date) = 1
        AND REGEXP_LIKE(@seed_hash, '^[$]2[aby][$]10[$][./A-Za-z0-9]{53}$', 'c')
        AND NOT EXISTS (SELECT 1 FROM member WHERE member_id >= 10001 OR email LIKE 'scale135-user-%')
        AND NOT EXISTS (SELECT 1 FROM notification)
        AND (SELECT COUNT(*) FROM user_card WHERE member_id IN (1, 2, 3)) = 16
    THEN 0
    ELSE JSON_LENGTH('Scale seed requires the base fixtures and no previous scale data')
END;

SET @month_shift = TIMESTAMPDIFF(MONTH, '2026-06-01', @base_date);
SET @fixed_fixture_time = '2026-01-01 00:00:00';

START TRANSACTION;

-- The base fixtures omit these times. Full-table checksums include fixture rows too.
UPDATE user_card SET registered_at = @fixed_fixture_time WHERE member_id IN (1, 2, 3);
UPDATE user_card_monthly_state s JOIN user_card uc USING (user_card_id)
SET s.updated_at = @fixed_fixture_time WHERE uc.member_id IN (1, 2, 3);
UPDATE user_benefit_usage u JOIN user_card uc USING (user_card_id)
SET u.updated_at = @fixed_fixture_time WHERE uc.member_id IN (1, 2, 3);

INSERT INTO member (member_id, email, password_hash, name, nickname, member_status, created_at, updated_at)
WITH RECURSIVE number_0_to_99 AS (
    SELECT 0 AS n
    UNION ALL
    SELECT n + 1 FROM number_0_to_99 WHERE n < 99
), account_numbers AS (
    SELECT hundreds.n * 100 + units.n + 1 AS account_no
    FROM number_0_to_99 hundreds CROSS JOIN number_0_to_99 units
)
SELECT 10000 + account_no, CONCAT('scale135-user-', LPAD(account_no, 5, '0'), '@example.test'),
       @seed_hash, CONCAT('Scale member ', account_no), CONCAT('Scale ', account_no),
       'ACTIVE', @fixed_fixture_time, @fixed_fixture_time
FROM account_numbers ORDER BY account_no;

-- user_card_id uses the account number and the source holdings' ID. card_id alone
-- would be ambiguous because card 34 belongs to both source members 1 and 3.
CREATE TEMPORARY TABLE scale_card_mapping (
    user_card_id BIGINT PRIMARY KEY,
    member_id BIGINT NOT NULL,
    source_user_card_id BIGINT NOT NULL
) ENGINE=InnoDB;

INSERT INTO scale_card_mapping (user_card_id, member_id, source_user_card_id)
SELECT (m.member_id - 10000) * 100 + uc.user_card_id, m.member_id, uc.user_card_id
FROM member m JOIN user_card uc ON uc.member_id = MOD(m.member_id - 10001, 3) + 1
WHERE m.member_id BETWEEN 10001 AND 20000;

INSERT INTO user_card (user_card_id, member_id, card_id, masked_card_number, is_representative, registered_at, card_status)
SELECT mapping.user_card_id, mapping.member_id, uc.card_id, uc.masked_card_number,
       uc.is_representative, uc.registered_at, uc.card_status
FROM scale_card_mapping mapping JOIN user_card uc ON uc.user_card_id = mapping.source_user_card_id
ORDER BY mapping.user_card_id;

INSERT INTO user_card_monthly_state (user_card_id, base_year_month, prev_performance_amount,
    current_performance_amount, shared_limit_used, updated_at)
SELECT mapping.user_card_id,
       DATE_FORMAT(TIMESTAMPADD(MONTH, @month_shift, CONCAT(s.base_year_month, '-01')), '%Y-%m'),
       s.prev_performance_amount, s.current_performance_amount, s.shared_limit_used, s.updated_at
FROM scale_card_mapping mapping JOIN user_card_monthly_state s ON s.user_card_id = mapping.source_user_card_id
WHERE s.base_year_month IN ('2026-05', '2026-06')
ORDER BY mapping.user_card_id, s.base_year_month;

INSERT INTO user_benefit_usage (user_card_id, benefit_id, base_year_month, used_amount, used_count,
    last_applied_date, daily_used_count, daily_used_amount, updated_at)
SELECT mapping.user_card_id, u.benefit_id,
       DATE_FORMAT(TIMESTAMPADD(MONTH, @month_shift, CONCAT(u.base_year_month, '-01')), '%Y-%m'),
       u.used_amount, u.used_count, TIMESTAMPADD(MONTH, @month_shift, u.last_applied_date),
       u.daily_used_count, u.daily_used_amount, u.updated_at
FROM scale_card_mapping mapping JOIN user_benefit_usage u ON u.user_card_id = mapping.source_user_card_id
WHERE u.base_year_month IN ('2026-05', '2026-06')
ORDER BY mapping.user_card_id, u.benefit_id, u.base_year_month;

INSERT INTO user_card_benefit_selection (user_card_id, base_year_month, option_group_code, selected_option_key)
SELECT mapping.user_card_id,
       DATE_FORMAT(TIMESTAMPADD(MONTH, @month_shift, CONCAT(s.base_year_month, '-01')), '%Y-%m'),
       s.option_group_code, s.selected_option_key
FROM scale_card_mapping mapping JOIN user_card_benefit_selection s ON s.user_card_id = mapping.source_user_card_id
WHERE s.base_year_month IN ('2026-05', '2026-06')
ORDER BY mapping.user_card_id, s.base_year_month, s.option_group_code;

COMMIT;
SET @seed_hash = NULL;

-- Notification batch
START TRANSACTION;

INSERT INTO notification (notification_id, member_id, user_card_id, notification_type,
    title, content, notification_status, scheduled_at, sent_at, created_at, deduplication_key)
WITH RECURSIVE number_0_to_99 AS (
    SELECT 0 AS n
    UNION ALL
    SELECT n + 1 FROM number_0_to_99 WHERE n < 99
), batch_numbers AS (
    SELECT @notification_offset + hundreds.n * 100 + units.n + 1 AS notification_no
    FROM number_0_to_99 hundreds CROSS JOIN number_0_to_99 units
), notification_groups AS (
    SELECT notification_no, (notification_no * 100000) DIV 505900 AS frequent_so_far,
           ((notification_no - 1) * 100000) DIV 505900 AS frequent_before
    FROM batch_numbers WHERE notification_no <= 505900
), batch_rows AS (
    -- Space 100,000 frequent-group slots across the timeline. Rotate through the
    -- members of each group so nearby IDs represent different accounts.
    SELECT notification_no,
           CASE WHEN frequent_so_far > frequent_before THEN 10001 + MOD(frequent_so_far - 1, 100)
                ELSE 10101 + MOD(notification_no - frequent_so_far - 1, 9900) END AS member_id,
           TIMESTAMPADD(SECOND, notification_no - 505901, CAST(@base_date AS DATETIME)) AS created_at
    FROM notification_groups
)
SELECT b.notification_no, b.member_id, uc.user_card_id,
       CASE WHEN MOD(b.notification_no, 2) = 0 THEN 'BENEFIT_LIMIT' ELSE 'PERFORMANCE_SHORTAGE' END,
       '등록 카드의 월간 혜택과 실적을 확인해 주세요',
       CONCAT('등록한 카드의 이번 달 할인 혜택과 이용 실적을 확인할 수 있습니다. ',
              '카드 상세 화면에서 혜택별 월 한도와 남은 할인 금액을 확인해 주세요. ',
              '전월 실적에 따라 적용되는 혜택과 한도가 달라질 수 있습니다. ',
              '월말까지 실적을 채우면 다음 달에 적용되는 혜택도 확인할 수 있습니다.'),
       'SENT', b.created_at, b.created_at, b.created_at, CONCAT('SCALE135:', b.notification_no)
FROM batch_rows b JOIN user_card uc ON uc.member_id = b.member_id AND uc.is_representative = 1
ORDER BY b.notification_no;

COMMIT;
