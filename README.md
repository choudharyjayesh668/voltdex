# VoltDex

VoltDex is an offline-first native Android application for searching electrical product catalogues and checking reference prices quickly at the retail counter.

It is built with Kotlin, Jetpack Compose, Material 3, Room, SQLite FTS4, and Coil.

## Overview

Electrical wholesalers and retailers in India routinely work across multi-brand price lists containing thousands of SKUs (switches, sockets, wires, MCBs, RCCBs, distribution boards, regulators, plates, LED lights, and accessories). Looking up individual product codes, variants, and prices inside spreadsheets is slow on a phone while attending to customers.

VoltDex provides a fast, read-only local catalogue with full-text search, multi-facet filtering, saved favourites, shareable product details, and lightweight product thumbnails that work offline.

## Why VoltDex Exists

- Replace slow spreadsheet lookups during live customer inquiries.
- Keep search and catalogue browsing usable without requiring an internet connection.
- Keep the mobile client strictly read-only for catalogue data so pricing lists cannot be accidentally modified at the counter.

## Features

- **Offline full-text search (SQLite FTS4):**
  - Search by product name, product code, company name, category, series, colour, rating, and description.
  - Multi-keyword matching in any order, case-insensitive matching, and prefix matching for partial words.
  - Electrical terminology normalization (for example, `6 amp` maps to `6a`, `2.5 mm` maps to `2_5mm`, `cable` maps to `wire`).
  - Exact token matching for current ratings so `6a` does not match `16a`.
  - Safe query sanitization for punctuation and malformed FTS inputs.
- **Full-dataset filtering and sorting:** Filter by brand, category, colour, price range (presets or custom INR range), and sort order across all matching rows using parameterized SQLite queries and incremental pagination.
- **Home, Brands, and Categories:** Search-first home screen with recent searches (latest 10 meaningful queries), horizontal brand row with full brand directory, and 3-column category grid.
- **Product details:** Displays company, name, code, price and price type, available specifications (hides unavailable fields), description, clipboard copy, and Android Sharesheet integration (including a demo price notice for synthetic records).
- **Saved products:** Local bookmarking persisted separately from catalogue data using DataStore Preferences, with in-saved FTS search and synchronized bookmark state across screens.
- **Product thumbnails and image caching:** Shared Coil `ImageLoader` with bounded memory (`15%` app memory) and disk (`40 MB`) caches, versioned cache keys for future remote image updates, 12 bundled unbranded WebP demo illustrations (`49.5 KB` total), category vector fallbacks, and a fullscreen zoomable preview (`pinch` and `double-tap`).
- **Appearance settings:** System default, Light, and Dark themes persisted via DataStore Preferences.

## Screenshots

| Home | Search | Product Details | Saved | Dark Mode |
| --- | --- | --- | --- | --- |
| <img src="docs/screenshots/home.png" alt="VoltDex Home screen" width="160"> | <img src="docs/screenshots/search.png" alt="VoltDex Search screen" width="160"> | <img src="docs/screenshots/product-details.png" alt="VoltDex Product Details screen" width="160"> | <img src="docs/screenshots/saved.png" alt="VoltDex Saved products screen" width="160"> | <img src="docs/screenshots/dark-mode.png" alt="VoltDex Dark Mode Home screen" width="160"> |

All screenshots display synthetic demonstration data and representative unbranded illustrations.

## Technology Stack

- **Language:** Kotlin `2.2.10`
- **UI:** Jetpack Compose (BOM `2026.02.01`), Material 3, Navigation Compose `2.8.9`
- **Database & Search:** Room `2.7.2` (with KSP `2.2.10-2.0.2`), SQLite FTS4
- **Networking & Sync:** Retrofit `2.11.0`, OkHttp `4.12.0`, Gson `2.11.0` (exact `BigDecimal` parsing), WorkManager `2.10.1`, Lifecycle Process `2.9.4`
- **Preferences:** Jetpack DataStore Preferences `1.1.4`
- **Concurrency:** Kotlin Coroutines `1.10.2`, StateFlow
- **Image Loading:** Coil Compose `2.7.0`
- **Build System:** Gradle `9.6.0` (Kotlin DSL), Android Gradle Plugin `9.5.3`
- **SDK:** `minSdk = 26`, `compileSdk = 37`, `targetSdk = 37`

## Architecture

VoltDex follows MVVM with unidirectional `StateFlow` state exposure from screen-level ViewModels to Compose screens. All Room and DataStore operations run off the main thread.

