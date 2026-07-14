package com.stockChecker.live_stock_checker.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stockChecker.live_stock_checker.exceptions.UpstoxFeedException;
import com.stockChecker.live_stock_checker.model.Company;
import com.stockChecker.live_stock_checker.model.Stock;
import com.stockChecker.live_stock_checker.model.StockFinancials;
import com.stockChecker.live_stock_checker.payload.StockPayload.StockSearchDTO;
import com.stockChecker.live_stock_checker.repository.CompanyRepository;
import com.stockChecker.live_stock_checker.repository.StockFinancialsRepository;
import com.stockChecker.live_stock_checker.repository.StockRepository;
import com.stockChecker.live_stock_checker.websocket.UpstoxWebSocketClient;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.List;

/**
 * Handles all Stock database operations.
 *
 * Upstox-specific API calls (company profile, key ratios, instrument search)
 * have been replaced with Yahoo Finance equivalents.
 *
 * Yahoo Finance endpoints used:
 *   - Search:           GET /v1/finance/search?q={symbol}&quotesCount=10&newsCount=0
 *   - Quote summary:    GET /v11/finance/quoteSummary/{symbol}?modules=summaryProfile,defaultKeyStatistics,financialData
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class StockDBService {

    private final StockRepository stockRepository;
    private final CompanyRepository companyRepository;
    private final StockFinancialsRepository stockFinancialsRepository;
    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    @Transactional
    public Stock saveAllStockExchanges(StockSearchDTO stockRequest) {
        // Derive Yahoo symbol from the instrument key provided by the search
        String yahooSymbol = UpstoxWebSocketClient.deriveYahooSymbol(stockRequest.getInstrumentKey());
        log.info("Saving stock — symbol: {}, yahooSymbol: {}", stockRequest.getStockSymbol(), yahooSymbol);

        Company sharedCompany = fetchCompanyProfile(stockRequest, yahooSymbol);
        StockFinancials sharedFinancials = fetchFinancialMetrics(yahooSymbol);

        // For Yahoo Finance, a stock is uniquely identified by its symbol + exchange.
        // We create one entry per exchange (NSE + BSE) if both exist.
        List<StockSearchDTO> variants = buildStockVariants(stockRequest);

        Stock requestedStock = null;
        for (StockSearchDTO variant : variants) {
            if (stockRepository.findByUpstoxInstrumentKey(variant.getInstrumentKey()).isPresent()) {
                if (variant.getInstrumentKey().equals(stockRequest.getInstrumentKey())) {
                    requestedStock = stockRepository.findByUpstoxInstrumentKey(variant.getInstrumentKey()).get();
                }
                continue;
            }

            Stock stock = Stock.builder()
                    .stockName(variant.getStockName())
                    .stockSymbol(variant.getStockSymbol())
                    .exchange(variant.getExchange())
                    .segment("EQ")
                    .isin(variant.getIsin())
                    .upstoxInstrumentKey(variant.getInstrumentKey())
                    .company(sharedCompany)
                    .stockFinancials(sharedFinancials)
                    .build();

            log.info("Saving new stock — symbol: {}, exchange: {}", variant.getStockSymbol(), variant.getExchange());
            Stock saved = stockRepository.save(stock);
            if (variant.getInstrumentKey().equals(stockRequest.getInstrumentKey())) {
                requestedStock = saved;
            }
        }

        if (requestedStock == null) {
            // Fall back: try to find it in DB one more time
            requestedStock = stockRepository.findByUpstoxInstrumentKey(stockRequest.getInstrumentKey())
                    .orElseThrow(() -> new UpstoxFeedException(
                            "Requested stock not found after save — symbol: " + stockRequest.getStockSymbol()));
        }
        return requestedStock;
    }

    /**
     * Builds NSE and BSE variants of a stock for saving.
     * If the request is already NSE or BSE, we create both instrument key variants.
     */
    private List<StockSearchDTO> buildStockVariants(StockSearchDTO stockRequest) {
        List<StockSearchDTO> variants = new ArrayList<>();
        String symbol = stockRequest.getStockSymbol();
        String name   = stockRequest.getStockName();
        String isin   = stockRequest.getIsin();

        // Always include the requested instrument key as-is
        variants.add(stockRequest);

        // Also add the other exchange if not already there
        String requestedKey = stockRequest.getInstrumentKey();
        if (requestedKey.startsWith("NSE_EQ|")) {
            StockSearchDTO bseVariant = StockSearchDTO.builder()
                    .stockSymbol(symbol)
                    .stockName(name)
                    .companyName(stockRequest.getCompanyName())
                    .exchange("BSE")
                    .instrumentKey("BSE_EQ|" + symbol)
                    .isin(isin)
                    .build();
            variants.add(bseVariant);
        } else if (requestedKey.startsWith("BSE_EQ|")) {
            StockSearchDTO nseVariant = StockSearchDTO.builder()
                    .stockSymbol(symbol)
                    .stockName(name)
                    .companyName(stockRequest.getCompanyName())
                    .exchange("NSE")
                    .instrumentKey("NSE_EQ|" + symbol)
                    .isin(isin)
                    .build();
            variants.add(nseVariant);
        }
        return variants;
    }

    /**
     * Fetches company profile from Yahoo Finance quoteSummary API.
     * Falls back to a minimal Company object if the API call fails.
     */
    private Company fetchCompanyProfile(StockSearchDTO stockRequest, String yahooSymbol) {
        log.debug("Fetching company profile from Yahoo Finance — symbol: {}", yahooSymbol);
        try {
            String response = restClient.get()
                    .uri("/v11/finance/quoteSummary/{symbol}?modules=summaryProfile,assetProfile", yahooSymbol)
                    .retrieve()
                    .body(String.class);

            JsonNode root = objectMapper.readTree(response);
            JsonNode profile = root.path("quoteSummary").path("result")
                    .path(0).path("summaryProfile");

            String description = profile.path("longBusinessSummary").asText("");
            String sector      = profile.path("sector").asText("");

            Company company = Company.builder()
                    .companyName(stockRequest.getCompanyName())
                    .description(description.isEmpty() ? "Leading Indian company listed on NSE/BSE." : description)
                    .sector(sector.isEmpty() ? "N/A" : sector)
                    .sectorMarketCap("N/A")
                    .build();

            log.info("Company profile fetched — sector: {}", sector);
            return companyRepository.save(company);

        } catch (Exception e) {
            log.warn("Yahoo Finance company profile fetch failed for {} — using defaults. Error: {}",
                    yahooSymbol, e.getMessage());
            Company fallback = Company.builder()
                    .companyName(stockRequest.getCompanyName())
                    .description("Company information not available.")
                    .sector("N/A")
                    .sectorMarketCap("N/A")
                    .build();
            return companyRepository.save(fallback);
        }
    }

    /**
     * Fetches key financial ratios from Yahoo Finance quoteSummary API.
     * Falls back to empty StockFinancials if the call fails.
     */
    private StockFinancials fetchFinancialMetrics(String yahooSymbol) {
        log.debug("Fetching financial metrics from Yahoo Finance — symbol: {}", yahooSymbol);
        StockFinancials financials = StockFinancials.builder().build();
        try {
            String response = restClient.get()
                    .uri("/v11/finance/quoteSummary/{symbol}?modules=defaultKeyStatistics,summaryDetail,financialData",
                            yahooSymbol)
                    .retrieve()
                    .body(String.class);

            JsonNode root = objectMapper.readTree(response);
            JsonNode stats   = root.path("quoteSummary").path("result").path(0).path("defaultKeyStatistics");
            JsonNode summary = root.path("quoteSummary").path("result").path(0).path("summaryDetail");
            JsonNode fin     = root.path("quoteSummary").path("result").path(0).path("financialData");

            double pe   = summary.path("trailingPE").path("raw").asDouble(0);
            double pb   = stats.path("priceToBook").path("raw").asDouble(0);
            double roe  = fin.path("returnOnEquity").path("raw").asDouble(0);
            double roa  = fin.path("returnOnAssets").path("raw").asDouble(0);

            financials.setPe(pe);
            financials.setSectorPe(0.0);  // Yahoo doesn't provide sector PE in this endpoint
            financials.setPb(pb);
            financials.setSectorPb(0.0);
            financials.setRoe(roe * 100); // Yahoo returns as decimal (0.15 = 15%)
            financials.setSectorRoe(0.0);
            financials.setRoa(roa * 100);
            financials.setSectorRoa(0.0);

            log.info("Financials fetched — PE: {}, PB: {}, ROE: {}%, ROA: {}%",
                    pe, pb, roe * 100, roa * 100);

        } catch (Exception e) {
            log.warn("Yahoo Finance financials fetch failed for {} — using empty defaults. Error: {}",
                    yahooSymbol, e.getMessage());
        }
        return stockFinancialsRepository.save(financials);
    }
}
