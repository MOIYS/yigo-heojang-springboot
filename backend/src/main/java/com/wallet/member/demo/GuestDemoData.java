package com.wallet.member.demo;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import javax.sql.DataSource;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.wallet.auth.domain.MemberTermAgreement;
import com.wallet.auth.domain.TermScope;
import com.wallet.auth.dto.TermResponse;
import com.wallet.auth.mapper.TermAgreementMapper;
import com.wallet.auth.mapper.TermsMapper;
import com.wallet.engine.dto.SettlementCommand;
import com.wallet.engine.service.SettlementService;
import com.wallet.payment.dto.PaymentCommand;
import com.wallet.payment.mapper.PaymentMapper;
import com.wallet.personalization.mapper.PersonalizationMapper;

@Repository
class GuestDemoData {

    private final JdbcTemplate jdbc;
    private final SettlementService settlementService;
    private final TermsMapper termsMapper;
    private final TermAgreementMapper termAgreementMapper;
    private final PaymentMapper paymentMapper;
    private final PersonalizationMapper personalizationMapper;

    GuestDemoData(DataSource dataSource, SettlementService settlementService, TermsMapper termsMapper,
                  TermAgreementMapper termAgreementMapper, PaymentMapper paymentMapper,
                  PersonalizationMapper personalizationMapper) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.settlementService = settlementService;
        this.termsMapper = termsMapper;
        this.termAgreementMapper = termAgreementMapper;
        this.paymentMapper = paymentMapper;
        this.personalizationMapper = personalizationMapper;
    }

    LocalDate lockLastRefreshDate() {
        return jdbc.queryForObject("SELECT last_refreshed_on FROM guest_demo_refresh WHERE id = 1 FOR UPDATE",
            LocalDate.class);
    }

    void markRefreshed(LocalDate date) {
        jdbc.update("UPDATE guest_demo_refresh SET last_refreshed_on = ? WHERE id = 1", date);
    }

    Catalog loadCatalog() {
        var cards = lookup("""
            SELECT c.card_name, c.card_id FROM card c
            WHERE EXISTS (SELECT 1 FROM benefit b WHERE b.card_id = c.card_id AND b.is_active = 'Y')
            """, GuestDemoScenario.CARDS);
        var categories = lookup("SELECT category_code, category_id FROM category",
            GuestDemoScenario.PURCHASES.stream().map(GuestDemoScenario.Purchase::category).collect(Collectors.toSet()));
        var merchantCodes = GuestDemoScenario.PURCHASES.stream().map(GuestDemoScenario.Purchase::merchant)
            .filter(Objects::nonNull).collect(Collectors.toSet());
        var merchants = jdbc.query("SELECT merchant_code, merchant_id, merchant_name FROM merchant",
                (rs, row) -> new Merchant(rs.getString(1), rs.getLong(2), rs.getString(3)))
            .stream().filter(merchant -> merchantCodes.contains(merchant.code()))
            .collect(Collectors.toMap(Merchant::code, merchant -> merchant));
        var providers = lookup("SELECT point_provider_name, point_provider_id FROM point_provider WHERE use_yn = 'Y'",
            GuestDemoScenario.PROVIDERS);
        var terms = termsMapper.findActiveTerms(TermScope.SIGNUP).stream()
            .filter(term -> GuestDemoScenario.TERMS.contains(term.termsCode()))
            .collect(Collectors.toMap(TermResponse::termsCode, TermResponse::termsVersionId));
        boolean selectionsAvailable = GuestDemoScenario.SELECTIONS.stream().allMatch(selection ->
            Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM benefit
                    WHERE card_id = ? AND option_group_code = ? AND option_key = ? AND is_active = 'Y')
                """, Boolean.class, cards.get(selection.card()), selection.group(), selection.option())));
        return new Catalog(cards, categories, merchants, providers, terms, selectionsAvailable);
    }

    void populate(long memberId, LocalDateTime now, Catalog catalog) {
        YearMonth current = YearMonth.from(now);
        List<YearMonth> months = GuestDemoScenario.months(current);
        var cardIds = insertCards(memberId, months.getFirst().atDay(1).atStartOfDay(), catalog);

        for (int index = 0; index < months.size(); index++) {
            YearMonth month = months.get(index);
            for (var selection : GuestDemoScenario.SELECTIONS) {
                jdbc.update("""
                    INSERT INTO user_card_benefit_selection
                        (user_card_id, base_year_month, option_group_code, selected_option_key)
                    VALUES (?, ?, ?, ?)
                    """, cardIds.get(selection.card()), month.toString(), selection.group(), selection.option());
            }
            for (var purchase : GuestDemoScenario.PURCHASES) {
                LocalDateTime paidAt = purchase.paidAt(month);
                if (paidAt.isAfter(now)) {
                    break;
                }
                replay(memberId, purchase, cardIds.get(purchase.card()), paidAt, index, catalog);
            }
        }
        insertPoints(memberId, current, catalog);
        for (String provider : GuestDemoScenario.MEMBERSHIPS) {
            jdbc.update("""
                INSERT INTO membership_register (member_id, point_provider_id, register_status, registered_at)
                VALUES (?, ?, 'REGISTERED', ?)
                """, memberId, catalog.providers().get(provider), current.minusMonths(2).atDay(10).atTime(10, 0));
        }
        var agreements = catalog.terms().values().stream()
            .map(versionId -> new MemberTermAgreement(memberId, versionId, true))
            .toList();
        termAgreementMapper.insertMemberTermAgreements(agreements);

        GuestDemoScenario.INTEREST_BRANDS.forEach((categoryCode, brands) -> {
            personalizationMapper.insertPersonalizationCategory(memberId, categoryCode);
            for (int index = 0; index < brands.size(); index++) {
                personalizationMapper.insertPersonalizationBrand(memberId, categoryCode, index + 1, brands.get(index));
            }
        });
    }

    private Map<String, Long> insertCards(long memberId, LocalDateTime registeredAt, Catalog catalog) {
        for (int index = 0; index < GuestDemoScenario.CARDS.size(); index++) {
            String card = GuestDemoScenario.CARDS.get(index);
            jdbc.update("""
                INSERT INTO user_card (member_id, card_id, masked_card_number, is_representative, registered_at)
                VALUES (?, ?, ?, ?, ?)
                """, memberId, catalog.cards().get(card), "****-****-****-%04d".formatted(1001 + index),
                index == 0, registeredAt);
        }
        return lookup("""
            SELECT c.card_name, uc.user_card_id FROM user_card uc
            JOIN card c ON c.card_id = uc.card_id WHERE uc.member_id = ?
            """, GuestDemoScenario.CARDS, memberId);
    }

    private void replay(long memberId, GuestDemoScenario.Purchase purchase, long userCardId,
                        LocalDateTime paidAt, int monthIndex, Catalog catalog) {
        Merchant merchant = purchase.merchant() == null ? null : catalog.merchants().get(purchase.merchant());
        Long merchantId = merchant == null ? null : merchant.id();
        Long categoryId = catalog.categories().get(purchase.category());
        long amount = purchase.amountInMonth(monthIndex);
        var result = settlementService.applyPayment(new SettlementCommand(userCardId,
            catalog.cards().get(purchase.card()), categoryId, merchantId, amount, purchase.paymentType(), false,
            paidAt));
        var expense = new PaymentCommand();
        expense.setUserId(memberId);
        expense.setUserCardId(userCardId);
        expense.setCategoryId(categoryId);
        expense.setMerchantId(merchantId);
        expense.setMerchantName(merchant == null ? null : merchant.name());
        expense.setPaymentAmount(amount);
        expense.setPaymentDate(paidAt);
        expense.setPaymentType(purchase.paymentType());
        expense.setTransactionType("LUMP_SUM");
        expense.setRegion("DOMESTIC");
        expense.setInterestFreeYn("N");
        paymentMapper.insertExpense(expense);
        paymentMapper.updateExpenseSettlement(expense.getExpenseId(), result.appliedBenefitId(), result.discountAmount());
    }

    private void insertPoints(long memberId, YearMonth current, Catalog catalog) {
        for (String provider : GuestDemoScenario.POINT_PROVIDERS) {
            List<GuestDemoScenario.PointEntry> history = GuestDemoScenario.POINT_HISTORY.stream()
                .filter(entry -> entry.provider().equals(provider)).toList();
            long balance = history.stream().mapToLong(GuestDemoScenario.PointEntry::amount).sum();
            LocalDateTime updatedAt = history.getLast().occurredAt(current);
            Long providerId = catalog.providers().get(provider);
            jdbc.update("INSERT INTO point_wallet (member_id, point_provider_id, total_point, updated_at) VALUES (?, ?, ?, ?)",
                memberId, providerId, balance, updatedAt);
            for (var entry : history) {
                jdbc.update("""
                    INSERT INTO point_history (member_id, point_wallet_id, point_type, point_amount, content, occurred_at)
                    SELECT member_id, point_wallet_id, ?, ?, ?, ? FROM point_wallet
                    WHERE member_id = ? AND point_provider_id = ?
                    """, entry.amount() < 0 ? "USE" : "SAVE", Math.abs(entry.amount()), entry.content(),
                    entry.occurredAt(current), memberId, providerId);
            }
        }
    }

    private Map<String, Long> lookup(String sql, Collection<String> codes, Object... args) {
        return jdbc.query(sql, (rs, row) -> Map.entry(rs.getString(1), rs.getLong(2)), args)
            .stream().filter(entry -> codes.contains(entry.getKey()))
            .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    record Merchant(String code, long id, String name) {
    }

    record Catalog(Map<String, Long> cards, Map<String, Long> categories, Map<String, Merchant> merchants,
                   Map<String, Long> providers, Map<String, Long> terms, boolean selectionsAvailable) {
        List<String> missingTypes() {
            List<String> missing = new ArrayList<>();
            if (!cards.keySet().containsAll(GuestDemoScenario.CARDS)) {
                missing.add("카드");
            }
            if (GuestDemoScenario.PURCHASES.stream().anyMatch(purchase -> !categories.containsKey(purchase.category()))) {
                missing.add("카테고리");
            }
            if (GuestDemoScenario.PURCHASES.stream().anyMatch(purchase ->
                purchase.merchant() != null && !merchants.containsKey(purchase.merchant()))) {
                missing.add("가맹점");
            }
            if (!selectionsAvailable) {
                missing.add("선택 혜택");
            }
            if (!providers.keySet().containsAll(GuestDemoScenario.PROVIDERS)) {
                missing.add("포인트 제공처");
            }
            if (!terms.keySet().containsAll(GuestDemoScenario.TERMS)) {
                missing.add("약관");
            }
            return missing;
        }
    }
}
