package com.stockChecker.live_stock_checker.websocket;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Previously managed Upstox WebSocket reconnection logic.
 * Now that we use Yahoo Finance polling, there is no persistent connection to manage —
 * the scheduler in UpstoxWebSocketClient handles all retries automatically.
 *
 * Kept as a Spring bean to avoid compilation errors in any component that references it.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class WebSocketManager {

    public void handleDisconnect(int statusCode) {
        // No-op: Yahoo Finance polling is stateless — no reconnect needed.
        log.debug("handleDisconnect called (no-op in Yahoo polling mode). Code: {}", statusCode);
    }
}