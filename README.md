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
    PR --> DB["VoltDexDatabase (Room v2 + FTS4)"]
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

## Performance

Observed database query latency measured on the Android emulator (`Medium_Phone_API_37.0`, 10,000 synthetic products, `PAGE_SIZE = 40`) using `Phase3SearchBenchmarkTest`:

| Query | Total Matches | Returned | DB Query Latency |
| --- | --- | --- | --- |
| `6a switch` | 656 | 40 | 4 ms |
| `switch 6 amp` | 656 | 40 | 3 ms |
| `anchor white switch` | 21 | 21 | 3 ms |
| `16a socket` | 336 | 40 | 3 ms |
| `2.5 mm wire` | 81 | 40 | 3 ms |
| `havells mcb` | 110 | 40 | 3 ms |

These measurements capture **SQLite database query time only** (excluding Compose layout, UI rendering, and image decoding) on a single emulator environment. Actual performance varies by device hardware, storage speed, and dataset size.

## Demo Data Disclaimer

All 10,000 products, prices (`DEMO MRP` / `DEMO LP`), and 10 company price lists bundled by `DemoDataGenerator` are **synthetic demonstration data** for testing and preview purposes. They are not official manufacturer prices or catalogues.

The 12 bundled WebP product images in `app/src/main/res/drawable/` are unbranded representative illustrations, not photographs of specific manufacturer SKUs. No affiliation with or endorsement by any electrical brand is implied.

## Roadmap

- Private catalogue import pipeline for owner-managed Excel price lists
- Backend image storage integration using the existing versioned `thumbnailUrl` / `imageUrl` / `imageVersion` fields
- Search ranking and relevance tuning against real product catalogues
- Voice search input
