-- ============================================================
-- 90_seed_reference_data.sql — 약관·카테고리·포인트 기준 데이터
-- 대상 스키마: Flyway V1__init_schema.sql (MySQL 8.0)
-- Flyway V1 이후, data.sql 또는 91_seed_card_benefit.sql 전에 적재한다.
-- ============================================================

SET NAMES utf8mb4;

START TRANSACTION;

-- ============================================================
-- 1. 서비스 약관
-- ============================================================

INSERT INTO term (
    term_id, term_code, term_name, is_required, term_status
) VALUES
    (1, 'SERVICE_TERMS', '서비스 이용약관', 1, 'ACTIVE'),
    (2, 'PRIVACY_POLICY', '개인정보 수집 및 이용 동의', 1, 'ACTIVE'),
    (3, 'MARKETING_CONSENT', '마케팅 정보 수신 동의', 0, 'ACTIVE'),
    (4, 'LOCATION_TERMS', '위치정보 이용약관', 0, 'INACTIVE');

INSERT INTO term_version (
    term_version_id, term_id, version, content,
    effective_started_at, effective_ended_at
) VALUES
    (1, 1, '2026-06-01',
     '제1조 목적: 본 약관은 카드 혜택 최적화 전자지갑 서비스 이용 조건을 규정합니다.',
     '2026-06-01 00:00:00', NULL),

    (2, 2, '2026-06-01',
     '수집 항목: 이메일, 이름, 보유 카드 및 서비스 이용 기록. 수집 목적: 회원 관리와 혜택 분석.',
     '2026-06-01 00:00:00', NULL),

    (3, 3, '2026-06-01',
     '혜택과 이벤트 정보 수신에 동의합니다. 선택 동의이며 동의하지 않아도 서비스 이용이 가능합니다.',
     '2026-06-01 00:00:00', NULL),

    (4, 4, '2026-05-01',
     '위치 기반 서비스 제공을 위한 약관입니다.',
     '2026-05-01 00:00:00', '2026-06-30 23:59:59');

-- ============================================================
-- 2. 카테고리 표준
-- ============================================================

-- 대분류
INSERT INTO category (
    category_id, category_code, category_name,
    parent_category_id, display_order
) VALUES
    (1, 'DINING', '외식', NULL, 1),
    (2, 'SHOPPING', '쇼핑', NULL, 2),
    (3, 'TRANSPORT', '교통', NULL, 3),
    (4, 'LIVING', '생활', NULL, 4),
    (5, 'CULTURE_LEISURE', '문화여가', NULL, 5),
    (6, 'MEDICAL', '의료', NULL, 6),
    (7, 'EDUCATION', '교육', NULL, 7);

-- 외식
INSERT INTO category VALUES
    (101, 'RESTAURANT', '음식점', 1, 1),
    (102, 'CAFE', '카페', 1, 2),
    (103, 'DELIVERY', '배달앱', 1, 3),
    (104, 'FAST_FOOD', '패스트푸드', 1, 4),
    -- 카페(102)에 넣으면 커피 혜택과 대상이 겹쳐 어느 쪽이 적용되는지 갈린다.
    (105, 'BAKERY_DESSERT', '제과아이스크림', 1, 5);

-- 쇼핑
INSERT INTO category VALUES
    (201, 'CONVENIENCE_STORE', '편의점', 2, 1),
    (202, 'LARGE_MART', '대형마트', 2, 2),
    (203, 'DEPARTMENT_STORE', '백화점', 2, 3),
    (204, 'ONLINE_SHOPPING', '온라인쇼핑', 2, 4),
    (205, 'BEAUTY', '뷰티', 2, 5),
    (206, 'BOOKSTORE', '서점', 2, 6),
    (207, 'SUPERMARKET', '슈퍼마켓', 2, 7);

