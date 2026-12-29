package com.wallet.member.demo;

import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

final class GuestDemoScenario {

    private static final String FIT = "신한카드 핏(Fit)";
    private static final String ALL_POINT = "ALL point 카드";
    private static final String ID_ON = "삼성 iD ON 카드";
    private static final String DEEP_ONCE = "신한카드 Deep Once";
    private static final String MY_FIT = "마이핏카드(적립형)";
    private static final String YOU_WISH = "YOU Wish 카드";
    private static final String TAPTAP = "삼성카드 taptap O";
    private static final int[] MONTHLY_SCALE = {100, 120, 65, 130, 60};

    static final List<String> CARDS = List.of(FIT, ALL_POINT, ID_ON, DEEP_ONCE, MY_FIT, YOU_WISH, TAPTAP);
    static final List<Selection> SELECTIONS = List.of(
        new Selection(YOU_WISH, "WISH_PICK", "DAILY"),
        new Selection(TAPTAP, "LIFESTYLE", "PACKAGE_2")
    );
    static final List<String> TERMS = List.of("SERVICE_TERMS", "PRIVACY_POLICY", "MARKETING_CONSENT");
    static final Map<String, List<String>> INTEREST_BRANDS = Map.of(
        "CAFE", List.of("스타벅스"),
        "CONVENIENCE_STORE", List.of("GS25", "CU")
    );
    static final String CJ_ONE = "CJ ONE";
    static final String HAPPY_POINT = "해피포인트";
    private static final String KB_POINT = "KB 포인트리";
    private static final String SHINHAN_POINT = "마이신한포인트";
    static final List<String> POINT_PROVIDERS = List.of(KB_POINT, SHINHAN_POINT, CJ_ONE);
    static final List<String> MEMBERSHIPS = List.of(CJ_ONE, HAPPY_POINT);
    static final List<String> PROVIDERS = List.of(KB_POINT, SHINHAN_POINT, CJ_ONE, HAPPY_POINT);
    static final List<PointEntry> POINT_HISTORY = List.of(
        new PointEntry(KB_POINT, 10_000, "초기 테스트 포인트 적립", 2, 1, 9, 10, 0),
        new PointEntry(KB_POINT, 500, "이벤트 포인트 적립", 1, 6, 18, 40, 5),
        new PointEntry(KB_POINT, 3_000, "이벤트 포인트 적립", 1, 15, 9, 0, 0),
        new PointEntry(KB_POINT, -1_000, "포인트 사용", 1, 18, 12, 0, 0),
        new PointEntry(SHINHAN_POINT, 5_500, "초기 테스트 포인트 적립", 2, 3, 12, 10, 0),
        new PointEntry(SHINHAN_POINT, 2_800, "이벤트 포인트 적립", 1, 12, 20, 0, 5),
        new PointEntry(CJ_ONE, 2_500, "멤버십 포인트 동기화", 1, 1, 9, 0, 0)
    );

    // UserSeedScenario의 회원 1 패턴을 결제 시각순으로 둔다. 첫 거래만 매월 1일 자정으로 옮긴다.
    static final List<Purchase> PURCHASES = List.of(
        new Purchase(DEEP_ONCE, null, "PUBLIC_TRANSPORT", 58_000, 1, 0),
        new Purchase(FIT, "GS25", "CONVENIENCE_STORE", 7_500, 3, 8),
        new Purchase(FIT, "STARBUCKS", "CAFE", 5_600, 5, 9),
        new Purchase(ID_ON, "BAEMIN", "DELIVERY", 38_000, 5, 19),
        new Purchase(FIT, null, "RESTAURANT", 38_000, 6, 19),
        new Purchase(ALL_POINT, "EMART", "LARGE_MART", 108_000, 7, 16),
        new Purchase(FIT, "CU", "CONVENIENCE_STORE", 6_200, 7, 21),
        new Purchase(ID_ON, "NETFLIX", "SUBSCRIPTION_STREAMING", 17_000, 8, 4, "AUTO_TRANSFER"),
        new Purchase(FIT, null, "TAXI", 12_000, 9, 23),
        new Purchase(ID_ON, "STARBUCKS", "CAFE", 7_000, 10, 9),
        new Purchase(FIT, "GS25", "CONVENIENCE_STORE", 8_900, 11, 12),
        new Purchase(MY_FIT, null, "FUEL", 65_000, 12, 17),
        new Purchase(FIT, "COUPANG", "ONLINE_SHOPPING", 46_000, 13, 15),
        new Purchase(ID_ON, "CGV", "MOVIE", 15_000, 14, 18),
        new Purchase(ALL_POINT, null, "RESTAURANT", 28_000, 14, 19),
        new Purchase(FIT, null, "SPORTS_LEISURE", 88_000, 15, 16),
        new Purchase(FIT, "SEVEN_ELEVEN", "CONVENIENCE_STORE", 5_400, 16, 19),
        new Purchase(FIT, null, "SUPERMARKET", 95_000, 17, 11),
        new Purchase(ID_ON, "EMART", "LARGE_MART", 124_000, 17, 15),
        new Purchase(ALL_POINT, "GMARKET", "ONLINE_SHOPPING", 33_000, 18, 21),
        new Purchase(FIT, "STARBUCKS", "CAFE", 6_100, 19, 14),
        new Purchase(FIT, null, "RESTAURANT", 24_500, 20, 20),
        new Purchase(ALL_POINT, "COUPANG", "ONLINE_SHOPPING", 55_000, 20, 21),
        new Purchase(YOU_WISH, null, "HOSPITAL", 42_000, 21, 10),
        new Purchase(FIT, "GS25", "CONVENIENCE_STORE", 9_100, 22, 8),
        new Purchase(ID_ON, null, "RESTAURANT", 62_000, 22, 20),
        new Purchase(FIT, null, "SUPERMARKET", 90_000, 23, 19),
        new Purchase(ALL_POINT, null, "RESTAURANT", 46_000, 24, 19),
        new Purchase(FIT, null, "TAXI", 9_800, 24, 22),
        new Purchase(FIT, "SKT", "TELECOM", 55_000, 25, 4, "AUTO_TRANSFER"),
        new Purchase(FIT, "CU", "CONVENIENCE_STORE", 6_800, 26, 20)
    );

    private GuestDemoScenario() {
    }

    static List<YearMonth> months(YearMonth current) {
        return List.of(current.minusMonths(4), current.minusMonths(3), current.minusMonths(2),
            current.minusMonths(1), current);
    }

    record Selection(String card, String group, String option) {
    }

    record Purchase(String card, String merchant, String category, long amount, int day, int hour,
                    String paymentType) {
        Purchase(String card, String merchant, String category, long amount, int day, int hour) {
            this(card, merchant, category, amount, day, hour, "CARD");
        }

        long amountInMonth(int monthIndex) {
            if ("AUTO_TRANSFER".equals(paymentType)) {
                return amount;
            }
            return Math.round(amount * MONTHLY_SCALE[monthIndex] / 10_000.0) * 100;
        }

        LocalDateTime paidAt(YearMonth month) {
            return month.atDay(day).atTime(hour, 0);
        }
    }

    record PointEntry(String provider, long amount, String content, int monthsAgo, int day,
                      int hour, int minute, int second) {
        LocalDateTime occurredAt(YearMonth current) {
            return current.minusMonths(monthsAgo).atDay(day).atTime(hour, minute, second);
        }
    }
}