```mermaid
flowchart LR
    UI["Compose Screens (Home, Brands, Search, Details, Saved, Settings)"] --> VM["ViewModels (StateFlow)"]
    VM --> PR["ProductRepository"]
    VM --> UPR["UserPreferencesRepository"]
    PR --> DB["VoltDexDatabase (Room v3 + FTS4 + Staging)"]
    SYNC["CatalogueSyncEngine (Retrofit + OkHttp)"] --> DB
    SCHED["CatalogueSyncScheduler (WorkManager + Lifecycle)"] --> SYNC
    UPR --> DS["DataStore Preferences"]
    UI --> PT["ProductThumbnail (Coil ImageLoader)"]
    PT --> RES["ProductImageResolver (Remote -> Demo WebP -> Category Icon)"]
```

Catalogue data (`voltdex.db`) and personal user data (`voltdex_user_preferences` DataStore) are stored separately so future catalogue updates do not overwrite bookmarks, recent searches, or theme choices.

## Project Structure

```text
app/src/main/java/com/jayesh/voltdex/
├── data/
│   ├── dao/          # CompanyDao, ProductDao, projection rows
│   ├── entity/       # CompanyEntity, ProductEntity, ProductFtsEntity
│   ├── local/        # Room database + migration, generator, image loader, query builder
│   └── repository/   # ProductRepository, UserPreferencesRepository
├── domain/model/     # Product, ProductDetail, Company, SearchFilter, ThemeMode
├── ui/
│   ├── components/   # ProductCard, ProductThumbnail, FullscreenImagePreview, sheets
│   ├── navigation/   # Navigation Compose routes and 3-tab bottom bar
│   ├── screens/      # Home, Brands, Search, ProductDetails, SavedProducts, Settings
│   └── theme/        # Material 3 Light/Dark schemes, typography, spacing tokens
├── utils/            # SearchQueryBuilder, ProductImageResolver, PriceFormatter, share formatter
├── viewmodel/        # Screen-level ViewModels
└── MainActivity.kt
```

## Getting Started

### Prerequisites

- Android Studio with Android SDK Platform 37 installed.
- JDK compatible with Gradle `9.6.0` (see `gradle/gradle-daemon-jvm.properties`).
- Android device or emulator running API 26 or higher.

### Clone

```bash
git clone https://github.com/choudharyjayesh668/voltdex.git
cd voltdex
```

Open the project in Android Studio and let Gradle sync.

## Building and Running

From the repository root:

```powershell
# Windows
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug
```

```bash
# macOS / Linux
./gradlew testDebugUnitTest lintDebug assembleDebug
```

The debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.

## Testing

Unit tests cover query normalization, demo data generation, filter query building, share text formatting, image source resolution/cache-key versioning, and DataStore preferences:

```powershell
.\gradlew.bat testDebugUnitTest
```

Connected Android tests cover Room seeding and idempotency, FTS4 search accuracy, pagination/filtering/sorting across 10,000 products, Room `v1 -> v2` migration, Compose bottom navigation, and search latency benchmarking (requires a connected device or emulator):

```powershell
.\gradlew.bat connectedDebugAndroidTest
```

## Offline-First Catalogue Synchronization (Phase 10)

VoltDex synchronizes read-only catalogue updates from the VoltDex Spring Boot backend without requiring APK updates. All search, filtering, and browsing queries execute strictly offline against Room + SQLite FTS4 — typing a search query never triggers a network call.

### Public Read-Only Endpoints

- `GET /api/v1/health`
- `GET /api/v1/catalogue/version`
- `GET /api/v1/companies`
- `GET /api/v1/products?page={p}&size={s}` (max page size `100`)
- `GET /api/v1/products/{variantId}`
- `GET /api/v1/products/changes?sinceVersion={v}&page={p}&size={s}`

No authentication headers, owner credentials, or write routes exist in the Android client.

### Backend URL Configuration

- **Debug builds** default to `http://10.0.2.2:8080/` (emulator host loopback). Override via Gradle property `-Pvoltdex.debugBackendUrl=...` or `local.properties` (`voltdex.debugBackendUrl=...`). Cleartext HTTP is permitted only in debug builds and only for `10.0.2.2`, `127.0.0.1`, and `localhost` (`app/src/debug/res/xml/network_security_config.xml`).
- **Release builds** default to empty (`""` — unconfigured) until a real HTTPS production domain exists. Override via `-Pvoltdex.releaseBackendUrl=https://...` or `local.properties`. Release builds strictly reject cleartext HTTP (`app/src/main/res/xml/network_security_config.xml` and `BackendUrlConfig`).
- **Android 17 (`targetSdk = 37`) emulator note:** Android 17 treats `10.0.2.2` as a local network address. `app/src/debug/AndroidManifest.xml` declares `android.permission.ACCESS_LOCAL_NETWORK` strictly for debug builds (release builds omit it). When testing locally on API 37, grant it once after install:

