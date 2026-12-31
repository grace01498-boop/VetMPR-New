# Vet MPR (2025-26) — NEW app

Fresh Kotlin + Compose Android app (package `com.vetmpr.mpr`). Installs alongside the old app — no uninstall needed.

- 4 official sheets: Treatment, Sex Sorted AI, Conventional AI, Vaccination (same cell IDs as the old app)
- Month picker (Jan–Dec), Date picker 1950–2100
- No Google login, no Firebase, no API key, no internet needed
- Photo scanner (gallery + camera): on-device OCR (ML Kit) reads the register photo on the phone itself, detects the sheet (Treatment / Sex Sorted / Conventional / Vaccination) and fills the matching sheet — Treatment data → Treatment, Vaccination → Vaccination, etc.
- Voice input (Hindi): speak the numbers, the app fills the right sheet (local keyword + number parser)
- Data is saved on the phone automatically — closing the app does not lose it

Note: on-device OCR reads printed/clear text best. On handwritten Hindi pages, check the filled cells once and edit if a digit looks off — every cell stays editable.

Signing: `debug.keystore.base64` at repo root keeps one fixed debug key across builds.
