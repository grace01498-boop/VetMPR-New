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

## v1.6 (rough page + archive)
- Rough-page Hindi parser: write/speak/photograph plain lines like
  "गाय इलाज 120, भैंस 80 / मालिक SC 40, OBC 60 / गिर सीमन उपयोग 40, बकाया 160"
  and the app fills the correct blocks of all 4 proformas; totals and net
  balance are auto-calculated. OBC goes to OTH (Treatment/Vaccination) or
  Gen (Breeding); owners default to Male unless महिला is written; breed
  semen defaults to Conventional unless "sex sorted" is written. Every
  assumption is shown in the Review dialog before Apply.
- Month archive: exporting a PDF auto-saves that month in the app.
  The archive card lists saved months (open/delete) and exports a Yearly
  Cumulative PDF (April–March, separate format with month-wise summary page
  + 4 cumulative proformas). Clear-data does not delete the archive.
