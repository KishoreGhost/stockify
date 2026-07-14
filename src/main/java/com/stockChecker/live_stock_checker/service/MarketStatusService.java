package com.stockChecker.live_stock_checker.service;

import com.stockChecker.live_stock_checker.payload.MarketStatusResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.*;
import java.util.Set;

@Service
@Slf4j
public class MarketStatusService {

    /*
     * NSE market hours: Monday–Friday, 09:15 – 15:30 IST
     * No external API required — all logic is pure Java time computation.
     *
     * Hardcoded NSE holidays for FY 2025-26. Update yearly.
     * Source: NSE India official holiday list.
     */

    private static final LocalTime MARKET_OPEN  = LocalTime.of(9, 15);
    private static final LocalTime MARKET_CLOSE = LocalTime.of(15, 30);
    private static final ZoneId    IST           = ZoneId.of("Asia/Kolkata");

    // NSE trading holidays for 2025 and 2026
    private static final Set<String> HOLIDAYS = Set.of(
            // 2025 NSE Holidays
            "2025-01-26", // Republic Day
            "2025-02-19", // Chhatrapati Shivaji Maharaj Jayanti
            "2025-03-14", // Holi
            "2025-03-31", // Id-Ul-Fitr (Ramadan Eid)
            "2025-04-10", // Shri Ram Navami
            "2025-04-14", // Dr. Baba Saheb Ambedkar Jayanti
            "2025-04-18", // Good Friday
            "2025-05-01", // Maharashtra Day
            "2025-08-15", // Independence Day
            "2025-08-27", // Ganesh Chaturthi
            "2025-10-02", // Mahatma Gandhi Jayanti
            "2025-10-02", // Dussehra
            "2025-10-20", // Diwali - Laxmi Pujan
            "2025-10-21", // Diwali - Balipratipada
            "2025-11-05", // Prakash Gurpurb Sri Guru Nanak Dev Ji
            "2025-12-25", // Christmas
            // 2026 NSE Holidays
            "2026-01-26", // Republic Day
            "2026-03-20", // Holi
            "2026-04-03", // Good Friday
            "2026-04-14", // Dr. Baba Saheb Ambedkar Jayanti
            "2026-04-17", // Ram Navami
            "2026-05-01", // Maharashtra Day
            "2026-08-15", // Independence Day
            "2026-09-16", // Ganesh Chaturthi
            "2026-10-02", // Mahatma Gandhi Jayanti / Dussehra
            "2026-11-09", // Diwali
            "2026-11-10", // Diwali - Balipratipada
            "2026-11-24", // Guru Nanak Jayanti
            "2026-12-25"  // Christmas
    );

    public MarketStatusResponse isMarketOpen() {
        ZonedDateTime now         = ZonedDateTime.now(IST);
        DayOfWeek     day         = now.getDayOfWeek();
        LocalTime     currentTime = now.toLocalTime();
        LocalDate     today       = now.toLocalDate();

        boolean open = !isWeekend(day)
                && !isHoliday(today)
                && isWithinMarketHours(currentTime);

        log.debug("Market status check — date: {}, time: {}, open: {}", today, currentTime, open);

        return MarketStatusResponse.builder()
                .isOpen(open)
                .nextOpeningTime(MARKET_OPEN)
                .nextOpeningDay(getNextTradingDate(today, currentTime).getDayOfWeek().toString())
                .nextOpeningDate(getNextTradingDate(today, currentTime).toString())
                .lastClosingTime(MARKET_CLOSE)
                .lastClosingDay(getLastTradingDate(today, currentTime).getDayOfWeek().toString())
                .lastClosingDate(getLastTradingDate(today, currentTime).toString())
                .build();
    }

    private boolean isWeekend(DayOfWeek day) {
        return day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY;
    }

    private boolean isHoliday(LocalDate date) {
        return HOLIDAYS.contains(date.toString());
    }

    private boolean isWithinMarketHours(LocalTime time) {
        return !time.isBefore(MARKET_OPEN) && !time.isAfter(MARKET_CLOSE);
    }

    private LocalDate getLastTradingDate(LocalDate today, LocalTime currentTime) {
        LocalDate target = today;
        // if before market close today, last closing was yesterday
        if (currentTime.isBefore(MARKET_CLOSE)) {
            target = target.minusDays(1);
        }
        while (isWeekend(target.getDayOfWeek()) || isHoliday(target)) {
            target = target.minusDays(1);
        }
        return target;
    }

    private LocalDate getNextTradingDate(LocalDate today, LocalTime currentTime) {
        LocalDate target = today;
        // if after market open today, next opening is tomorrow
        if (!currentTime.isBefore(MARKET_OPEN)) {
            target = target.plusDays(1);
        }
        while (isWeekend(target.getDayOfWeek()) || isHoliday(target)) {
            target = target.plusDays(1);
        }
        return target;
    }
}
