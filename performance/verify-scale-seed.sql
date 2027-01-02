SET @month_shift = TIMESTAMPDIFF(MONTH, '2026-06-01', @base_date);
SET @base_month = DATE_FORMAT(@base_date, '%Y-%m');
SET @prev_month = DATE_FORMAT(TIMESTAMPADD(MONTH, -1, @base_date), '%Y-%m');

SELECT 'scale_active_members', COUNT(*) FROM member
WHERE email LIKE 'scale135-user-%' AND member_status = 'ACTIVE' AND NOT is_guest AND withdrawn_at IS NULL
UNION ALL SELECT 'scale_cards', COUNT(*) FROM user_card WHERE member_id BETWEEN 10001 AND 20000
UNION ALL SELECT 'notifications', COUNT(*) FROM notification WHERE deleted_at IS NULL
UNION ALL SELECT 'scale_expenses', COUNT(*) FROM expense WHERE member_id BETWEEN 10001 AND 20000
UNION ALL SELECT 'scale_payments', COUNT(*) FROM payment WHERE member_id BETWEEN 10001 AND 20000;

WITH notification_counts AS (
    SELECT m.member_id, COUNT(n.notification_id) AS notification_count
    FROM member m LEFT JOIN notification n ON n.member_id = m.member_id AND n.deleted_at IS NULL
    WHERE m.email LIKE 'scale135-user-%'
    GROUP BY m.member_id
)
SELECT 'members_with_1000_notifications', COUNT(*) FROM notification_counts WHERE notification_count = 1000
UNION ALL SELECT 'members_with_41_notifications', COUNT(*) FROM notification_counts WHERE notification_count = 41;

SELECT 'notification_order', SUM(created_at < previous_time) AS inversions,
       SUM(member_id = previous_member_id) AS adjacent_same_member
FROM (
    SELECT created_at, member_id, LAG(created_at) OVER notification_order AS previous_time,
           LAG(member_id) OVER notification_order AS previous_member_id
    FROM notification WINDOW notification_order AS (ORDER BY notification_id)
) times;

SELECT 'notification_date_or_key_mismatches', COUNT(*) FROM notification
WHERE created_at >= @base_date OR deleted_at IS NOT NULL
   OR NOT (deduplication_key <=> CONCAT('SCALE135:', notification_id));

SET SESSION information_schema_stats_expiry = 0;
SELECT 'notification_bytes', DATA_LENGTH, INDEX_LENGTH, DATA_LENGTH + INDEX_LENGTH,
       @@innodb_buffer_pool_size, DATA_LENGTH + INDEX_LENGTH > @@innodb_buffer_pool_size AS exceeds_buffer_pool
FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'notification';

SELECT 'member', COUNT(*) FROM member
UNION ALL SELECT 'user_card', COUNT(*) FROM user_card
UNION ALL SELECT 'user_card_monthly_state', COUNT(*) FROM user_card_monthly_state
UNION ALL SELECT 'user_benefit_usage', COUNT(*) FROM user_benefit_usage
UNION ALL SELECT 'notification', COUNT(*) FROM notification;
CHECKSUM TABLE member, user_card, user_card_monthly_state, user_benefit_usage, notification EXTENDED;

-- Compare each owned card against its template by source owner and card_id.
-- The signed row counts detect missing, unexpected and changed rows in both directions.
WITH card_rows AS (
    SELECT m.member_id, uc.card_id, uc.masked_card_number, uc.is_representative, uc.registered_at, uc.card_status,
           1 AS expected_row, 0 AS actual_row
    FROM member m JOIN user_card uc ON uc.member_id = MOD(m.member_id - 10001, 3) + 1
    WHERE m.member_id BETWEEN 10001 AND 20000
    UNION ALL
    SELECT member_id, card_id, masked_card_number, is_representative, registered_at, card_status, 0, 1
    FROM user_card WHERE member_id BETWEEN 10001 AND 20000
), differences AS (
    SELECT SUM(expected_row) AS expected_rows, SUM(actual_row) AS actual_rows
    FROM card_rows GROUP BY member_id, card_id, masked_card_number, is_representative, registered_at, card_status
    HAVING expected_rows <> actual_rows
)
SELECT 'user_card_mismatches', COALESCE(SUM(GREATEST(expected_rows - actual_rows, 0)), 0) AS missing,
       COALESCE(SUM(GREATEST(actual_rows - expected_rows, 0)), 0) AS unexpected FROM differences;

CREATE TEMPORARY TABLE scale_verify_mapping (PRIMARY KEY (user_card_id)) ENGINE=InnoDB AS
SELECT actual.user_card_id, original.user_card_id AS source_user_card_id
FROM user_card actual JOIN user_card original
    ON original.member_id = MOD(actual.member_id - 10001, 3) + 1 AND original.card_id = actual.card_id
WHERE actual.member_id BETWEEN 10001 AND 20000;

