<div align="center">

# stockifyication

A full-stack stock trading platform with live market data, portfolio management, watchlists, and real-time WebSocket feeds — built with **Spring Boot 3.5 (Java 21)** backend and **React 19 + Vite + TypeScript** frontend.

![Java](https://img.shields.io/badge/Java-21-orange?style=for-the-badge&logo=java&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring_Boot-3.5.8-6DB33F?style=for-the-badge&logo=springboot&logoColor=white)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-4169E1?style=for-the-badge&logo=postgresql&logoColor=white)
![Redis](https://img.shields.io/badge/Redis-DC382D?style=for-the-badge&logo=redis&logoColor=white)
![Spring Security](https://img.shields.io/badge/Spring_Security-OAuth2_JWT-6DB33F?style=for-the-badge&logo=springsecurity&logoColor=white)
![WebSockets](https://img.shields.io/badge/WebSockets-Live_Data-010101?style=for-the-badge&logo=socketdotio&logoColor=white)
![Maven](https://img.shields.io/badge/Maven-3.8+-C71A36?style=for-the-badge&logo=apachemaven&logoColor=white)

![React](https://img.shields.io/badge/React-19-61DAFB?style=for-the-badge&logo=react&logoColor=black)
![TypeScript](https://img.shields.io/badge/TypeScript-5.9-3178C6?style=for-the-badge&logo=typescript&logoColor=white)
![Vite](https://img.shields.io/badge/Vite-6.4-646CFF?style=for-the-badge&logo=vite&logoColor=white)
![Tailwind CSS](https://img.shields.io/badge/Tailwind_CSS-3.4-06B6D4?style=for-the-badge&logo=tailwindcss&logoColor=white)
![TanStack Query](https://img.shields.io/badge/TanStack_Query-5.101-FF4154?style=for-the-badge&logo=reactquery&logoColor=white)
![Lightweight Charts](https://img.shields.io/badge/Lightweight_Charts-5.2-00BFFF?style=for-the-badge&logo=tradingview&logoColor=white)

</div>

---

## Project Structure

```
stockifyication/
├── backend/                 # Spring Boot 3.5 REST API + WebSocket server
│   ├── src/main/java/com/stockChecker/live_stock_checker/
│   │   ├── config/          # Rate limiting, Redis, Auth configs
│   │   ├── controller/      # REST endpoints (Auth, Portfolio, Ticker, Chart, Market)
│   │   ├── exceptions/      # Global exception handling
│   │   ├── mapper/          # MapStruct DTO mappings
│   │   ├── model/           # JPA Entities (User, Stock, Portfolio, Watchlist)
│   │   ├── payload/         # Request/Response DTOs
│   │   ├── repository/      # Spring Data JPA repositories
│   │   ├── security/        # JWT, Google OAuth2, WebSecurityConfig
│   │   ├── service/         # Business logic layer
│   │   ├── startup/         # App initialization (StockDataSeeder)
│   │   └── websocket/       # Live Upstox WSS market data + browser broadcast
│   ├── src/main/resources/
│   │   └── application.yaml # Environment config
│   ├── pom.xml              # Maven dependencies
│   └── Dockerfile
│
├── frontend/                # React 19 + Vite + TypeScript SPA
│   ├── src/
│   │   ├── components/
│   │   │   ├── pages/       # Page components (Dashboard, Portfolio, Watchlist, etc.)
│   │   │   └── ui/          # Reusable UI components (Button, Card, Chart, etc.)
│   │   ├── lib/             # API client, WebSocket, utilities
│   │   ├── types/           # TypeScript types
│   │   ├── styles/          # Global styles, Tailwind config
│   │   ├── App.tsx          # App shell, routing, providers
│   │   └── main.tsx         # Entry point
│   ├── index.html
│   ├── package.json
│   ├── tailwind.config.cjs
│   ├── tsconfig.json
│   └── vite.config.ts
│
├── docker-compose.yaml      # Full stack: backend + PostgreSQL + Redis
├── Dockerfile               # Backend container
└── README.md
```

---

## Backend Architecture

### Layered Architecture

```
┌───────────────────────────────────────────────────────────────────┐
│                        CLIENT (Browser)                           │
│                  Cookie: JWT (HttpOnly)                           │
└───────────────────────────────────────────────────────────────────┘
                              │ HTTPS / WSS
                              │
┌───────────────────────────────────────────────────────────────────┐
│                     SECURITY & ROUTING                            │
│     RateLimitFilter → AuthTokenFilter → WebSecurityConfig         │
│     (Bucket4j/Redis)      (JWT)              (OAuth2/CORS)        │
└───────────────────────────────────────────────────────────────────┘
                              │
                              │
┌───────────────────────────────────────────────────────────────────┐
│                    CONTROLLER LAYER                               │
│     Auth │ Stock │ Portfolio │ Ticker │ Index │ Market │ Chart   │
└───────────────────────────────────────────────────────────────────┘
                              │
                              │
┌───────────────────────────────────────────────────────────────────┐
│                     SERVICE LAYER                                 │
│      Core business logic, caching, Upstox API integration         │
└───────────────────────────────────────────────────────────────────┘
                              │                        │
                              │                        │
┌────────────────────────────────────────┐    ┌───────────────────────┐
│          REPOSITORY LAYER              │    │   EXTERNAL APIS       │
│             (Spring Data JPA)          │    │    Upstox API         │
└────────────────────────────────────────┘    └───────────────────────┘
                              │                        │
              ┌─────────────────────────────────┐      │
              │                                 │      │
┌──────────────────────────┐       ┌──────────────────────────┐
│      PostgreSQL          │       │         Redis            │
│   (Persistent Data)      │       │ (Caching/Rate Limiting)  │
└──────────────────────────┘       └──────────────────────────┘
```

### Authentication Flow (Google OAuth2 + JWT)

```
You                             Server                                Google
 │                                │                                      │
 ├── GET /oauth2/authorization ── │                                      │
 │                                ├── Redirects to Google Login ────────
 │                                │                                      │
 │                                ├── Returns Auth Code ────────────────
 │                                │                                      │
 │                                ├── Exchanges Code for User Info      │
 │                                ├── Saves User to Database            │
 │                                ├── Generates JWT Token               │
 ├── Redirect to Dashboard ────── │                                      │
 │    Set-Cookie: jwtCookie       │                                      │
 │                                │                                      │
 ├── GET /api/v2/portfolio ────── │                                      │
 │   (cookie sent automatically)  ├── Validates JWT & Rate Limit        │
 ├── 200 OK ────────────────────── ├── Returns portfolio data           │
```

### Authorization Matrix

| Role | Access |
|------|--------|
| **PUBLIC** (No Login) | Search stocks/indices, live market data (LTPC/Full Feed), chart data, market status, Swagger UI |
| **USER** (Logged In) | All public + create/manage watchlists, buy/sell stocks, view transaction history, export PDF |

---

## Database Schema

```
┌─────────────────┐       ┌─────────────────┐       ┌────────────────────┐
│      users      │       │     stocks      │       │  stock_financials  │
├─────────────────┤       ├─────────────────┤       ├────────────────────┤
│ userId       PK │       │ serialNumber PK │───────── stock_id      FK  │
│ name            │       │ stockSymbol     │       │ (financial data)   │
│ userMailId      │       │ stockName       │       └────────────────────┘
│ authProvider    │       │ exchange        │
└─────────────────┘       │ segment         │       ┌────────────────────┐
          │               │ isin            │       │     company        │
          │               │ upstoxInstrmKey │       └────────────────────┘
          │               └────────────────────────── companyInfo_id PK  │
          │                         │                │ (company details) │
          │                         │                └────────────────────┘
┌─────────────────┐       ┌─────────────────┐
│  portfolio      │       │ portfolio_stock │
├─────────────────┤       ├─────────────────┤
│ id           PK │────────── id         PK │
│ user_id      FK │       │ portfolio_id FK │
│ createdAt       │       │ stock_id     FK │
└─────────────────┘       │ quantity        │
                          │ avgPrice        │
                          └─────────────────┘

┌─────────────────┐       ┌─────────────────┐
│ watchlist_table │       │ watchlist_stock │
├─────────────────┤       ├─────────────────┤
│ id           PK │────────── id         PK │
│ name            │       │ watchlist_id FK │
│ createdAt       │       │ stock_id     FK │
│ user_id      FK │       └─────────────────┘
└─────────────────┘

+ Additional tables: indices, portfolio_transactions, index_stocks
```

---

## API Endpoints

**Base Path:** `/api/v2`

### Auth
| Method | Endpoint | Access | Description |
|---|---|---|---|
| `GET` | `/oauth2/authorization/google` | Public | Trigger Google Login |
| `GET` | `/auth/userInfo` | User | Get current user profile |
| `GET` | `/auth/logout` | User | Log out & clear JWT cookie |

### Stocks & Indices
| Method | Endpoint | Access | Description |
|---|---|---|---|
| `GET` | `/stocks/search?query=...` | Public | Search stocks (paginated) |
| `POST` | `/stocks/details` | Public | Get detailed stock object |
| `GET` | `/stocks/search/screen` | Public | Screen stocks (PE, sector, etc.) |
| `GET` | `/index/search/{instrumentKey}` | Public | Get index by instrument key |
| `GET` | `/index/search?query=...` | Public | Search indices |

### Charts
| Method | Endpoint | Access | Description |
|---|---|---|---|
| `GET` | `/charts/{instrumentKey}/intraday` | Public | Intraday candle data |
| `GET` | `/charts/{instrumentKey}/history` | Public | Historical candle data |

> **Note:** 1D chart tries intraday first, falls back to historical when intraday is empty (e.g., after midnight IST rollover).

### Market
| Method | Endpoint | Access | Description |
|---|---|---|---|
| `GET` | `/market/status` | Public | Market open/closed, last close, next open |

### Portfolio
| Method | Endpoint | Access | Description |
|---|---|---|---|
| `GET` | `/portfolio/` | User | Get user's portfolio |
| `POST` | `/portfolio/buyStock` | User | Buy a stock |
| `POST` | `/portfolio/sellStock` | User | Sell a stock |
| `GET` | `/portfolio/transaction/{stockSymbol}` | User | Transaction history for a stock |
| `GET` | `/portfolio/transactions` | User | All portfolio transactions |
| `GET` | `/portfolio/transactions/export` | User | Export transactions as PDF |

### Watchlist
| Method | Endpoint | Access | Description |
|---|---|---|---|
| `POST` | `/watchlist/create` | User | Create watchlist |
| `GET` | `/watchlist/` | User | List all watchlists |
| `GET` | `/watchlist/{watchlistId}` | User | View watchlist details |
| `DELETE` | `/watchlist/{watchlistId}` | User | Delete watchlist |
| `POST` | `/watchlist/{watchlistId}/stocks` | User | Add stock to watchlist |
| `DELETE` | `/watchlist/{watchlistId}/stocks` | User | Remove stock from watchlist |

### WebSocket Streams

**Endpoint:** `ws://localhost:8080/api/v2/wss/market`

Live market data pushed via WebSocket (replaces REST polling). Clients subscribe to instrument keys.

**Subscribe:**
```json
{
  "guid": "client-guid",
  "method": "sub",
  "data": {
    "mode": "ltpc",
    "instrumentKeys": ["NSE_EQ|INE002A01018"]
  }
}
```
- `mode`: `"ltpc"` (last traded price) or `"fullFeed"` (market depth)
- `instrumentKeys`: Array of instrument keys

**Unsubscribe:** Same shape with `"method": "unsub"` (marquee indices cannot be unsubscribed).

**Live Tick Payload (LtpcDataDTO):**
```json
{
  "instrumentKey": "NSE_EQ|INE002A01018",
  "ltp": 48500.50,
  "ltt": 1709289600000,
  "cp": 48100.00
}
```
- `ltp`: Last Traded Price
- `ltt`: Last Traded Time (Unix ms)
- `cp`: Close Price

> Swagger UI: **[http://localhost:8080/api/v2/swagger-ui/index.html](http://localhost:8080/api/v2/swagger-ui/index.html)**

---

## Frontend Overview

### Tech Stack
- **Framework:** React 19 + TypeScript + Vite 6
- **Styling:** Tailwind CSS 3.4 + shadcn/ui components
- **State & Data:** TanStack Query (React Query) + React Context (Auth, Theme, Ticker)
- **Routing:** React Router v7
- **Charts:** Lightweight Charts (TradingView) + Recharts
- **Forms/Validation:** Native + custom hooks
- **Analytics:** Vercel Analytics + GA4

### Key Pages
| Route | Component | Auth | Description |
|---|---|---|---|
| `/` | `Dashboard` | Public | Market overview, top movers, indices, quick search |
| `/stocks/:symbol` | `StockDetails` | Public | Stock chart, key metrics, fundamentals, financials |
| `/index/:symbol` | `IndexDetail` | Public | Index chart, constituents, sector breakdown |
| `/search` | `StockSearch` | Public | Full-text stock search with filters |
| `/screener` | `StockScreener` | Public | Filter stocks by PE, sector, market cap, etc. |
| `/watchlist` | `Watchlist` | **User** | Create/manage watchlists, live LTPC updates |
| `/portfolio` | `Portfolio` | **User** | Holdings, P&L, buy/sell, transaction history, PDF export |
| `/login` | `Login` | Public | Google OAuth2 login |

### Real-time Features
- **Market Ticker**: Persistent marquee at top of app streaming live LTPC for NIFTY 50, SENSEX, major stocks
- **WebSocket Client**: Auto-reconnecting client (`marketSocket.ts`) subscribing to watchlist/portfolio instruments
- **Live Updates**: Portfolio P&L and watchlist rows update in real-time via `TickerContext`

### Design System
- **Palette**: Warm almond `#faf7f2` / Deep charcoal `#1c1c1c` with `#ff4f00` orange accent
- **Typography**: Inter for UI, system font fallbacks
- **Radius**: 12px (cards/buttons), 6px (inputs), 9999px (pills)
- **Dark Mode**: Full support via `ThemeContext` + Tailwind `dark:` variants
- **Components**: shadcn/ui primitives (Button, Card, Dialog, Tabs, Table, etc.) + custom `StockChart`, `Sparkline`, `ExchangeBadge`

---

## Running Locally

### Prerequisites
- **Java 21**, **Maven 3.8+**
- **Node.js 20+**, **npm/bun**
- **PostgreSQL 15+**, **Redis 7+**

### Backend Setup
```bash
# 1. Start Redis (port 6379)
redis-server

# 2. Create PostgreSQL database
psql -U postgres -c "CREATE DATABASE stoxy_db;"

# 3. Configure environment variables (see below)
# Copy backend/.env.example to backend/.env and fill values

# 4. Build & run
cd backend
mvn clean install
mvn spring-boot:run
```
Backend runs at `http://localhost:8080/api/v2`

### Frontend Setup
```bash
cd frontend

# Install dependencies
npm install   # or bun install

# Configure environment
cp .env.example .env
# Edit .env with VITE_API_BASE_URL=http://localhost:8080/api/v2
# and VITE_WS_URL=ws://localhost:8080/api/v2/wss/market

# Start dev server
npm run dev
```
Frontend runs at `http://localhost:5173`

### Docker (Full Stack)
```bash
docker-compose up -d
```
This starts PostgreSQL, Redis, and the Spring Boot backend. Frontend runs separately in dev mode.

---

## Environment Variables

### Backend (`backend/src/main/resources/application.yaml` / `.env`)
```properties
# Database
database_url=jdbc:postgresql://localhost:5432/stoxy_db
database_username=postgres
database_password=your_password

# Redis
redis_host=localhost
redis_port=6379
redis_username=
redis_password=

# JWT
jwtSecretKey=your_base64_secret
jwtCookieName=stoxy_jwt_cookie

# Google OAuth2
google_auth_clientId=your_google_client_id
google_auth_clientSecret=your_google_client_secret

# Upstox API (Market Data)
upstox_api_key=your_upstox_api_key
upstox_api_secret=your_upstox_api_secret
upstox_redirect_uri=https://your-domain.com/callback
```

### Frontend (`frontend/.env`)
```properties
VITE_API_BASE_URL=http://localhost:8080/api/v2
VITE_WS_URL=ws://localhost:8080/api/v2/wss/market
VITE_GA_MEASUREMENT_ID=G-XXXXXXXXXX  # Optional: Google Analytics
```

---

## Testing

```bash
# Backend tests
cd backend
mvn test

# Frontend tests (if configured)
cd frontend
npm run test
```

---

## Deployment

### Backend (Render / Railway / Fly.io)
- Build: `mvn clean package -DskipTests`
- Run: `java -jar target/*.jar`
- Set all environment variables in platform dashboard
- Ensure PostgreSQL and Redis add-ons are provisioned

### Frontend (Vercel / Netlify)
- Build command: `npm run build`
- Output directory: `dist`
- Set `VITE_API_BASE_URL` and `VITE_WS_URL` to production backend URLs
- Configure rewrites for SPA routing (`/* → /index.html`)

### Docker Production
```bash
docker-compose -f docker-compose.prod.yaml up -d
```

---

## Contributing

1. Fork the repo and clone locally
2. Create a branch: `git checkout -b feature/awesome-feature`
3. Follow the existing code structure and formatting
4. Commit with a clear message: `git commit -m "feat: added live ticker tracking"`
5. Push and open a Pull Request against `main`

Open an issue first if you're unsure about a structural change.

---

## License

MIT License — feel free to use, modify, and distribute.