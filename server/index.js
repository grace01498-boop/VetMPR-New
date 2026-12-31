'use strict';

/**
 * VetMPR Server-Side Gemini AI Proxy (Node.js 20+, zero external dependencies).
 *
 * Keeps GEMINI_API_KEY strictly on the server — NEVER inside the public GitHub
 * repo or Android APK. Deploy to Google Cloud Run (recommended), Render, or any
 * Node 20+ host with GEMINI_API_KEY configured as a secret/env var.
 *
 * Endpoints:
 *   GET  /health           -> service status (never exposes secrets)
 *   POST /v1/ai/verify     -> checks server Gemini connectivity
 *   POST /v1/ai/generate   -> forwards { contents, generationConfig, model? } with fallback chain
 */

const http = require('node:http');

const PORT = Number(process.env.PORT || 8080);
const GEMINI_API_KEY = String(process.env.GEMINI_API_KEY || '').trim();
const OPTIONAL_APP_TOKEN = String(process.env.APP_ACCESS_TOKEN || '').trim();
const MAX_BODY_BYTES = 12 * 1024 * 1024; // 12 MB max (high-res JPEG photo base64)
const RATE_LIMIT_WINDOW_MS = 60_000;
const RATE_LIMIT_MAX_REQ = Number(process.env.RATE_LIMIT_MAX_PER_MIN || 30);

const MODEL_CHAIN = [
  'gemini-3.8-flash',
  'gemini-3.6-flash',
  'gemini-3.5-flash-lite'
];

// Simple in-memory per-IP sliding window rate limiter
const ipBuckets = new Map();

function isRateLimited(ip) {
  const now = Date.now();
  let bucket = ipBuckets.get(ip);
  if (!bucket || now - bucket.start > RATE_LIMIT_WINDOW_MS) {
    bucket = { start: now, count: 0 };
    ipBuckets.set(ip, bucket);
  }
  bucket.count += 1;
  if (ipBuckets.size > 2000) {
    for (const [k, v] of ipBuckets.entries()) {
      if (now - v.start > RATE_LIMIT_WINDOW_MS) ipBuckets.delete(k);
    }
  }
  return bucket.count > RATE_LIMIT_MAX_REQ;
}

function sendJson(res, statusCode, payload) {
  const body = JSON.stringify(payload);
  res.writeHead(statusCode, {
    'Content-Type': 'application/json; charset=utf-8',
    'Cache-Control': 'no-store',
    'X-Content-Type-Options': 'nosniff',
    'Access-Control-Allow-Origin': '*',
    'Access-Control-Allow-Headers': 'Content-Type, X-App-Token',
    'Access-Control-Allow-Methods': 'GET, POST, OPTIONS'
  });
  res.end(body);
}

function readJsonBody(req) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let total = 0;
    req.on('data', (chunk) => {
      total += chunk.length;
      if (total > MAX_BODY_BYTES) {
        req.destroy();
        const err = new Error('Payload too large');
        err.statusCode = 413;
        reject(err);
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => {
      try {
        const raw = Buffer.concat(chunks).toString('utf8');
        resolve(raw ? JSON.parse(raw) : {});
      } catch (_e) {
        const err = new Error('Invalid JSON body');
        err.statusCode = 400;
        reject(err);
      }
    });
    req.on('error', reject);
  });
}

function authorized(req) {
  if (!OPTIONAL_APP_TOKEN) return true;
  const provided = String(req.headers['x-app-token'] || '').trim();
  if (provided.length !== OPTIONAL_APP_TOKEN.length) return false;
  let diff = 0;
  for (let i = 0; i < provided.length; i += 1) {
    diff |= provided.charCodeAt(i) ^ OPTIONAL_APP_TOKEN.charCodeAt(i);
  }
  return diff === 0;
}

