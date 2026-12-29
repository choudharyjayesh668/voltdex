# VoltDex

VoltDex is an offline-first native Android application for electrical wholesalers and retailers to search multi-brand product catalogues, verify reference prices quickly at the counter, and manage catalogue updates from a Supabase backend.

Built with **Kotlin**, **Jetpack Compose**, **Material 3**, **Room**, **SQLite FTS4**, **Coil**, and **Supabase** (Auth, PostgreSQL with Row Level Security, RPCs, and private Storage).

## Overview

Electrical wholesalers and retailers routinely work across brand price lists containing thousands of SKUs (switches, sockets, wires, MCBs, RCCBs, distribution boards, regulators, plates, LED lights, and accessories). Looking up individual product codes, variants, and prices inside spreadsheets is slow on a phone while attending to customers.

VoltDex replaces spreadsheet lookups with:
- Fast, offline-capable full-text search and multi-facet filtering stored locally in Room + SQLite FTS4.
- Authenticated access backed by Supabase Auth with strict session isolation.
- Automatic cross-device price synchronization without reinstalling the APK.
- A native owner-only Admin panel for company management, streaming Excel catalogue imports, atomic publishing, and WebP product image management.

## Architecture

VoltDex uses MVVM with unidirectional `StateFlow` updates from ViewModels to Jetpack Compose screens. All database, DataStore, Excel parsing, image processing, and network operations execute off the main thread.

```mermaid
flowchart LR
    subgraph Android["VoltDex Android Client (Kotlin + Compose)"]
        AUTH["AuthScreen (Login / Register)"] --> SM["SupabaseSessionManager (Keystore-Encrypted Session)"]
        SM --> NAV["VoltDexApp Navigation"]
        NAV --> CAT["Catalogue Screens (Home, Brands, Search, Details, Saved, Settings)"]
        NAV --> ADM["Owner Admin Screen (Overview, Companies, Products, Import, Images, History)"]
        CAT --> VM["ViewModels (StateFlow)"]
        ADM --> AVM["AdminViewModel"]
        VM --> PR["ProductRepository"]
        VM --> APR["AccountPreferencesManager (Per-UID DataStore)"]
        PR --> DB["VoltDexDatabase (Room v3 + FTS4 + Staging)"]
        SYNC["CatalogueSyncEngine + WorkManager"] --> DB
        CAT --> COIL["VoltDexImageLoader (Coil)"]
    end

    subgraph Supabase["Supabase Backend"]
        GOTRUE["Supabase Auth (GoTrue)"]
        RPC["PostgreSQL RLS + SECURITY DEFINER RPCs"]
        STORE["Private Storage (product-images WebP)"]
    end

    SM --> GOTRUE
    SYNC --> RPC
    AVM --> RPC
    AVM --> STORE
    COIL --> STORE
```

Catalogue data (`voltdex.db`) and personal user preferences (`voltdex_account_<uid>`) are stored separately so catalogue updates do not overwrite bookmarks or recent searches, and separate accounts on the same device stay isolated.

## Screenshots

| Home | Search | Product Details | Saved | Dark Mode |
| --- | --- | --- | --- | --- |
| <img src="docs/screenshots/home.png" alt="VoltDex Home screen" width="160"> | <img src="docs/screenshots/search.png" alt="VoltDex Search screen" width="160"> | <img src="docs/screenshots/product-details.png" alt="VoltDex Product Details screen" width="160"> | <img src="docs/screenshots/saved.png" alt="VoltDex Saved products screen" width="160"> | <img src="docs/screenshots/dark-mode.png" alt="VoltDex Dark Mode Home screen" width="160"> |

All screenshots display synthetic demonstration data and representative unbranded illustrations.

## Core Capabilities

### Authentication & Authorization