-- 교통
INSERT INTO category VALUES
    (301, 'PUBLIC_TRANSPORT', '대중교통', 3, 1),
    (302, 'TAXI', '택시', 3, 2),
    (303, 'FUEL', '주유', 3, 3),
    (304, 'PARKING_MAINTENANCE', '주차정비', 3, 4),
    (305, 'RAILWAY', '철도', 3, 5),
    (306, 'EXPRESS_BUS', '고속시외버스', 3, 6),
    -- 주차정비(304)는 주차장과 정비소를 함께 묶는다. 약관이 "주차장 업종"만 대상으로
    -- 삼는 카드가 여럿이라, 그 카드에 304를 쓰면 정비 결제까지 혜택을 받는다.
    (307, 'PARKING', '주차장', 3, 7),
    (308, 'EV_CHARGING', '전기차충전', 3, 8);

-- 생활
INSERT INTO category VALUES
    (401, 'TELECOM', '이동통신', 4, 1),
    (402, 'UTILITY', '공과금', 4, 2),
    (403, 'APARTMENT_FEE', '아파트관리비', 4, 3),
    (404, 'INSURANCE', '보험료', 4, 4),
    (405, 'LIFE_SERVICE', '세탁생활서비스', 4, 5),
    (406, 'RENT', '임대료', 4, 6),
    (407, 'PERSONAL_CARE', '개인관리서비스', 4, 7);

-- 문화여가
INSERT INTO category VALUES
    (501, 'MOVIE', '영화', 5, 1),
    (502, 'SUBSCRIPTION_STREAMING', '구독스트리밍', 5, 2),
    (503, 'SPORTS_LEISURE', '스포츠레저', 5, 3),
    (504, 'GOLF', '골프', 5, 4),
    -- 노래방·PC방을 스포츠레저에 넣으면 헬스장·볼링장까지 대상이 된다.
    -- 청소년·대학생 카드가 이 둘만 묶어 혜택을 주는 경우가 있어 따로 둔다.
    (505, 'AMUSEMENT_VENUE', '노래방PC방', 5, 5),
    -- 호텔·리조트·펜션. 여행 관련 브랜드를 대분류(CULTURE_LEISURE)에 두고 있었는데,
    -- 숙박만 대상으로 삼는 혜택이 여럿이라 대분류를 쓰면 범위가 넓어진다.
    (506, 'LODGING', '숙박', 5, 6);

-- 의료
INSERT INTO category VALUES
    (601, 'HOSPITAL', '병원', 6, 1),
    (602, 'PHARMACY', '약국', 6, 2),
    (603, 'ANIMAL_HOSPITAL', '동물병원', 6, 3);

-- 교육
INSERT INTO category VALUES
    (701, 'ACADEMY', '학원', 7, 1),
    (702, 'TUITION', '학교납입금', 7, 2),
    -- 방문학습지는 학원도 학교납입금도 아니다. 생활요금 묶음 혜택에서 통신·보험료와
    -- 나란히 열거되는 항목이라 둘 중 하나로 뭉개면 대상이 어긋난다.
    (703, 'LEARNING_SERVICE', '학습지', 7, 3);

-- ============================================================
-- 3. 포인트 제공사·사용처
-- ============================================================

