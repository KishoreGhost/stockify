package com.stockChecker.live_stock_checker.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stockChecker.live_stock_checker.exceptions.UpstoxFeedException;
import com.stockChecker.live_stock_checker.payload.ChartsPayload.CandleDataDTO;
import com.stockChecker.live_stock_checker.payload.MarketStatusResponse;
import com.stockChecker.live_stock_checker.websocket.UpstoxWebSocketClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
@Slf4j
public class ChartServiceImpl implements ChartService {

    private final MarketStatusService marketStatusService;
    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    /* ─── Yahoo Finance interval/range mapping ─────────────────────────────── */
    // range: how far back to go    interval: candle size
    // Yahoo Finance supported intervals: 1m, 2m, 5m, 15m, 30m, 60m, 90m, 1h, 1d, 5d, 1wk, 1mo, 3mo
    // Yahoo Finance supported ranges:    1d, 5d, 1mo, 3mo, 6mo, 1y, 2y, 5y, 10y, ytd, max

    @Override
    public List<CandleDataDTO> getHistoricalData(String instrumentKey, String unit, String interval, String range) {
        String yahooSymbol = UpstoxWebSocketClient.deriveYahooSymbol(instrumentKey);
        String yahooRange    = toYahooRange(range);
        String yahooInterval = toYahooHistoricalInterval(unit, interval);
        log.info("Historical chart — symbol: {}, range: {}, interval: {}", yahooSymbol, yahooRange, yahooInterval);
        return fetchYahooCandles(yahooSymbol, yahooInterval, yahooRange);
    }

    @Override
    public List<CandleDataDTO> getIntradayData(String instrumentKey, String unit, String interval) {
        String yahooSymbol   = UpstoxWebSocketClient.deriveYahooSymbol(instrumentKey);
        String yahooInterval = toYahooIntradayInterval(unit, interval);
        log.info("Intraday chart — symbol: {}, interval: {}", yahooSymbol, yahooInterval);

        List<CandleDataDTO> candles = fetchYahooCandles(yahooSymbol, yahooInterval, "1d");
        if (!candles.isEmpty()) {
            return candles;
        }
        // Fallback: market may be closed — fetch last trading day
        log.info("Intraday data empty, falling back to last trading day.");
        MarketStatusResponse status = marketStatusService.isMarketOpen();
        String lastCloseDate = status.getLastClosingDate();
        // Use 5d range so we always get data even if today has none
        return fetchYahooCandles(yahooSymbol, "5m", "5d");
    }

    /* ─── Core fetch + parse ────────────────────────────────────────────────── */

    private List<CandleDataDTO> fetchYahooCandles(String yahooSymbol, String interval, String range) {
        String url = String.format("/v8/finance/chart/%s?interval=%s&range=%s&includePrePost=false",
                yahooSymbol, interval, range);
        try {
            String response = restClient.get()
                    .uri(url)
                    .retrieve()
                    .body(String.class);
            return parseYahooCandles(response, yahooSymbol);
        } catch (Exception e) {
            log.warn("Yahoo Finance chart request failed for {}: {}", yahooSymbol, e.getMessage());
            throw new UpstoxFeedException("Failed to fetch chart data for: " + yahooSymbol);
        }
    }

    private List<CandleDataDTO> parseYahooCandles(String jsonResponse, String symbol) {
        List<CandleDataDTO> result = new ArrayList<>();
        try {
            JsonNode root = objectMapper.readTree(jsonResponse);
            JsonNode chartResult = root.path("chart").path("result");
            if (chartResult.isMissingNode() || chartResult.isEmpty()) {
                log.warn("No chart result from Yahoo Finance for: {}", symbol);
                return result;
            }

            JsonNode firstResult = chartResult.get(0);
            JsonNode timestamps  = firstResult.path("timestamp");
            JsonNode indicators  = firstResult.path("indicators").path("quote").get(0);

            if (timestamps.isNull() || timestamps.isMissingNode() || indicators == null) {
                return result;
            }

            JsonNode opens   = indicators.path("open");
            JsonNode highs   = indicators.path("high");
            JsonNode lows    = indicators.path("low");
            JsonNode closes  = indicators.path("close");
            JsonNode volumes = indicators.path("volume");

            ZoneId ist = ZoneId.of("Asia/Kolkata");
            for (int i = 0; i < timestamps.size(); i++) {
                // Skip candles with null OHLC values (market was closed for that interval)
                if (closes.get(i).isNull()) continue;

                long epochSec = timestamps.get(i).asLong();
                ZonedDateTime dt = Instant.ofEpochSecond(epochSec).atZone(ist);

                result.add(CandleDataDTO.builder()
                        .date(dt.toString())
                        .open(safeDecimal(opens, i))
                        .high(safeDecimal(highs, i))
                        .low(safeDecimal(lows, i))
                        .close(safeDecimal(closes, i))
                        .volume(volumes.get(i).isNull() ? 0L : volumes.get(i).asLong())
                        .build());
            }
        } catch (JsonProcessingException e) {
            throw new UpstoxFeedException("Failed to parse Yahoo Finance chart response for: " + symbol);
        }
        return result;
    }

    private BigDecimal safeDecimal(JsonNode arr, int i) {
        JsonNode node = arr.get(i);
        if (node == null || node.isNull()) return BigDecimal.ZERO;
        return BigDecimal.valueOf(node.asDouble());
    }

    /* ─── Interval/Range mapping helpers ───────────────────────────────────── */

    /**
     * Maps the Upstox "range" parameter to Yahoo Finance "range".
     * Upstox ranges: 1W, 1M, 3M, 6M, 1Y, 3Y, 5Y, 10Y
     */
    private String toYahooRange(String range) {
        return switch (range) {
            case "1W"  -> "5d";
            case "1M"  -> "1mo";
            case "3M"  -> "3mo";
            case "6M"  -> "6mo";
            case "1Y"  -> "1y";
            case "3Y"  -> "5y";
            case "5Y"  -> "5y";
            case "10Y" -> "10y";
            default    -> "1mo";
        };
    }

    /**
     * Maps Upstox unit/interval to Yahoo Finance interval for historical data.
     * Upstox units: "day", "week", "month"
     */
    private String toYahooHistoricalInterval(String unit, String interval) {
        return switch (unit.toLowerCase()) {
            case "day"   -> "1d";
            case "week"  -> "1wk";
            case "month" -> "1mo";
            default      -> "1d";
        };
    }

    /**
     * Maps Upstox unit/interval to Yahoo Finance interval for intraday data.
     * Upstox intraday units: "minute" with intervals 1, 5, 15, 30, 60
     */
    private String toYahooIntradayInterval(String unit, String interval) {
        if ("minute".equalsIgnoreCase(unit)) {
            return switch (interval) {
                case "1"  -> "1m";
                case "5"  -> "5m";
                case "15" -> "15m";
                case "30" -> "30m";
                case "60" -> "60m";
                default   -> "5m";
            };
        }
        return "5m";
    }
}