- **Dedicated Login and Registration screens:** `AuthScreen` hosts separate `LoginScreen` and `RegisterScreen` views with animated transitions, password visibility toggles, client-side validation, and non-revealing error feedback.
- **Persistent encrypted session policy:** Authenticated sessions persist across closing the app, removing it from recents, device restarts, and APK upgrades (same package and signing key) via `AndroidKeystoreSessionStore`. Only non-password session material (refresh token, access token, user ID, email, expiry, and normalized backend origin) is stored in app-private `SharedPreferences` (`voltdex_secure_session`), encrypted with an `AndroidKeyStore` AES-256-GCM key (randomized IV per write, synchronous `commit()`).
- **Automatic restoration & token refresh:** On cold start and network reconnect, `SupabaseSessionManager` restores the encrypted session matching the configured backend origin, refreshes expired or near-expiry tokens through a `Mutex`-serialized flow (`getValidAccessToken()` / `restoreSessionIfNeeded()`), and immediately persists rotated refresh tokens. `SupabaseRpcClient` performs a single refresh-and-retry on HTTP `401` (or code `28000`) while keeping `403`/`42501` and `500`/`40001` fail-closed.
- **Offline resilience & revocation:** Temporary network loss, timeouts, captive-portal responses, HTTP `429`, and `5xx` outages raise `SupabaseTransientAuthException` and **never** log users out or erase saved tokens. Non-transient refresh rejections (`400`/`401`/`403`) or invalid/corrupted ciphertext immediately clear saved auth state and require signing in again.
- **Volatile password handling:** User passwords are never persisted. Form passwords are stored strictly in `remember` state (never `rememberSaveable`, logs, or saved bundles) and discarded on screen switch or sign-in.
- **Account isolation & backup safety:** Favourites and recent searches are scoped per authenticated user ID (`voltdex_account_<uid>`). Legacy pre-migration bookmarks remain untouched and unexposed to new accounts. Android Auto Backup is disabled (`allowBackup="false"` with explicit `backup_rules.xml` and `data_extraction_rules.xml` exclusions).
- **Clean sign-out:** Clears the navigation back stack (keyed by `userId` and `isOwner`), cancels account-specific work, wipes in-memory and Keystore-encrypted persisted tokens synchronously (even while offline), revokes the server session best-effort, and returns to Login.

### Owner-Only Administration

The **Admin** destination appears in the bottom navigation bar and navigation graph strictly when the database RPC `public.is_current_user_owner()` returns `true` for the authenticated `auth.uid()`—never based on email strings, client flags, or editable metadata. Admin status (`isOwner`) is **never** persisted to disk; restored sessions always start fail-closed (`isOwner = false`) until the server-side RPC confirms ownership. Privileged operations re-verify ownership on the server and automatically revoke the Admin tab on `accessRevoked` (while transient network errors keep the user signed in without escalating privileges).

The native Admin panel includes six tabs:
- **Overview:** Catalogue summary metrics, current version, and Supabase Free-plan storage usage.
- **Companies:** Create, edit, toggle active state, and export company price lists to `.xlsx`.
- **Products:** Search/filter catalogue items, inspect details, manage single images, and explicitly soft-retire selected variants.
- **Import:** End-to-end streaming Excel import workflow (blank template download, synthetic example, workbook picker, validation, diff review, large price-change warnings, error report export, atomic publish, and cancel).
- **Images:** Single, bulk (filename/`variant_key` matching), and shared-library WebP image management with preview and orphan cleanup.
- **History:** Audit view of published imports, `NO_CHANGES` runs, and retirements.

### Excel Import & Catalogue Publishing

- **Pure Kotlin streaming `.xlsx` parser (`ExcelStreamParser`):** Streams workbooks off the main thread without Apache POI bloat, using a hardened `SAXParserFactory` (DTDs and external entities disabled).
- **Input safeguards:** Rejects non-`.xlsx` extensions, non-ZIP magic bytes, path traversal, duplicate ZIP entries, macros, external references, embedded objects, ActiveX controls, and formula cells (`<f>`). Enforces the 25 MB file size cap, 60,000 row limit, and bounded expanded archive sizes while preserving leading zeros in codes/keys.
- **Staging & atomic publish:** Computes the workbook SHA-256 digest during streaming, uploads normalized rows in bounded idempotent batches to owner-only private PostgreSQL staging tables, and displays the server-computed diff (**New**, **Updated**, **Unchanged**, **Missing**, **Invalid**, and price changes >= 20%) before explicit owner confirmation.
- **Exact INR money:** Uses `BigDecimal` (`ExactBigDecimalTypeAdapter`) and integer paise (`MoneyConverter.inrToPaise`) with zero floating-point arithmetic.
- **Workbook export (`ExcelWorkbookWriter`):** Exports blank templates, synthetic examples, company catalogues, and import error reports via Android's Storage Access Framework (`CreateDocument`).

### Cross-Device Synchronization

