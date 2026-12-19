# URL shortener service

Spring Boot 4 (Java 21) service that creates short links, redirects them and records click
analytics. It is also the codebase the orchestrator works on in the demo scenarios.

## Run

```bash
mvn spring-boot:run -Dspring-boot.run.profiles=local   # http://localhost:8080, H2 file database in ./data
SHORTENER_ADMIN_KEY=<16+ chars> SHORTENER_VISITOR_SALT=<random> SHORTENER_BASE_URL=https://sho.rt mvn spring-boot:run
```

Outside the `local` and `test` profiles the service refuses to start while the admin key or
the visitor salt is a placeholder (`InsecureDefaultsCheck`).

## API

| Method | Path | Purpose | Success | Errors (`code`) |
|---|---|---|---|---|
| POST | `/api/v1/links` | Create a link (`url`, optional `alias`, `expiresAt`) | 201 + `Location` | 400 `invalid_url`, `invalid_request`; 409 `alias_conflict`; 429 `rate_limited` |
| GET | `/api/v1/links/{code}` | Link details and status | 200 | 404 `not_found` |
| DELETE | `/api/v1/links/{code}` | Deactivate (needs `X-Admin-Key`) | 204 | 401 `unauthorized`; 404 `not_found` |
| GET | `/api/v1/links/{code}/stats?days=30` | Click analytics (needs `X-Admin-Key`) | 200 | 401, 404 |
| GET | `/{code}` | Redirect | 302 | 404 `not_found`; 410 `gone` (expired or deactivated) |

Errors are RFC 7807 problem documents with a stable `code` property.

## Configuration

| Property | Env | Default |
|---|---|---|
| `shortener.base-url` | `SHORTENER_BASE_URL` | `http://localhost:8080` |
| `shortener.admin-api-key` | `SHORTENER_ADMIN_KEY` | `change-me-admin-key` (placeholder; startup fails outside `local`) |
| `shortener.clicks.visitor-salt` | `SHORTENER_VISITOR_SALT` | `change-me-visitor-salt` (placeholder; startup fails outside `local`) |
| `shortener.rate-limit.capacity` / `refill-per-minute` | | 20 / 20 per client IP |
| `shortener.block-private-hosts` | | `true` |

## Design notes

- Redirects read through a Caffeine cache (`LinkResolver`). Any write that changes what a
  code resolves to must evict that code.
- Clicks are queued in memory and written in batches, so a redirect never waits on an insert.
  If the queue is full the click is dropped and counted (`shortener.clicks.dropped`).
- Schema changes go through Flyway migrations in `src/main/resources/db/migration`.
