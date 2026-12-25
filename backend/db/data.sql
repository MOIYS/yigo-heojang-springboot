-- ============================================================
-- data.sql — 개발·테스트용 회원과 회원별 이용 데이터
-- 대상 스키마: Flyway V1__init_schema.sql (MySQL 8.0)
-- 전체 시연 순서: Flyway V1 → 90_seed_reference_data.sql → 이 파일 → 91 → 92 → 93 → 94
-- ID를 고정해 참조 관계와 테스트 결과를 예측할 수 있게 한다.
-- 비밀번호와 토큰은 테스트용 해시 문자열이다.
-- ============================================================

SET NAMES utf8mb4;

START TRANSACTION;

-- ============================================================
-- 1. 회원 · 인증
-- ============================================================

INSERT INTO member (
    member_id, email, password_hash, name, nickname, member_status,
    created_at, updated_at, withdrawn_at
) VALUES
    (1, 'active@example.com',
     '$2a$10$Exc5x/juU54pWSz1Wo8E7Opgva7S.1W5uq6in1D/BH.krG3gKs93C',
     '김활성', '별명A', 'ACTIVE',
     '2026-06-01 09:00:00', '2026-07-20 10:00:00', NULL),

    (2, 'suspended@example.com',
     '$2a$10$Exc5x/juU54pWSz1Wo8E7Opgva7S.1W5uq6in1D/BH.krG3gKs93C',
     '이정지', '별명B', 'SUSPENDED',
     '2026-06-05 09:00:00', '2026-07-18 15:00:00', NULL),

    (3, 'withdrawn@example.com',
     '$2a$10$Exc5x/juU54pWSz1Wo8E7Opgva7S.1W5uq6in1D/BH.krG3gKs93C',
     '박탈퇴', '별명C', 'WITHDRAWN',
     '2026-05-01 09:00:00', '2026-07-10 14:00:00', '2026-07-10 14:00:00');

INSERT INTO member_withdrawal (
    member_withdrawal_id, member_id, reason_type, reason_detail,
    withdrawn_at, created_at
) VALUES
    (1, 3, 'LOW_USAGE', '서비스를 자주 사용하지 않아서 탈퇴합니다.',
     '2026-07-10 14:00:00', '2026-07-10 14:00:00');

-- PENDING: 인증번호 발급 직후
INSERT INTO password_reset_verification (
    password_reset_verification_id, member_id,
    verification_code_hash, verification_status, failed_attempt_count,
    verification_code_expires_at,
    reset_token_hash, reset_token_expires_at,
    verified_at, used_at, created_at, updated_at
) VALUES
    (1, 1,
     'sha256:test-verification-code-123456',
     'PENDING', 0,
     '2026-07-21 23:59:59',
     NULL, NULL,
     NULL, NULL,
     '2026-07-21 21:00:00', '2026-07-21 21:00:00'),

    (2, 2,
     'sha256:test-verification-code-expired',
     'EXPIRED', 3,
     '2026-07-18 09:05:00',
     NULL, NULL,
     NULL, NULL,
     '2026-07-18 09:00:00', '2026-07-18 09:10:00');

INSERT INTO refresh_token (
    refresh_token_id, member_id, token_hash,
    expires_at, revoked_at, revoke_reason, created_at
) VALUES
    (1, 1, 'sha256:active-member-device-1',
     '2026-08-04 09:00:00', NULL, NULL, '2026-07-21 09:00:00'),

    (2, 1, 'sha256:active-member-logged-out-device',
     '2026-08-01 12:00:00', '2026-07-20 12:30:00', 'LOGOUT',
     '2026-07-18 12:00:00'),

    (3, 3, 'sha256:withdrawn-member-token',
     '2026-07-24 10:00:00', '2026-07-10 14:00:00', 'MEMBER_WITHDRAWN',
     '2026-07-10 10:00:00');

-- ============================================================
-- 2. 회원 약관 동의
-- ============================================================

INSERT INTO member_term_agreement (
    member_term_agreement_id, member_id, term_version_id,
    is_agreed, agreed_at
) VALUES
    (1, 1, 1, 1, '2026-06-01 09:00:00'),
    (2, 1, 2, 1, '2026-06-01 09:00:00'),
    (3, 1, 3, 1, '2026-06-01 09:00:00'),
    (4, 2, 1, 1, '2026-06-05 09:00:00'),
    (5, 2, 2, 1, '2026-06-05 09:00:00'),
    (6, 2, 3, 0, NULL);

-- ============================================================
-- 3. 회원 포인트·멤버십
-- ============================================================

INSERT INTO point_wallet (
    point_wallet_id, member_id, point_provider_id,
    total_point, updated_at
) VALUES
    (1, 1, 1, 12500, '2026-07-20 18:00:00'),
    (2, 1, 2,  8300, '2026-07-20 18:00:00'),
    (3, 1, 3,  2500, '2026-07-20 18:00:00'),
    (4, 2, 2,  1200, '2026-07-18 10:00:00');

INSERT INTO point_history (
    point_history_id, member_id, point_wallet_id,
    expense_id, point_type, point_amount, content, occurred_at
) VALUES
    -- expense_id는 소비내역이 92_seed_user_data.sql에서 만들어지므로 여기서는 채우지 않는다.
    -- 거래에 딸린 적립은 그 파일이 함께 만든다.
    (1, 1, 1, NULL, 'SAVE', 10000, '초기 테스트 포인트 적립', '2026-06-01 09:10:00'),
    (2, 1, 1, NULL, 'SAVE',   500, '이벤트 포인트 적립', '2026-07-06 18:40:05'),
    (3, 1, 1, NULL, 'SAVE',  3000, '이벤트 포인트 적립', '2026-07-15 09:00:00'),
    (4, 1, 1, NULL, 'USE',   1000, '포인트 사용', '2026-07-18 12:00:00'),

    (5, 1, 2, NULL, 'SAVE',  5500, '초기 테스트 포인트 적립', '2026-06-03 12:10:00'),
    (6, 1, 2, NULL, 'SAVE',  2800, '이벤트 포인트 적립', '2026-07-12 20:00:05'),

    (7, 1, 3, NULL, 'SAVE',  2500, '멤버십 포인트 동기화', '2026-07-01 09:00:00'),
    (8, 2, 4, NULL, 'SAVE',  1200, '초기 테스트 포인트 적립', '2026-06-05 10:10:00');

INSERT INTO membership_register (
    membership_register_id, member_id, point_provider_id,
    register_status, registered_at, canceled_at
) VALUES
    (1, 1, 3, 'REGISTERED', '2026-06-10 10:00:00', NULL),
    (2, 1, 4, 'REGISTERED', '2026-06-11 10:00:00', NULL),
    (3, 2, 3, 'CANCELED',   '2026-06-08 10:00:00', '2026-07-01 10:00:00');

COMMIT;

-- ============================================================
-- 시드 확인용 조회
-- ============================================================

SELECT 'member' AS table_name, COUNT(*) AS row_count FROM member
UNION ALL SELECT 'member_withdrawal', COUNT(*) FROM member_withdrawal
UNION ALL SELECT 'password_reset_verification', COUNT(*) FROM password_reset_verification
UNION ALL SELECT 'refresh_token', COUNT(*) FROM refresh_token
UNION ALL SELECT 'member_term_agreement', COUNT(*) FROM member_term_agreement
UNION ALL SELECT 'point_wallet', COUNT(*) FROM point_wallet
UNION ALL SELECT 'point_history', COUNT(*) FROM point_history
UNION ALL SELECT 'membership_register', COUNT(*) FROM membership_register;