- **Supabase RPC sync (`CatalogueSyncEngine`):** Fetches `get_catalogue_version`, `list_active_companies`, `get_products_page` (keyset cursor), and `get_product_changes_cursor` (deterministic `(catalogue_version, id)` cursor).
- **Atomic staging activation:** Writes incoming snapshot/delta pages into Room staging tables (`staging_companies`, `staging_products`), verifies counts and catalogue version consistency, and commits inside a single Room transaction with `@Upsert` (preserving numeric `id`s and FTS4 `rowid`s). Missing items in full snapshots are retired via SQLite `NOT EXISTS`.
- **Automatic triggers (`CatalogueSyncScheduler`):** Synchronizes on authentication, foreground return (`ProcessLifecycleOwner`), connectivity recovery (`NetworkCallback`), periodic WorkManager execution (15-minute minimum interval, network-constrained, bounded retries), manual **Check for updates** in Settings, and optional silent FCM data-only hints.
- **Optional FCM push hints:** Disabled by default without `app/google-services.json` (`BuildConfig.FCM_CONFIGURED = false`, `FirebaseInitProvider` removed). When configured, subscribes anonymously to `voltdex-catalogue-v1` (release) or `voltdex-catalogue-dev-v1` (debug) and validates strict data-only `catalogue_updated` payloads via `CatalogueUpdateMessageParser`.

### Offline Search & Session Behaviour

- **SQLite FTS4 search:** Multi-keyword, case-insensitive, prefix matching with electrical terminology normalization (`6 amp` -> `6a`, `2.5 mm` -> `2_5mm`, `cable` -> `wire`), exact token boundaries for current ratings (`6a` does not match `16a`), and safe query sanitization.
- **Multi-facet filtering & sorting:** Filters across brand, category, colour, and INR price range with parameterized SQLite queries and incremental pagination.
- **Offline session behaviour:** Previously signed-in users remain signed in when reopening the app offline (including after closing the app, swiping from recents, restarting the device, or updating the APK) and can continue browsing, searching, and viewing saved products and cached thumbnails. Token refresh and live sync resume automatically when connectivity returns; temporary outages never clear saved sessions. First-time sign-in and all Admin operations require live network verification.

### Product Image Management

- **Client-side processing (`ProductImageProcessor`):** Validates JPEG, PNG, and WebP inputs (max 10 MB, 8,000 px dimension, 25 MP cap), applies EXIF orientation, strips metadata, and compresses bounded WebP pairs:
  - Thumbnail: max `128 px` (target `15 KB`)
  - Detail: max `1,200 px` (target `200 KB`)
- **Private Storage delivery (`ProductImageResolver` + `VoltDexImageLoader`):** Resolves authenticated Storage paths against the configured Supabase origin only, blocks protocol-relative URLs, non-HTTP(S) schemes, cleartext HTTP in release builds, and cross-origin auth header leakage.
- **Caching & fallbacks:** Shared Coil `ImageLoader` with bounded memory (`15%` app memory) and disk (`40 MB`) caches, versioned cache keys, 12 bundled unbranded WebP demo illustrations, category vector fallbacks, and fullscreen zoomable preview.

### Room Schema & R8 Optimization

- **Non-destructive migrations:** Explicit `MIGRATION_1_2` and `MIGRATION_2_3` preserve local IDs and FTS4 indexes with no destructive fallback. Real products use IDs above `100,000` (companies above `1,000`) and UUID-keyed favourites (`favourite_product_uuids`) so legacy demo IDs never collide with synced SKUs.
- **R8 startup crash fix:** `app/src/main/keepRules/rules.keep` specifies `-dontrepackage` so AGP `9.5.3` `optimization.packageScope` cannot repackage Kotlin stdlib facade classes out of their packages (which previously caused `IllegalAccessError` during WorkManager/Room startup on optimized builds).

## Technology Stack

- **Language:** Kotlin `2.2.10`
- **UI:** Jetpack Compose (BOM `2026.02.01`), Material 3, Navigation Compose `2.8.9`
- **Database & Search:** Room `2.7.2` (KSP `2.2.10-2.0.2`), SQLite FTS4
- **Backend Client:** OkHttp `4.12.0`, Retrofit `2.11.0`, Gson `2.11.0` (exact `BigDecimal` adapter)
- **Background & Lifecycle:** WorkManager `2.10.1`, Lifecycle Process `2.9.4`, Firebase Messaging BoM `35.3.0` (optional)
- **Preferences & Images:** DataStore Preferences `1.1.4`, Coil Compose `2.7.0`
- **Concurrency:** Kotlin Coroutines `1.10.2`, `StateFlow`
- **Build System:** Gradle `9.6.0` (Kotlin DSL), Android Gradle Plugin `9.5.3`
- **SDK Targets:** `minSdk = 26`, `compileSdk = 37`, `targetSdk = 37`

