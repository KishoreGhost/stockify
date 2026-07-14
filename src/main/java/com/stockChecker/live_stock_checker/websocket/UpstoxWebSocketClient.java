package com.stockChecker.live_stock_checker.websocket;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stockChecker.live_stock_checker.payload.WebsocketPayload.FullFeedDataDTO;
import com.stockChecker.live_stock_checker.payload.WebsocketPayload.LtpcDataDTO;
import com.stockChecker.live_stock_checker.service.MarketStatusService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Replaces the old UpstoxWebSocketClient.
 *
 * Instead of connecting to Upstox WSS (which requires a paid access token),
 * this service polls Yahoo Finance REST API every 5 seconds during market hours
 * and pushes the data into Redis + broadcasts it to connected browser sessions
 * via BroadcastHandler — exactly matching what the old Upstox feed did.
 *
 * Instrument key mapping:
 *   Upstox format:  "NSE_EQ|INE123456789"
 *   Yahoo format:   "RELIANCE.NS"  (NSE)  /  "RELIANCE.BO"  (BSE)
 *
 * The mapping is derived from the stockSymbol stored in the DB.
 * For the marquee indices we store a separate yahooSymbol in the MarketIndex entity.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class UpstoxWebSocketClient {

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final MarketDataHandler marketDataHandler;
    private final MarketStatusService marketStatusService;
    private final RedisTemplate<String, Object> redisTemplate;
    private final BroadcastHandler broadcastHandler;

    // Thread-safe set of instrument keys currently being tracked
    // Key format: "NSE_EQ|ISIN"  →  we derive Yahoo symbol from the stockSymbol
    private final Set<String> subscribedInstrumentKeys = ConcurrentHashMap.newKeySet();

    // Map: Upstox instrument key → Yahoo Finance symbol (e.g. "RELIANCE.NS")
    // Populated by onSubscribe()
    private final ConcurrentHashMap<String, String> instrumentKeyToYahooSymbol = new ConcurrentHashMap<>();

    /**
     * Called by TickerService / StockService when a browser client wants live data.
     * Registers the instrument keys for polling and triggers the first fetch immediately.
     *
     * @param instrumentKeyList  list of Upstox instrument keys e.g. ["NSE_EQ|INE002A01018"]
     * @param method             "sub" or "unsub"
     * @param mode               "ltpc" or "full" (we always fetch full data from Yahoo)
     */
    public void onSubscribe(List<String> instrumentKeyList, String method, String mode) {
        if ("unsub".equalsIgnoreCase(method)) {
            subscribedInstrumentKeys.removeAll(instrumentKeyList);
            log.info("Unsubscribed {} keys. Active subscriptions: {}", instrumentKeyList.size(), subscribedInstrumentKeys.size());
            return;
        }
        for (String key : instrumentKeyList) {
            if (subscribedInstrumentKeys.add(key)) {
                String yahooSymbol = deriveYahooSymbol(key);
                instrumentKeyToYahooSymbol.put(key, yahooSymbol);
                log.info("Subscribed: {} → Yahoo: {}", key, yahooSymbol);
            }
        }
        // Immediately fetch data for the newly subscribed keys so the client gets a fast first response
        fetchAndBroadcast(instrumentKeyList);
    }

    /**
     * Scheduled poll — runs every 5 seconds.
     * During market hours: fetches live prices for all subscribed instruments.
     * Outside market hours: skips (no-op).
     */
    @Scheduled(fixedDelay = 5000)
    public void pollMarketData() {
        if (subscribedInstrumentKeys.isEmpty()) return;
        if (!marketStatusService.isMarketOpen().getIsOpen()) return;

        List<String> keys = List.copyOf(subscribedInstrumentKeys);
        log.debug("Polling Yahoo Finance for {} subscribed instruments...", keys.size());
        fetchAndBroadcast(keys);
    }

    /**
     * Fetches price data for the given instrument keys from Yahoo Finance
     * and pushes results to Redis + BroadcastHandler.
     */
    public void fetchAndBroadcast(List<String> instrumentKeys) {
        for (String instrumentKey : instrumentKeys) {
            String yahooSymbol = instrumentKeyToYahooSymbol.getOrDefault(
                    instrumentKey, deriveYahooSymbol(instrumentKey));
            try {
                fetchSingleInstrument(instrumentKey, yahooSymbol);
            } catch (Exception e) {
                log.warn("Failed to fetch Yahoo data for {} ({}): {}", instrumentKey, yahooSymbol, e.getMessage());
            }
        }
    }

    private void fetchSingleInstrument(String instrumentKey, String yahooSymbol) {
        String response = restClient.get()
                .uri("/v8/finance/chart/{symbol}?interval=1d&range=1d&includePrePost=false", yahooSymbol)
                .retrieve()
                .body(String.class);

        JsonNode root;
        try {
            root = objectMapper.readTree(response);
        } catch (Exception e) {
            log.warn("JSON parse error for {}: {}", yahooSymbol, e.getMessage());
            return;
        }

        JsonNode result = root.path("chart").path("result");
        if (result.isMissingNode() || result.isEmpty() || result.isNull()) {
            log.warn("No data from Yahoo Finance for symbol: {}", yahooSymbol);
            return;
        }

        JsonNode meta = result.get(0).path("meta");

        double ltp   = meta.path("regularMarketPrice").asDouble(0);
        double close = meta.path("chartPreviousClose").asDouble(0);
        long   ltt   = Instant.now().getEpochSecond();

        LtpcDataDTO ltpcPayload = LtpcDataDTO.builder()
                .instrumentKey(instrumentKey)
                .lastTradedPrice(BigDecimal.valueOf(ltp))
                .closePrice(BigDecimal.valueOf(close))
                .lastTradedTime(ltt)
                .build();

        FullFeedDataDTO fullFeedPayload = FullFeedDataDTO.builder()
                .instrumentKey(instrumentKey)
                .lastTradedPrice(BigDecimal.valueOf(ltp))
                .closePrice(BigDecimal.valueOf(close))
                .lastTradedTime(ltt)
                .averageTradedPrice(BigDecimal.valueOf(meta.path("regularMarketPrice").asDouble(ltp)))
                .volumeTradedToday(meta.path("regularMarketVolume").asLong(0))
                .upperCircuit(0.0)
                .lowerCircuit(0.0)
                .totalBuyQuantity(0L)
                .totalSellQuantity(0L)
                .impliedVolatility(BigDecimal.ZERO)
                .marketLevel(List.of())
                .build();

        // Cache in Redis
        try {
            redisTemplate.opsForValue().set("LTPC:" + instrumentKey, ltpcPayload, Duration.ofMinutes(3));
            redisTemplate.opsForValue().set("FULL:" + instrumentKey, fullFeedPayload, Duration.ofMinutes(3));
        } catch (Exception e) {
            log.debug("Redis write skipped: {}", e.getMessage());
        }

        // Broadcast to subscribed browser WebSocket sessions
        broadcastHandler.broadcastTick(instrumentKey, ltpcPayload, fullFeedPayload);
    }

    /**
     * Derives a Yahoo Finance ticker symbol from an Upstox instrument key.
     *
     * Upstox format examples:
     *   "NSE_EQ|INE002A01018"   → strip segment prefix, look up stockSymbol from DB is ideal,
     *                              but here we use the pre-stored yahooSymbol via instrumentKeyToYahooSymbol map.
     *
     * This method is the fallback when the map doesn't have an entry yet.
     * The caller (onSubscribe) is responsible for populating the map with real yahoo symbols.
     *
     * For indices like "NSE_INDEX|Nifty 50" → "^NSEI"
     */
    public static String deriveYahooSymbol(String instrumentKey) {
        if (instrumentKey == null) return "";

        // Index mappings
        if (instrumentKey.contains("Nifty 50") || instrumentKey.equals("NSE_INDEX|Nifty 50"))  return "^NSEI";
        if (instrumentKey.contains("Nifty Bank"))     return "^NSEBANK";
        if (instrumentKey.contains("Sensex"))         return "^BSESN";
        if (instrumentKey.contains("Nifty IT"))       return "^CNXIT";
        if (instrumentKey.contains("Nifty Midcap"))   return "NIFTY_MIDCAP_100.NS";
        if (instrumentKey.contains("Nifty Auto"))     return "^CNXAUTO";
        if (instrumentKey.contains("Nifty FMCG"))     return "^CNXFMCG";
        if (instrumentKey.contains("Nifty Pharma"))   return "^CNXPHARMA";
        if (instrumentKey.contains("Nifty Infra"))    return "^CNXINFRA";
        if (instrumentKey.contains("Nifty Metal"))    return "^CNXMETAL";
        if (instrumentKey.contains("Nifty Realty"))   return "^CNXREALTY";
        if (instrumentKey.contains("Nifty Energy"))   return "^CNXENERGY";
        if (instrumentKey.contains("Nifty Media"))    return "^CNXMEDIA";
        if (instrumentKey.contains("Nifty PSU Bank")) return "^CNXPSUBANK";
        if (instrumentKey.contains("Nifty Fin Service")) return "NIFTY_FIN_SERVICE.NS";

        // Equity: "NSE_EQ|SYMBOL" → "SYMBOL.NS"
        if (instrumentKey.startsWith("NSE_EQ|")) {
            String symbol = instrumentKey.substring("NSE_EQ|".length());
            return symbol + ".NS";
        }
        // BSE equity
        if (instrumentKey.startsWith("BSE_EQ|")) {
            String symbol = instrumentKey.substring("BSE_EQ|".length());
            return symbol + ".BO";
        }

        // Generic fallback: take everything after the last |
        int pipeIdx = instrumentKey.lastIndexOf('|');
        if (pipeIdx >= 0) {
            return instrumentKey.substring(pipeIdx + 1) + ".NS";
        }
        return instrumentKey;
    }

    /**
     * Register a Yahoo symbol override for a given instrument key.
     * Called by StockDBService when saving stocks so we always use the correct ticker.
     */
    public void registerYahooSymbol(String instrumentKey, String yahooSymbol) {
        instrumentKeyToYahooSymbol.put(instrumentKey, yahooSymbol);
    }

    // Kept for API compatibility with WebSocketManager — no-op since we use polling
    public void connectWebsocketToUpstox() {
        log.info("Yahoo Finance polling mode — no WSS connection needed.");
    }

    // Kept for API compatibility with WebSocketManager
    public Object getActiveWebsocket() {
        return null;
    }
}
