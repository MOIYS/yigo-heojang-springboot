package com.wallet.member.demo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "demo.guest", name = "enabled", havingValue = "true")
class GuestDemoScheduler {

    private static final Logger log = LoggerFactory.getLogger(GuestDemoScheduler.class);
    private final GuestDemoRefreshService refreshService;

    GuestDemoScheduler(GuestDemoRefreshService refreshService) {
        this.refreshService = refreshService;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Scheduled(cron = "0 0 0 * * *", zone = GuestDemoRefreshService.SEOUL)
    public void refresh() {
        try {
            refreshService.refreshIfDue();
        } catch (RuntimeException e) {
            log.error("게스트 데모 데이터 갱신에 실패했습니다.", e);
        }
    }
}