SELECT 'source_card_34_owner_count', COUNT(*) FROM user_card WHERE card_id = 34 AND member_id IN (1, 3)
UNION ALL SELECT 'source_user_card_7_monthly_rows', COUNT(*) FROM user_card_monthly_state WHERE user_card_id = 7
UNION ALL SELECT 'cloned_user_card_7_monthly_rows', COUNT(*)
FROM scale_verify_mapping m JOIN user_card_monthly_state s USING (user_card_id) WHERE m.source_user_card_id = 7;

WITH state_rows AS (
    SELECT m.user_card_id, DATE_FORMAT(TIMESTAMPADD(MONTH, @month_shift, CONCAT(s.base_year_month, '-01')), '%Y-%m') AS ym,
           s.prev_performance_amount, s.current_performance_amount, s.shared_limit_used, s.updated_at,
           1 AS expected_row, 0 AS actual_row
    FROM scale_verify_mapping m JOIN user_card_monthly_state s ON s.user_card_id = m.source_user_card_id
    WHERE s.base_year_month IN ('2026-05', '2026-06')
    UNION ALL
    SELECT s.user_card_id, s.base_year_month, s.prev_performance_amount, s.current_performance_amount,
           s.shared_limit_used, s.updated_at, 0, 1
    FROM user_card_monthly_state s JOIN user_card uc USING (user_card_id)
    WHERE uc.member_id BETWEEN 10001 AND 20000
), differences AS (
    SELECT SUM(expected_row) AS expected_rows, SUM(actual_row) AS actual_rows
    FROM state_rows GROUP BY user_card_id, ym, prev_performance_amount, current_performance_amount, shared_limit_used, updated_at
    HAVING expected_rows <> actual_rows
)
SELECT 'monthly_state_mismatches', COALESCE(SUM(GREATEST(expected_rows - actual_rows, 0)), 0) AS missing,
       COALESCE(SUM(GREATEST(actual_rows - expected_rows, 0)), 0) AS unexpected FROM differences;

WITH usage_rows AS (
    SELECT m.user_card_id, u.benefit_id,
           DATE_FORMAT(TIMESTAMPADD(MONTH, @month_shift, CONCAT(u.base_year_month, '-01')), '%Y-%m') AS ym,
           u.used_amount, u.used_count, TIMESTAMPADD(MONTH, @month_shift, u.last_applied_date) AS applied_date,
           u.daily_used_count, u.daily_used_amount, u.updated_at, 1 AS expected_row, 0 AS actual_row
    FROM scale_verify_mapping m JOIN user_benefit_usage u ON u.user_card_id = m.source_user_card_id
    WHERE u.base_year_month IN ('2026-05', '2026-06')
    UNION ALL
    SELECT u.user_card_id, u.benefit_id, u.base_year_month, u.used_amount, u.used_count, u.last_applied_date,
           u.daily_used_count, u.daily_used_amount, u.updated_at, 0, 1
    FROM user_benefit_usage u JOIN user_card uc USING (user_card_id)
    WHERE uc.member_id BETWEEN 10001 AND 20000
), differences AS (
    SELECT SUM(expected_row) AS expected_rows, SUM(actual_row) AS actual_rows
    FROM usage_rows GROUP BY user_card_id, benefit_id, ym, used_amount, used_count, applied_date,
                             daily_used_count, daily_used_amount, updated_at
    HAVING expected_rows <> actual_rows
)
SELECT 'benefit_usage_mismatches', COALESCE(SUM(GREATEST(expected_rows - actual_rows, 0)), 0) AS missing,
       COALESCE(SUM(GREATEST(actual_rows - expected_rows, 0)), 0) AS unexpected FROM differences;

WITH selection_rows AS (
    SELECT m.user_card_id, DATE_FORMAT(TIMESTAMPADD(MONTH, @month_shift, CONCAT(s.base_year_month, '-01')), '%Y-%m') AS ym,
           s.option_group_code, s.selected_option_key, 1 AS expected_row, 0 AS actual_row
    FROM scale_verify_mapping m JOIN user_card_benefit_selection s ON s.user_card_id = m.source_user_card_id
    WHERE s.base_year_month IN ('2026-05', '2026-06')
    UNION ALL
    SELECT s.user_card_id, s.base_year_month, s.option_group_code, s.selected_option_key, 0, 1
    FROM user_card_benefit_selection s JOIN user_card uc USING (user_card_id)
    WHERE uc.member_id BETWEEN 10001 AND 20000
), differences AS (
    SELECT SUM(expected_row) AS expected_rows, SUM(actual_row) AS actual_rows
    FROM selection_rows GROUP BY user_card_id, ym, option_group_code, selected_option_key
    HAVING expected_rows <> actual_rows
)
SELECT 'benefit_selection_mismatches', COALESCE(SUM(GREATEST(expected_rows - actual_rows, 0)), 0) AS missing,
       COALESCE(SUM(GREATEST(actual_rows - expected_rows, 0)), 0) AS unexpected FROM differences;

