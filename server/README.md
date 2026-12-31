# VetMPR Server-Side AI Proxy

This tiny zero-dependency Node.js 20+ server keeps your **`GEMINI_API_KEY` strictly on the server** so:
- Your public GitHub repo and Android APK **never contain any API key**.
- Every user who installs the APK gets automatic AI photo scanning across all 4 proformas (**1. Treatment, 2. Vaccination, 3. Conventional, 4. Sex Sorted**) **without ever entering an API key**.

## 1. Deploy to Google Cloud Run (Recommended)
```bash
gcloud run deploy vetmpr-ai-proxy \
  --source ./server \
  --region us-east1 \
  --allow-unauthenticated \
  --set-env-vars GEMINI_API_KEY="YOUR_GEMINI_API_KEY"
```
(For production, store `GEMINI_API_KEY` in Google Secret Manager and mount it via `--set-secrets`.)

## 2. Connect the Proxy URL to the Android APK (1 time)
1. Copy the deployed HTTPS URL (e.g. `https://vetmpr-ai-proxy-xxxxx.a.run.app`).
2. Add it as a GitHub Repository Secret named **`AI_PROXY_URL`** (Settings → Secrets and variables → Actions).
3. Every future APK built by GitHub Actions automatically connects to the server — **zero key entry on user phones!**

Or, inside the app (⚙ AI Settings), paste the Server Proxy URL once and tap **Save Server URL**.

## Endpoints
- `GET /health` — status check (`keyConfigured: true/false`)
- `POST /v1/ai/verify` — checks server connectivity to Gemini
- `POST /v1/ai/generate` — runs Gemini 3.8 Flash → 3.6 Flash → 3.5 Flash-Lite fallback chain
