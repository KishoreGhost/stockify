package com.stockChecker.live_stock_checker.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stockChecker.live_stock_checker.exceptions.UpstoxFeedException;
import com.stockChecker.live_stock_checker.payload.WebsocketPayload.FullFeedDataDTO;
import com.stockChecker.live_stock_checker.payload.WebsocketPayload.LtpcDataDTO;
import com.stockChecker.live_stock_checker.payload.WebsocketPayload.QuoteDTO;
import com.stockChecker.live_stock_checker.websocket.UpstoxWebSocketClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class TickerServiceImpl implements TickerService {

    private final RestClient restClient;
    private final RedisTemplate<String, Object> redisTemplate;
    private final UpstoxWebSocketClient upstoxWebSocketClient;
    private final MarketStatusService marketStatusService;
    private final ObjectMapper objectMapper;

    @Override
    public Map<String, LtpcDataDTO> getLiveLtpcData(List<String> instrumentKeyList) {
        Map<String, LtpcDataDTO> responseMap = new HashMap<>();
        List<String> missingKeys = new ArrayList<>();

        List<Object> cachedValues = redisTemplate.opsForValue()
                .multiGet(getRedisSyntaxKeys(instrumentKeyList, "LTPC:"));

        if (cachedValues == null || instrumentKeyList.size() != cachedValues.size()) {
            throw new UpstoxFeedException("Redis multiGet returned unexpected size");
        }

        for (int i = 0; i < instrumentKeyList.size(); i++) {
            if (cachedValues.get(i) == null) {
                missingKeys.add(instrumentKeyList.get(i));
            }
            responseMap.put(instrumentKeyList.get(i), (LtpcDataDTO) cachedValues.get(i));
        }

        log.info("LTPC fetch — requested: {}, cache miss: {}", instrumentKeyList.size(), missingKeys.size());

        if (!missingKeys.isEmpty()) {
            log.info("Cache miss for {} keys. Fetching from Yahoo Finance.", missingKeys.size());
            Map<String, FullFeedDataDTO> dummy = new HashMap<>();
            fetchMarketQuoteData(responseMap, dummy, missingKeys);

            if (marketStatusService.isMarketOpen().getIsOpen()) {
                log.info("Market is open. Starting polling for missing keys.");
                upstoxWebSocketClient.onSubscribe(missingKeys, "sub", "ltpc");
            }
        }
        return responseMap;
    }

    @Override
    public Map<String, FullFeedDataDTO> getLiveFullFeedData(List<String> instrumentKeyList) {
        Map<String, FullFeedDataDTO> responseMap = new HashMap<>();
        List<String> missingKeys = new ArrayList<>();

        List<Object> cachedValues = redisTemplate.opsForValue()
                .multiGet(getRedisSyntaxKeys(instrumentKeyList, "FULL:"));

        if (cachedValues == null || instrumentKeyList.size() != cachedValues.size()) {
            throw new UpstoxFeedException("Redis multiGet returned unexpected size");
        }

        for (int i = 0; i < instrumentKeyList.size(); i++) {
            if (cachedValues.get(i) == null) {
                missingKeys.add(instrumentKeyList.get(i));
            }
            responseMap.put(instrumentKeyList.get(i), (FullFeedDataDTO) cachedValues.get(i));
        }

        log.info("FullFeed fetch — requested: {}, cache miss: {}", instrumentKeyList.size(), missingKeys.size());

        if (!missingKeys.isEmpty()) {
            log.info("Cache miss for {} keys. Fetching from Yahoo Finance.", missingKeys.size());
            Map<String, LtpcDataDTO> dummy = new HashMap<>();
            fetchMarketQuoteData(dummy, responseMap, missingKeys);

            if (marketStatusService.isMarketOpen().getIsOpen()) {
                upstoxWebSocketClient.onSubscribe(missingKeys, "sub", "full");
            }
        }
        return responseMap;
    }

    /**
     * Fetches market quote data from Yahoo Finance for the given instrument keys
     * and populates both the LTPC and FullFeed response maps.
     *
     * Yahoo Finance endpoint used:
     *   GET /v8/finance/chart/{symbol}?interval=1d&range=1d
     */
    public void fetchMarketQuoteData(Map<String, LtpcDataDTO> ltpcResponseMap,
                                     Map<String, FullFeedDataDTO> fullFeedResponseMap,
                                     List<String> missingKeys) {
        for (String instrumentKey : missingKeys) {
            String yahooSymbol = UpstoxWebSocketClient.deriveYahooSymbol(instrumentKey);
            try {
                String response = restClient.get()
                        .uri("/v8/finance/chart/{symbol}?interval=1d&range=1d&includePrePost=false", yahooSymbol)
                        .retrieve()
                        .body(String.class);

                JsonNode root = objectMapper.readTree(response);
                JsonNode result = root.path("chart").path("result");

                if (result.isMissingNode() || result.isEmpty()) {
                    log.warn("No data from Yahoo Finance for: {} ({})", instrumentKey, yahooSymbol);
                    continue;
                }

                JsonNode meta = result.get(0).path("meta");
                double ltp    = meta.path("regularMarketPrice").asDouble(0);
                double close  = meta.path("chartPreviousClose").asDouble(0);
                long   volume = meta.path("regularMarketVolume").asLong(0);
                long   ltt    = Instant.now().getEpochSecond();

                LtpcDataDTO ltpc = LtpcDataDTO.builder()
                        .instrumentKey(instrumentKey)
                        .lastTradedPrice(BigDecimal.valueOf(ltp))
                        .closePrice(BigDecimal.valueOf(close))
                        .lastTradedTime(ltt)
                        .build();

                FullFeedDataDTO full = FullFeedDataDTO.builder()
                        .instrumentKey(instrumentKey)
                        .lastTradedPrice(BigDecimal.valueOf(ltp))
                        .closePrice(BigDecimal.valueOf(close))
                        .lastTradedTime(ltt)
                        .averageTradedPrice(BigDecimal.valueOf(ltp))
                        .volumeTradedToday(volume)
                        .upperCircuit(0.0)
                        .lowerCircuit(0.0)
                        .totalBuyQuantity(0L)
                        .totalSellQuantity(0L)
                        .impliedVolatility(BigDecimal.ZERO)
                        .marketLevel(List.of())
                        .build();

                ltpcResponseMap.put(instrumentKey, ltpc);
                fullFeedResponseMap.put(instrumentKey, full);

                // Cache results
                redisTemplate.opsForValue().set("LTPC:" + instrumentKey, ltpc, Duration.ofHours(2));
                redisTemplate.opsForValue().set("FULL:" + instrumentKey, full, Duration.ofHours(2));

                log.info("Fetched from Yahoo Finance: {} → LTP={}, Vol={}", yahooSymbol, ltp, volume);

            } catch (Exception e) {
                log.warn("Failed to fetch Yahoo Finance data for {} ({}): {}",
                        instrumentKey, yahooSymbol, e.getMessage());
            }
        }
    }

    private List<String> getRedisSyntaxKeys(List<String> instrumentKeyList, String prefix) {
        return instrumentKeyList.stream()
                .map(key -> prefix + key)
                .toList();
    }
}