INSERT INTO point_provider (
    point_provider_id, point_provider_name, point_provider_type,
    logo_image_url, use_yn, default_recommend_yn,
    recommend_priority, recommend_message
) VALUES
    (1, 'KB 포인트리', 'FINANCIAL_POINT',
     NULL,
     'Y', 'Y', 1, 'KB 포인트리를 결제에 활용할 수 있습니다.'),

    (2, '마이신한포인트', 'FINANCIAL_POINT',
     NULL,
     'Y', 'Y', 2, '마이신한포인트 사용 가능 여부를 확인하세요.'),

    (3, 'CJ ONE', 'MEMBERSHIP', NULL, 'Y', 'Y', 3, 'CJ 계열 제휴 멤버십'),
    (4, '해피포인트', 'MEMBERSHIP', NULL, 'Y', 'Y', 1, 'SPC 계열 제휴 멤버십'),
    (5, 'L.POINT', 'MEMBERSHIP', NULL, 'Y', 'Y', 2, '롯데 계열 제휴 멤버십'),
    (6, '신세계포인트', 'MEMBERSHIP', NULL, 'Y', 'N', NULL, '신세계 계열 제휴 멤버십'),
    (7, 'H.Point', 'MEMBERSHIP', NULL, 'Y', 'N', NULL, '현대백화점 그룹 제휴 멤버십'),
    (8, 'OK캐쉬백', 'MEMBERSHIP', NULL, 'Y', 'N', NULL, '포인트 적립·사용 멤버십'),
    (9, 'GS ALL 멤버십', 'MEMBERSHIP', NULL, 'Y', 'N', NULL, 'GS 계열 통합 멤버십'),
    (10, 'E.POINT', 'MEMBERSHIP', NULL, 'Y', 'N', NULL, '이랜드 계열 제휴 멤버십'),
    (11, 'NH멤버스', 'MEMBERSHIP', NULL, 'Y', 'N', NULL, '농협 포인트 멤버십'),
    (12, '뷰티포인트', 'MEMBERSHIP', NULL, 'Y', 'N', NULL, '아모레퍼시픽 뷰티 멤버십'),
    (13, 'T 멤버십', 'MEMBERSHIP', NULL, 'Y', 'N', NULL, 'SKT 통신사 멤버십'),
    (14, 'KT 멤버십', 'MEMBERSHIP', NULL, 'Y', 'N', NULL, 'KT 통신사 멤버십'),
    (15, 'U+ 멤버십', 'MEMBERSHIP', NULL, 'Y', 'N', NULL, 'LG U+ 통신사 멤버십'),
    (16, '네이버플러스 멤버십', 'MEMBERSHIP', NULL, 'Y', 'N', NULL, '네이버 구독형 멤버십'),
    (17, 'PAYCO 포인트', 'MEMBERSHIP', NULL, 'Y', 'N', NULL, 'PAYCO 포인트 멤버십'),
    (18, '삼성패션 멤버십', 'MEMBERSHIP', NULL, 'Y', 'N', NULL, '삼성물산 패션 멤버십'),
    (19, 'LF Members', 'MEMBERSHIP', NULL, 'Y', 'N', NULL, 'LF 패션 멤버십'),
    (20, '한섬 THE 클럽', 'MEMBERSHIP', NULL, 'Y', 'N', NULL, '한섬 패션 멤버십'),
    (21, '블루멤버스', 'MEMBERSHIP', NULL, 'Y', 'N', NULL, '현대자동차 멤버십'),
    (22, '기아멤버스', 'MEMBERSHIP', NULL, 'Y', 'N', NULL, '기아자동차 멤버십');

INSERT INTO point_usage_place (
    point_usage_place_id, point_provider_id, place_name,
    category_id, use_yn, description
) VALUES
    (1, 1, 'KB Pay 제휴 가맹점', 204, 'Y', 'KB Pay 결제 시 포인트리 사용 가능'),
    (2, 2, '신한 SOL페이 제휴 가맹점', 204, 'Y', '신한 SOL페이에서 포인트 사용 가능'),
    (3, 3, '올리브영', 205, 'Y', 'CJ ONE 포인트 적립 및 사용 가능'),
    (4, 3, 'CGV', 501, 'Y', 'CJ ONE 포인트 사용 가능'),
    (5, 4, '파리바게뜨', 104, 'Y', '해피포인트 적립 및 사용 가능');

COMMIT;

-- ============================================================
-- 시드 확인용 조회
-- ============================================================

SELECT 'term' AS table_name, COUNT(*) AS row_count FROM term
UNION ALL SELECT 'term_version', COUNT(*) FROM term_version
UNION ALL SELECT 'category', COUNT(*) FROM category
UNION ALL SELECT 'point_provider', COUNT(*) FROM point_provider
UNION ALL SELECT 'point_usage_place', COUNT(*) FROM point_usage_place;
