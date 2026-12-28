# VetMPR-New v3.0 — Enterprise Architecture & Standards Guide

Standalone Android (Kotlin / Jetpack Compose) app for Rajasthan Animal Husbandry Department **Veterinary MPR (2025-26)**. Runs independently on every device with zero backend server cost, **Photo-Only** entry, dual AI (Gemini 3.8 Vision + zero-API offline 2D table/diary parser), deterministic calculations, and native Print/PDF export.

## 1. Universal Master Prompt Compliance Matrix

| Standard | Status in VetMPR v3.0 | Implementation |
| --- | --- | --- |
| **Smart Stack Selection** | Implemented | Native Kotlin + Jetpack Compose + Material 3 + ML Kit Devanagari/Latin + Gemini 3.8 Vision REST |
| **Premium UI/UX** | Implemented | Branded Light/Dark/System theme (`ThemePrefs`), animated `Canvas` Bar & Species Donut charts, shimmer scanning skeleton (`ShimmerSkeleton.kt`), live KPI strip, responsive Material 3 layouts, Hindi+English bilingual labels |
| **Performance Optimization** | Implemented | Image downscaling (2048px) & EXIF auto-rotation, `LazyColumn`/`LazyRow`, debounced search (`200ms`), synchronous `.commit()` persistence, off-main-thread IO coroutines, API timeouts |
| **Enterprise Security** | Implemented | Hardware-backed **Android Keystore AES-256-GCM** API key encryption (`SecureVault.kt`), transparent legacy migration, optional salted **PBKDF2-SHA256 PIN App Lock** with exponential brute-force backoff (`AppLockManager.kt`), configurable inactivity auto-lock, secret redaction, cloud backup exclusions (`backup_rules.xml`, `data_extraction_rules.xml`), zero hardcoded keys |
| **Data Management & Backups** | Implemented | Monthly snapshot archive with **SHA-256 integrity checksum** (`ArchiveBackupStore.kt`), soft-delete Trash & Restore, verified JSON Backup Export/Import (secrets never included), UTF-8 BOM Excel CSV export, duplicate snapshot prevention, Clear (sheet / all / full) + 1-tap Undo |
| **Reliability & Resilience** | Implemented | `GeminiPhotoReader` retry with **exponential backoff** + **circuit breaker** (45s cooldown after 3 server failures), live `NetworkMonitor` connectivity detection, graceful offline fallback, global `GlobalCrashGuard` redacted crash reporter, `AuditLogStore` (250-entry ring buffer) |
| **Control Center (Admin/Health)** | Implemented | `SystemHubDialog`: live Analytics charts, global debounced Search across all 4 sheets, Verified Backup & Archive History, Theme switcher, PIN Lock setup, AI latency/circuit-breaker diagnostics, filtered Audit Log & Crash Report viewer |
| **Search & UX** | Implemented | Debounced global search with Filled / AI-Filled / Sheet filters + jump-to-sheet, confirmation dialogs for destructive actions, offline mode status dot, `FileProvider` fix for PDF/JSON sharing |
| **Automated Testing & CI/CD** | Implemented | JUnit 4 unit test suites (`MprCalculatorTest`, `MprValidatorTest`, `SecurityAndBackupTest`) executed automatically by GitHub Actions (`testDebugUnitTest`) **before** building the signed debug APK |

## 2. Cloud-Only Features Intentionally Excluded (Offline-First Architecture)

Because this app runs **independently on each user's phone** without any shared server or Firebase/cloud database (per the project requirement):
- **Redis caching, PostgreSQL/SQL connection pooling, CDN, horizontal server scaling & load balancing** — not applicable without a backend server.
- **Multi-user cloud RBAC (Admin/Manager/User), SMS/Email OTP & push notifications** — not applicable to a single-device local APK.

> **Upgrade path if multi-centre cloud sync is needed later:** Add a backend API (e.g., Cloud Run + PostgreSQL/Firestore + Firebase Auth) with centre-scoped RBAC, keeping `MprCalculator`, `MprValidator`, `GeminiPhotoReader`, and the Compose UI unchanged.

## 3. Build & Test Instructions

```bash
# Run JVM unit tests
gradle testDebugUnitTest --no-daemon

# Build signed debug APK
gradle assembleDebug --no-daemon
```

GitHub Actions (`.github/workflows/main.yml`) runs both steps automatically on every push and uploads `Vet-MPR-APK` as an artifact.