async function callGeminiWithFallback(payload, requestedModel) {
  if (!GEMINI_API_KEY) {
    const err = new Error('Server GEMINI_API_KEY is not configured');
    err.statusCode = 503;
    throw err;
  }
  const chain = requestedModel && MODEL_CHAIN.includes(requestedModel)
    ? [requestedModel, ...MODEL_CHAIN.filter((m) => m !== requestedModel)]
    : MODEL_CHAIN;

  const forwardBody = JSON.stringify({
    contents: payload.contents,
    generationConfig: payload.generationConfig || {
      responseMimeType: 'application/json',
      thinkingConfig: { thinkingLevel: 'MEDIUM' }
    }
  });

  let lastStatus = 502;
  let lastText = '';
  for (let i = 0; i < chain.length; i += 1) {
    const model = chain[i];
    const url = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(model)}:generateContent`;
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 85_000);
    try {
      const resp = await fetch(url, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'x-goog-api-key': GEMINI_API_KEY
        },
        body: forwardBody,
        signal: controller.signal
      });
      const text = await resp.text();
      clearTimeout(timer);
      if (resp.ok) {
        return { model, rawText: text };
      }
      lastStatus = resp.status;
      lastText = text.slice(0, 400);
      if (![404, 429, 500, 502, 503, 504].includes(resp.status)) {
        break;
      }
    } catch (err) {
      clearTimeout(timer);
      lastStatus = err.name === 'AbortError' ? 504 : 502;
      lastText = String(err.message || 'Upstream error').slice(0, 300);
    }
  }
  const outErr = new Error(lastText || 'Gemini upstream request failed');
  outErr.statusCode = lastStatus;
  throw outErr;
}

const server = http.createServer(async (req, res) => {
  if (req.method === 'OPTIONS') {
    res.writeHead(204, {
      'Access-Control-Allow-Origin': '*',
      'Access-Control-Allow-Headers': 'Content-Type, X-App-Token',
      'Access-Control-Allow-Methods': 'GET, POST, OPTIONS'
    });
    res.end();
    return;
  }

  const urlPath = (req.url || '/').split('?')[0];
  const clientIp = String(req.headers['x-forwarded-for'] || req.socket.remoteAddress || 'unknown').split(',')[0].trim();

  if (req.method === 'GET' && urlPath === '/health') {
    sendJson(res, 200, {
      ok: true,
      service: 'vetmpr-ai-proxy',
      keyConfigured: GEMINI_API_KEY.length > 0,
      models: MODEL_CHAIN
    });
    return;
  }

  if (!authorized(req)) {
    sendJson(res, 401, { error: 'Unauthorized app token' });
    return;
  }

  if (isRateLimited(clientIp)) {
    sendJson(res, 429, { error: 'Rate limit exceeded. Please retry in a minute.' });
    return;
  }

  if (req.method === 'POST' && urlPath === '/v1/ai/verify') {
    try {
      const result = await callGeminiWithFallback({
        contents: [{ role: 'user', parts: [{ text: 'Reply with ONLY valid JSON: {"ok":true}' }] }],
        generationConfig: {
          responseMimeType: 'application/json',
          thinkingConfig: { thinkingLevel: 'LOW' }
        }
      });
      sendJson(res, 200, { ok: true, model: result.model });
    } catch (err) {
      sendJson(res, err.statusCode || 502, { ok: false, error: err.message });
    }
    return;
  }

  if (req.method === 'POST' && urlPath === '/v1/ai/generate') {
    try {
      const body = await readJsonBody(req);
      if (!Array.isArray(body.contents) || body.contents.length === 0) {
        sendJson(res, 400, { error: 'Missing contents array' });
        return;
      }
      const result = await callGeminiWithFallback(body, body.model);
      res.writeHead(200, {
        'Content-Type': 'application/json; charset=utf-8',
        'X-Model-Used': result.model,
        'Cache-Control': 'no-store',
        'X-Content-Type-Options': 'nosniff',
        'Access-Control-Allow-Origin': '*'
      });
      res.end(result.rawText);
    } catch (err) {
      sendJson(res, err.statusCode || 502, { error: err.message });
    }
    return;
  }

  sendJson(res, 404, { error: 'Not found' });
});

server.listen(PORT, '0.0.0.0', () => {
  console.log(`[vetmpr-ai-proxy] listening on :${PORT} (keyConfigured=${GEMINI_API_KEY.length > 0})`);
});