```bash
adb shell pm grant com.jayesh.voltdex android.permission.ACCESS_LOCAL_NETWORK
```

### Room Schema Migration (`v1 → v2 → v3`)

Explicit non-destructive migrations (`MIGRATION_1_2`, `MIGRATION_2_3`; no `fallbackToDestructiveMigration`):

- `companies`: adds nullable unique `remote_id`, `active`, `is_demo`, and relaxes `UNIQUE(name)` to support company renames and demo-to-real transitions safely.
- `products`: adds nullable unique `remote_id` (backend UUID), `active`, `is_demo`, `catalogue_version`, and `updated_at_epoch_ms` while preserving existing numeric `id` primary keys and FTS4 `rowid`s. `product_code` remains non-unique so multiple colour variants coexist.
- `sync_metadata`: tracks `catalogue_version`, `last_sync_timestamp_ms`, `last_published_at`, `real_catalogue_activated`, `synced_backend_url`, and last error/attempt metadata.
- `staging_companies` & `staging_products`: hold downloaded pages off-heap until verified and atomically committed.
- **Identity separation:** New real products receive IDs above `100,000` (`companies` above `1,000`) and real favourites are persisted by UUID in DataStore (`favourite_product_uuids`), so legacy demo favourites can never collide with unrelated real products. Once a real catalogue activates, synthetic demo data is never reseeded automatically.

### Sync Behavior, Failure & Recovery

- **Initial / full resync:** Fetches `catalogue/version`, `companies`, and paginated `products` (`size=100`) into staging tables in batches. Verifies `stagedCount == totalElements` and re-checks `catalogue/version` before atomically activating inside a single Room transaction. Uses `@Upsert` instead of `REPLACE` on `companies`/`products` so SQLite never triggers `ON DELETE CASCADE` on child records.
- **Incremental sync:** Compares local and remote `catalogue_version`. Unchanged versions still refresh `/api/v1/companies` independently (handling zero-product company renames/deactivations). Newer versions stream `/api/v1/products/changes?sinceVersion={v}` into staging, strictly validate pagination metadata (`size`, `totalElements`, `totalPages`, `hasNext`, `sinceVersion`, `currentVersion`), per-entry version ranges (`sinceVersion < change.version <= currentVersion`, `variant.catalogueVersion == change.version`), `UPSERT`/`RETIRED` active-state consistency, active company existence, and duplicate UUID rejection (`IGNORE` insert + unique staged count check). Staging tables are cleared on both activation and failure.
- **SQLite set-based retirement:** Full snapshot activation retires previously active real products absent from the snapshot using SQLite `NOT EXISTS` subqueries against `staging_products`, avoiding loading all product IDs into JVM memory.
- **Price-list effective dates:** Catalogue publication timestamps (`publishedAt`) are never reused as manufacturer price-list effective dates. Settings displays `Catalogue published` and `Last synced` separately, and shows `Price list effective dates` only when authoritative data exists.
- **Unavailable product sharing:** Retired or inactive-company saved products remain visible with an `"Unavailable"` status for bookmark management, while Copy/Share actions and `ProductShareFormatter` refuse to format them as available.
- **Privacy:** Raw search queries are never logged. Debug-only timing logs record result counts and latency without search terms.
- **Rollback & DB restore:** Remote versions lower than local (or matching version with a changed `publishedAt` timestamp) trigger a controlled full resync while retaining the existing catalogue until verified.
- **Concurrency & retries:** `CatalogueSyncEngine` guards runs with a `Mutex` (`tryLock`) and resets loading state on cancellation. WorkManager retries are strictly bounded (`MAX_WORKER_RETRIES = 3`) for offline, snapshot-conflict, and transient failures so future periodic runs remain scheduled cleanly.
- **Exact INR money conversion:** Gson reads `priceInr` directly into `BigDecimal` via `ExactBigDecimalTypeAdapter` (never through `Double`), and `MoneyConverter.inrToPaise` validates non-negative scale-2 amounts before converting to integer paise.

### Automatic Updates & Future FCM Hook

`CatalogueSyncScheduler` triggers synchronization on:
- App launch (non-blocking background coroutine)
- Foreground return (`ProcessLifecycleOwner`, 5-minute throttle)
- Connectivity recovery after an offline failure (`ConnectivityManager.NetworkCallback`)
- Unique periodic WorkManager job (`MIN_PERIODIC_INTERVAL_MILLIS` = 15 min, `NetworkType.CONNECTED`, exponential backoff)
- Manual **Check for updates** button in Settings

