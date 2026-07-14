package com.stockChecker.live_stock_checker.websocket;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Previously handled binary Protobuf messages from the Upstox WebSocket feed.
 * Now that we use Yahoo Finance polling (see UpstoxWebSocketClient),
 * data is fetched and broadcast directly by the polling service.
 *
 * This class is retained to avoid breaking any Spring context that may reference it,
 * but it no longer does any active work.
 */
@Component
@Slf4j
public class MarketDataHandler {

    // No-op: data flow now goes through UpstoxWebSocketClient.fetchAndBroadcast()
    // → BroadcastHandler.broadcastTick()

}
