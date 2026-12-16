# Inkframe Community Scaling Blueprint (Serving 1,000–50,000+ Members)

When you deploy the Inkframe Community backend onto a real server (VPS, bare metal, or cloud), use this architecture so the Android app stays sub-100ms fast under thousands of concurrent readers.

## 1. Edge / Reverse Proxy (Caddy or Nginx + Cloudflare)
- Terminate TLS 1.3 + HTTP/2 at Caddy or Nginx (or Cloudflare edge).
- Enable **GZIP / Brotli** for `application/json` (Inkframe Android now sends `Accept-Encoding: gzip` and decodes `GZIPInputStream` automatically — cutting mobile JSON payloads by 70–80%).
- Serve `/inkframe/media` and public club avatars with `Cache-Control: public, max-age=86400, immutable` + `ETag` so CDN/client caches offload >95% of media bandwidth.
- Enforce per-IP rate limits at the edge (e.g., `60 req/min` on write endpoints `/publishing`, `/discussion`, `/reactions`; `300 req/min` on read endpoints) and `client_max_body_size 10m` (100m for attachment uploads).

## 2. Application Tier (Stateless Horizontal Scaling)
- **HumHub / PHP-FPM**:
  - Enable **OPcache** (`opcache.validate_timestamps=0`, `opcache.memory_consumption=256`).
  - Store PHP sessions and Yii2 cache in **Redis** (not local disk), allowing 2+ stateless app containers behind a load balancer.
  - Size PHP-FPM `pm = dynamic`, `pm.max_children = 40..80` per 4 GB node.
- **Standalone Java Server (`community/dev-server/InkframeDevServer.java`)**:
  - Already hardened with bounded `ThreadPoolExecutor(16..128, queue=2048)`, socket backlog `1024`, versioned read-response cache, pre-rendered PNG cache, `ETag` / `304 Not Modified`, automatic GZIP, per-IP rate limiting (`INKFRAME_RATE_LIMIT_PER_MIN`), 1 MiB body limit, and `/health` + `/metrics` endpoints.
  - Run behind Caddy/Nginx with `INKFRAME_HOST=127.0.0.1 INKFRAME_PORT=18766`.

## 3. Database Tier (MariaDB / PostgreSQL)
- Apply `community/modules/inkframe/migrations/m261215_000000_scale_indexes.php` via `/app/yii migrate/up --interactive=0`.
- Tune MariaDB for read-heavy social workloads:
  - `innodb_buffer_pool_size = 50%..70% of DB RAM`
  - `innodb_flush_log_at_trx_commit = 2` (or `1` with NVMe)
  - `max_connections = 300`
- Keep attachment binaries on S3-compatible object storage (Cloudflare R2 / Backblaze B2 / MinIO) rather than local container disk.

## 4. Android Client-Side Resilience (Already Built Into Inkframe)
- **Stale-While-Revalidate (`CommunityResponseCache.kt`)**: Community tabs (`Feed`, `For You`, `Clubs`, `People`, `Discover`, `Inbox`) render instantly from local RAM+disk cache (<15ms) while sending `If-None-Match` (`ETag`) + `Accept-Encoding: gzip` in the background (`304 Not Modified` = 0 bytes JSON body!).
- **Downsampled `RGB_565` Disk-Cached Images**: Post gallery images are decoded at `<= 640px` in `RGB_565` on `THREAD_PRIORITY_BACKGROUND` threads, preventing GC pauses and redundant downloads.
- **Idempotent Writes**: Publishing and voting carry stable request IDs / CSRF tokens and automatically invalidate stale read cache entries on mutation.