> **Important limitation:** Periodic WorkManager execution is best-effort and governed by Android Doze/battery optimization. It cannot guarantee instant delivery. `CatalogueSyncTrigger.onRemoteVersionHint(versionHint)` provides a clean extension point for a future Firebase Cloud Messaging service without adding Firebase dependencies or credentials now.

### Image Caching & Origin Safety

- `ProductImageResolver` resolves relative backend image paths (`/api/v1/images/{assetId}/{kind}?v={v}`) against the configured backend origin and rejects protocol-relative URLs, non-HTTP(S) schemes, cleartext HTTP in release builds, and unexpected origins.
- Thumbnails load lazily in search/saved lists; full detail images load only on Product Details.
- Coil caches images in bounded memory (`15%`) and disk (`40 MB`) caches honoring the backend's immutable versioned cache headers (`Cache-Control: public, max-age=31536000, immutable`), so cached images remain available offline and shared assets reuse a single cache entry.
- Image binaries are never stored in Room and never downloaded during sync.

### Current Backend API Limitations

Both `/api/v1/products` and `/api/v1/products/changes` currently use offset pagination (`page`/`size`) without a snapshot version pin or keyset cursor. Although the Android client mitigates drift by checking `catalogue/version` before and after pagination and verifying `totalElements` / `currentVersion` (discarding and retrying on mismatch), true snapshot isolation during frequent concurrent publishes would require a backend enhancement adding either an immutable `asOfVersion` parameter or keyset cursor pagination (e.g., `(catalogueVersion, id)`).

## Performance

Observed database query latency measured on the Android emulator (`Medium_Phone_API_37.0`, 10,000 synthetic products, `PAGE_SIZE = 40`) using `Phase3SearchBenchmarkTest` (updated with `CROSS JOIN` to pin SQLite FTS4 evaluation before `active` filters):

| Query | Total Matches | Returned | DB Query Latency |
| --- | --- | --- | --- |
| `6a switch` | 656 | 40 | 1 ms |
| `switch 6 amp` | 656 | 40 | 1 ms |
| `anchor white switch` | 21 | 21 | 1 ms |
| `16a socket` | 336 | 40 | 1 ms |
| `2.5 mm wire` | 81 | 40 | 1 ms |
| `havells mcb` | 110 | 40 | 1 ms |

Observed Phase 10.1 synchronization and FTS4 search benchmarks on `Medium_Phone_API_37.0` using `Phase10BenchmarkTest` (after untimed 500-product JIT/SQLite warmup, local `MockWebServer`, `size = 100`, 3 interleaved A/B rounds at 10k products, 60 timed queries per round):

| Dataset | Image Metadata | Initial Sync | Reqs | Incremental Sync (100) | Reqs | Search Post (med / p95) | DB Size | Heap After |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1,000 | Yes | 908 ms | 14 | 174 ms | 4 | 1 ms / 2 ms | 1.28 MB | 4 MB |
| 10,000 (A/B median of 3) | Yes | 2,840 ms | 104 | 177 ms | 4 | 2 ms / 3 ms | 6.93 MB | 4–5 MB |
| 10,000 (A/B median of 3) | No | 6,809 ms | 104 | 176 ms | 4 | 1 ms / 3 ms | 5.66 MB | 4–5 MB |
| 50,000 | Yes | 22,764 ms | 504 | 173 ms | 4 | 9 ms / 13 ms | 32.54 MB | 8 MB |

Search latencies are nearly identical with and without image metadata (`med 2 ms / p95 3 ms` vs `med 1 ms / p95 3 ms`; DB size `+1.27 MB` for 10,000 URL pairs). The consistent `~3.97 s` (`~40 ms × 100 pages`) gap in `initialSync` on `withoutImages` across all 3 rounds matches TCP delayed-ACK buffering on `MockWebServer` loopback payloads rather than Room/FTS overhead. Search latencies capture **SQLite database query time only** (excluding Compose layout, UI rendering, and image decoding) on a single emulator environment.

## Demo Data Disclaimer

All 10,000 products, prices (`DEMO MRP` / `DEMO LP`), and 10 company price lists bundled by `DemoDataGenerator` are **synthetic demonstration data** for testing and preview purposes. They are not official manufacturer prices or catalogues.

The 12 bundled WebP product images in `app/src/main/res/drawable/` are unbranded representative illustrations, not photographs of specific manufacturer SKUs. No affiliation with or endorsement by any electrical brand is implied.

## Roadmap

- Production HTTPS deployment domain configuration (`voltdex.releaseBackendUrl`)
- Firebase Cloud Messaging silent push trigger wired to `CatalogueSyncTrigger`
- Keyset cursor / snapshot-pinned pagination in backend APIs
- Search ranking and relevance tuning against real product catalogues
- Voice search input