-- BenefitLimitCandidateMapper.xml and BenefitLimitCandidateCalculator.
WITH active_scale_cards AS (
    SELECT uc.user_card_id, uc.card_id,
           COALESCE(ns.benefit_limit_enabled, 1) AS benefit_enabled,
           COALESCE(ns.performance_shortage_enabled, 1) AS shortage_enabled,
           COALESCE(curr.current_performance_amount, 0) AS current_amount,
           COALESCE(curr.prev_performance_amount, prev.current_performance_amount, 0) AS prev_amount,
           COALESCE(curr.shared_limit_used, 0) AS shared_used
    FROM user_card uc JOIN member m USING (member_id)
    LEFT JOIN notification_setting ns ON ns.member_id = uc.member_id
    LEFT JOIN user_card_monthly_state curr ON curr.user_card_id = uc.user_card_id AND curr.base_year_month = @base_month
    LEFT JOIN user_card_monthly_state prev ON prev.user_card_id = uc.user_card_id AND prev.base_year_month = @prev_month
    WHERE uc.member_id BETWEEN 10001 AND 20000 AND m.member_status = 'ACTIVE' AND uc.card_status = 'ACTIVE'
), benefit_cards AS (
    SELECT uc.user_card_id, uc.card_id, uc.shared_used, rt.tier_id, rt.shared_monthly_limit,
           COALESCE(rt.min_performance_amount, 0) > 0 AS month_met
    FROM active_scale_cards uc
    LEFT JOIN performance_tier rt ON rt.card_id = uc.card_id AND rt.period_type = 'MONTH'
        AND rt.min_performance_amount = (
            SELECT MAX(pt.min_performance_amount) FROM performance_tier pt
            WHERE pt.card_id = uc.card_id AND pt.period_type = 'MONTH' AND pt.min_performance_amount <= uc.prev_amount
        )
    WHERE uc.benefit_enabled = 1
), benefits AS (
    SELECT uc.user_card_id, b.limit_group_code,
           COALESCE(btl.tier_monthly_limit, b.monthly_limit) AS monthly_limit,
           COALESCE(u.used_amount, 0) AS used_amount,
           b.require_performance = 'Y' AND b.performance_period = 'QUARTER' AS quarter_required,
           b.require_performance <> 'Y' OR (b.performance_period <> 'QUARTER' AND uc.month_met) AS eligible
    FROM benefit_cards uc JOIN benefit b ON b.card_id = uc.card_id
    LEFT JOIN benefit_tier_limit btl ON btl.benefit_id = b.benefit_id AND btl.tier_id = uc.tier_id
    LEFT JOIN user_benefit_usage u ON u.user_card_id = uc.user_card_id AND u.benefit_id = b.benefit_id
        AND u.base_year_month = @base_month
    LEFT JOIN user_card_benefit_selection sel ON sel.user_card_id = uc.user_card_id
        AND sel.base_year_month = @base_month AND sel.option_group_code = b.option_group_code
    WHERE b.is_active = 'Y' AND b.benefit_kind NOT IN ('GIFT', 'INSTALLMENT_FREE', 'RETROACTIVE')
        AND (b.option_group_code IS NULL OR b.option_key = sel.selected_option_key)
), benefit_limit_cards AS (
    SELECT user_card_id FROM benefits
    WHERE limit_group_code IS NULL AND eligible AND monthly_limit > 0 AND used_amount * 100 >= monthly_limit * 80
    UNION
    SELECT user_card_id FROM benefits WHERE limit_group_code IS NOT NULL
    GROUP BY user_card_id, limit_group_code
    HAVING SUM(quarter_required) = 0 AND SUM(eligible) > 0
        AND SUM(eligible AND monthly_limit IS NULL) = 0
        AND MIN(IF(eligible, monthly_limit, NULL)) = MAX(IF(eligible, monthly_limit, NULL))
        AND MIN(IF(eligible, monthly_limit, NULL)) > 0
        AND SUM(IF(eligible, used_amount, 0)) * 100 >= MIN(IF(eligible, monthly_limit, NULL)) * 80
    UNION
    SELECT user_card_id FROM benefit_cards WHERE shared_monthly_limit > 0 AND shared_used * 100 >= shared_monthly_limit * 80
), performance_targets AS (
    -- PerformanceShortageCandidateMapper.xml: first positive MONTH tier, with no state treated as zero.
    SELECT card_id, MIN(min_performance_amount) AS target FROM performance_tier
    WHERE period_type = 'MONTH' AND min_performance_amount > 0 GROUP BY card_id
)
SELECT 'benefit_limit_at_least_80_pct', COUNT(*) FROM benefit_limit_cards
UNION ALL
SELECT 'performance_below_80_pct', COUNT(*) FROM active_scale_cards uc JOIN performance_targets t USING (card_id)
WHERE uc.shortage_enabled = 1 AND uc.current_amount * 100 < t.target * 80
UNION ALL
SELECT 'performance_80_to_below_100_pct', COUNT(*) FROM active_scale_cards uc JOIN performance_targets t USING (card_id)
WHERE uc.shortage_enabled = 1 AND uc.current_amount * 100 >= t.target * 80 AND uc.current_amount < t.target;