## Project Structure

```text
app/src/main/java/com/jayesh/voltdex/
├── data/
│   ├── admin/        # ExcelColumns, ExcelStreamParser, ExcelWorkbookWriter, ProductImageProcessor, AdminRepository
│   ├── dao/          # CompanyDao, ProductDao, projection rows
│   ├── entity/       # CompanyEntity, ProductEntity, ProductFtsEntity
│   ├── local/        # VoltDexDatabase, AccountPreferencesManager, VoltDexAppContainer, VoltDexImageLoader
│   ├── repository/   # ProductRepository, UserPreferencesRepository
│   ├── supabase/     # SupabaseConfig, SupabaseAuthClient, SupabaseSessionStore, SupabaseSessionManager, SupabaseRpcClient, SupabaseCatalogueDataSource
│   └── sync/         # CatalogueSyncEngine, CatalogueSyncScheduler, CatalogueSyncWorker, FCM helpers
├── domain/model/     # Product, ProductDetail, Company, SearchFilter, ThemeMode
├── ui/
│   ├── components/   # ProductCard, ProductThumbnail, FullscreenImagePreview, sheets
│   ├── navigation/   # VoltDexApp routes and role-aware bottom bar
│   ├── screens/      # AuthScreen, Home, Brands, Search, ProductDetails, SavedProducts, Settings, AdminScreen/Import/Images
│   └── theme/        # Material 3 Light/Dark schemes, typography, spacing tokens
├── utils/            # SearchQueryBuilder, ProductImageResolver, PriceFormatter, ProductShareFormatter
├── viewmodel/        # AuthViewModel, AdminViewModel, Home, Search, Details, Saved, Settings, AppTheme
└── MainActivity.kt
```

## Installation and Configuration

### Prerequisites

- Android Studio with Android SDK Platform `37` installed.
- JDK compatible with Gradle `9.6.0` (see `gradle/gradle-daemon-jvm.properties`).
- Android device or emulator running API `26` or higher.
- A running local Supabase stack (`voltdex-backend`) or an isolated hosted Supabase project.

### Clone

```bash
git clone https://github.com/choudharyjayesh668/voltdex.git
cd voltdex
```

### Configure Supabase (Client Keys Only)

Add these values to your ignored `local.properties` (preserving `sdk.dir`), see [`local.properties.example`](local.properties.example). Equivalent Gradle properties (`-Pvoltdex.supabaseUrl=...`, `-Pvoltdex.supabasePublishableKey=...`) and environment variables (`VOLTDEX_SUPABASE_URL`, `VOLTDEX_SUPABASE_PUBLISHABLE_KEY`) are also supported.

```properties
VOLTDEX_SUPABASE_URL=https://<PROJECT_REF>.supabase.co
VOLTDEX_SUPABASE_PUBLISHABLE_KEY=<PUBLISHABLE_KEY>
```

> **Security:** Only the client-safe publishable key may be placed in the Android app. Both `app/build.gradle.kts` (`verifyHostedSupabaseConfig`) and `SupabaseConfig` reject `sb_secret_` keys, `service_role` JWTs, embedded URL credentials, queries, fragments, and cleartext HTTP in `release`/`hostedTest` builds.

#### Local Emulator Testing

For local development against `npx supabase start` in `voltdex-backend`, override debug-only settings in `local.properties`:

```properties
VOLTDEX_DEBUG_SUPABASE_URL=http://10.0.2.2:54321
VOLTDEX_DEBUG_SUPABASE_PUBLISHABLE_KEY=<LOCAL_ANON_OR_PUBLISHABLE_KEY>
```

Debug builds permit cleartext HTTP strictly for `10.0.2.2`, `127.0.0.1`, and `localhost`. On Android 17 (`targetSdk = 37`), grant local network permission once after installing a debug APK:

```bash
adb shell pm grant com.jayesh.voltdex android.permission.ACCESS_LOCAL_NETWORK
```

#### Build Variants

- **`debug`:** Allows `VOLTDEX_DEBUG_SUPABASE_*` overrides and local HTTP for development hosts; FCM topic `voltdex-catalogue-dev-v1`.
- **`release`:** Requires HTTPS, disables local HTTP, enables R8 optimization with `-dontrepackage`; FCM topic `voltdex-catalogue-v1`.
- **`hostedTest`:** Non-debuggable optimized build strictly bound to hosted `VOLTDEX_SUPABASE_*` (ignoring debug overrides), signed via ignored `keystore.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`), validated by `verifyHostedSupabaseConfig`.

