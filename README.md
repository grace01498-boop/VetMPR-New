# Vet MPR (2025-26) — NEW app

Fresh Kotlin + Compose Android app (package `com.vetmpr.mpr`). Installs alongside the old app — no uninstall needed.

- 4 official sheets: Treatment, Sex Sorted AI, Conventional AI, Vaccination (same cell IDs as the old app)
- Month picker (Jan–Dec), Date picker 1950–2100
- No Google login, no Firebase — opens straight to Home
- AI photo scanner (gallery + camera): Treatment data → Treatment sheet, Sex Sorted → Sex Sorted, Conventional → Conventional, Vaccination → Vaccination (personal Google Gemini direct REST, model gemini-3.8-flash → fallback gemini-2.5-flash). Paste your Gemini API key once at the top of the scanner card (aistudio.google.com) and tap Save.
- Voice input (Hindi): speak the numbers, the app fills the right sheet
- Data is saved on the phone automatically — closing the app does not lose it

Signing: `debug.keystore.base64` at repo root keeps one fixed debug key across builds.