### Build

```powershell
# Windows
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug

# macOS / Linux
./gradlew testDebugUnitTest lintDebug assembleDebug
```

Debug APK output: `app/build/outputs/apk/debug/app-debug.apk`.

## Testing

### Unit Tests

Covers Auth validation, Supabase config & key rejection, image URL origin safety & account isolation, streaming Excel parsing & writing, hosted release config rules, money conversion, query normalization, filtering, sharing, and DataStore preferences:

```powershell
.\gradlew.bat testDebugUnitTest
```

### Android Lint

```powershell
.\gradlew.bat lintDebug
```

### Connected Instrumented Tests

Requires a connected Android device or emulator (tests include Room seeding/migration, FTS4 search, Compose Auth UI, owner/tester E2E flows, and sync integration):

```powershell
.\gradlew.bat connectedDebugAndroidTest
```

## Verified Performance Benchmarks

The following benchmarks were measured prior to hosted Supabase migration on an Android emulator (`Medium_Phone_API_37.0`) using synthetic data (`PAGE_SIZE = 40`). They measure **SQLite/Room query latency and local sync engine timing only** (excluding Compose rendering, image decoding, and hosted network latency).

### FTS4 Search Latency (10,000 Synthetic Products — `Phase3SearchBenchmarkTest`)

| Query | Total Matches | Returned | DB Query Latency |
| --- | --- | --- | --- |
| `6a switch` | 656 | 40 | 1 ms |
| `switch 6 amp` | 656 | 40 | 1 ms |
| `anchor white switch` | 21 | 21 | 1 ms |
| `16a socket` | 336 | 40 | 1 ms |
| `2.5 mm wire` | 81 | 40 | 1 ms |
| `havells mcb` | 110 | 40 | 1 ms |

### Sync & Search Benchmarks (Local `MockWebServer`, `size = 100` — `Phase10BenchmarkTest`)

After an untimed 500-product JIT/SQLite warmup, 3 interleaved A/B rounds at 10k products, and 60 timed queries per round:

| Dataset | Image Metadata | Initial Sync | Reqs | Incremental Sync (100) | Reqs | Search Post (med / p95) | DB Size | Heap After |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1,000 | Yes | 908 ms | 14 | 174 ms | 4 | 1 ms / 2 ms | 1.28 MB | 4 MB |
| 10,000 (A/B median of 3) | Yes | 2,840 ms | 104 | 177 ms | 4 | 2 ms / 3 ms | 6.93 MB | 4–5 MB |
| 10,000 (A/B median of 3) | No | 6,809 ms | 104 | 176 ms | 4 | 1 ms / 3 ms | 5.66 MB | 4–5 MB |
| 50,000 | Yes | 22,764 ms | 504 | 173 ms | 4 | 9 ms / 13 ms | 32.54 MB | 8 MB |

> The ~3.97 s gap in `initialSync` on `withoutImages` across all 3 rounds matches TCP delayed-ACK buffering on `MockWebServer` loopback payloads rather than Room/FTS overhead. End-to-end hosted Supabase sync benchmarks over mobile networks have not yet been formally captured.

## Current Limitations & Roadmap

### Current Limitations
- First-time sign-in, server-side owner verification for Admin access, and live catalogue sync require an internet connection (previously signed-in users retain full offline catalogue access until revoked or explicitly logged out).
- Test-environment Supabase configuration omits email confirmation, password reset UI, OTP, and social login.
- Normal-priority FCM data messages and WorkManager periodic jobs are best-effort under Doze/OEM battery optimizations; foreground return, reconnect, and manual refresh provide guaranteed catch-up.
- Benchmarks above reflect local emulator + `MockWebServer` SQLite measurements, not live mobile-network Supabase throughput.

### Roadmap
- Enable email verification, password recovery, and planned OTP flows prior to broad production rollout.
- Capture physical-device hosted Supabase sync and Excel import timing benchmarks.
- Configure production signing and optional FCM push sender deployment (`dispatch-fcm`).
- Tune FTS4 search ranking and relevance against production catalogues.
- Add voice search input.

## Demo Data & Legacy Reference

Synthetic demo records (`DEMO MRP` / `DEMO LP`) and the 12 bundled unbranded WebP illustrations are for demonstration and testing only; no affiliation with or endorsement by any electrical brand is implied.

The pre-migration Spring Boot client integration remains viewable in Git history on `main` for rollback reference.
