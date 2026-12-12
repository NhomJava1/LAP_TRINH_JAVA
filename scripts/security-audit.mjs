#!/usr/bin/env node
/**
 * Safe pre-deploy security smoke audit.
 * Read-only by default. Run only against an environment you own.
 */
import { execFileSync } from 'node:child_process';
import { readFile, writeFile } from 'node:fs/promises';

const args = new Map();
for (let i = 2; i < process.argv.length; i += 1) {
  const [key, value] = process.argv[i].split('=', 2);
  args.set(key, value ?? 'true');
}
const baseUrl = (args.get('--target') ?? process.env.AUDIT_TARGET ?? 'http://localhost:8080').replace(/\/$/, '');
const reportPath = args.get('--report') ?? 'security-audit-report.json';
const timeoutMs = Number(args.get('--timeout') ?? 5000);
const results = [];

function add(id, status, detail, evidence = '') {
  results.push({ id, status, detail, evidence });
}

async function request(path, options = {}) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const response = await fetch(`${baseUrl}${path}`, {
      redirect: 'manual',
      ...options,
      signal: controller.signal,
      headers: { 'User-Agent': 'OctaPoint-SafeSecurityAudit/1.0', ...(options.headers ?? {}) },
    });
    const body = await response.text();
    return { response, body };
  } finally { clearTimeout(timer); }
}

async function checkHealth() {
  for (const path of ['/actuator/health', '/health', '/api/health']) {
    try {
      const { response, body } = await request(path);
      if (response.ok) { add('availability', 'PASS', `Health endpoint responds at ${path}`); return; }
    } catch { /* try next candidate */ }
  }
  add('availability', 'WARN', 'No standard health endpoint responded. Verify target and deployment health checks.');
}

async function checkHeaders() {
  try {
    const { response } = await request('/');
    const h = response.headers;
    const required = ['x-content-type-options', 'x-frame-options', 'content-security-policy', 'referrer-policy'];
    const missing = required.filter((name) => !h.get(name));
    add('http-security-headers', missing.length ? 'WARN' : 'PASS', missing.length ? `Missing: ${missing.join(', ')}` : 'Core security headers present');
    const server = h.get('server');
    if (server) add('server-disclosure', 'WARN', 'Server header discloses implementation details', server);
  } catch (error) { add('http-security-headers', 'WARN', `Target unavailable: ${error.message}`); }
}

async function checkUnauthenticatedAccess() {
  const candidates = [
    '/api/portal/dashboard',
    '/api/admin/dashboard',
    '/api/merchant/v1/credits/balance',
    '/api/v1/credits/balance',
    '/api/customer/wallet',
    '/api/portal/me',
    '/api/portal/tenants',
    '/api/admin/users',
    '/api/merchant/balance',
    '/api/ledger',
  ];
  let checked = 0;
  for (const path of candidates) {
    try {
      const { response } = await request(path);
      if (response.status !== 404) {
        checked += 1;
        add(`auth-${path}`, [401, 403].includes(response.status) ? 'PASS' : 'FAIL', `Unauthenticated response: HTTP ${response.status}`);
      }
    } catch (error) { add(`auth-${path}`, 'WARN', error.message); }
  }
  if (!checked) add('auth-coverage', 'WARN', 'No known protected endpoint was discovered. Review OpenAPI routes manually.');
}

async function checkPathSanitization() {
  for (const path of ['/api/%2e%2e/%2e%2e/etc/passwd', '/api/..%2f..%2fetc%2fpasswd', '/api/%252e%252e%252f']) {
    try {
      const { response, body } = await request(path);
      const leaked = /root:.*:0:0|BEGIN (RSA|OPENSSH) PRIVATE KEY/i.test(body);
      add(`path-sanitizer-${path}`, leaked ? 'FAIL' : 'PASS', `Response: HTTP ${response.status}`, leaked ? 'Possible file disclosure' : '');
    } catch (error) { add('path-sanitizer', 'WARN', error.message); }
  }
}

async function checkCors() {
  try {
    const { response } = await request('/', { headers: { Origin: 'https://audit-invalid-origin.example' } });
    const allow = response.headers.get('access-control-allow-origin');
    add('cors', allow === '*' ? 'FAIL' : 'PASS', allow ? `Unexpected origin allowed: ${allow}` : 'No wildcard CORS response');
  } catch (error) { add('cors', 'WARN', error.message); }
}

async function checkOpenApi() {
  for (const path of ['/v3/api-docs', '/api-docs', '/openapi.json']) {
    try {
      const { response, body } = await request(path);
      if (response.ok && body.trim().startsWith('{')) {
        const document = JSON.parse(body);
        const paths = Object.keys(document.paths ?? {});
        const sensitive = paths.filter((p) => /admin|auth|webhook|sign|secret|token/i.test(p));
        add('openapi-exposure', 'INFO', `OpenAPI is public with ${paths.length} routes and ${sensitive.length} sensitive-looking routes`, sensitive.join(', '));
        return;
      }
    } catch { /* continue */ }
  }
  add('openapi-exposure', 'INFO', 'OpenAPI document was not publicly exposed');
}

async function checkStaticSecrets() {
  let envTrackedInGit = false;
  try {
    execFileSync('git', ['ls-files', '--error-unmatch', '.env'], { stdio: 'ignore' });
    envTrackedInGit = true;
  } catch {
    envTrackedInGit = false;
  }
  add(
    'secrets-.env',
    envTrackedInGit ? 'FAIL' : 'PASS',
    envTrackedInGit
      ? '.env is tracked by Git! Untrack it immediately.'
      : 'Local .env is untracked/gitignored (not committed to Git)'
  );

  const sensitiveKeyPattern = /^(?:.*(?:PRIVATE_KEY|JWT_SECRET|API_KEY_MASTER_KEY|STRIPE_SECRET_KEY|STRIPE_WEBHOOK_SECRET|ENOKI_API_KEY|CLIENT_SECRET))$/;
  const realPrefixPattern = /^(?:sk_live_|sk_test_|whsec_|suiprivkey1)/i;
  const examplePlaceholderPattern = /^(?:change-me|replace-with|<.+>)/i;

  try {
    const envExampleText = await readFile('.env.example', 'utf8');
    const hits = [];
    for (const rawLine of envExampleText.split(/\r?\n/)) {
      const line = rawLine.trim();
      if (!line || line.startsWith('#')) continue;
      const eqIdx = line.indexOf('=');
      if (eqIdx === -1) continue;
      const key = line.slice(0, eqIdx).trim();
      const val = line.slice(eqIdx + 1).trim();
      if (!val || /^\$\{.+\}$/.test(val)) continue;
      if (sensitiveKeyPattern.test(key)) {
        if (realPrefixPattern.test(val) || !examplePlaceholderPattern.test(val)) {
          hits.push(key);
        }
      }
    }
    add('secrets-.env.example', hits.length ? 'FAIL' : 'PASS', hits.length ? `Potential hard-coded secret found: ${hits.join(', ')}` : 'No obvious hard-coded secret pattern');
  } catch {
    add('secrets-.env.example', 'INFO', 'File not present');
  }

  const composePatterns = [
    /PRIVATE_KEY[ \t]*[:=](?!\?)[ \t]*(?!\$\{)[^$\r\n\s][^\r\n]*/i,
    /JWT_SECRET[ \t]*[:=](?!\?)[ \t]*(?!\$\{)[^\r\n\s][^\r\n]*/i,
    /API_KEY_MASTER_KEY[ \t]*[:=](?!\?)[ \t]*(?!\$\{)[^\r\n\s][^\r\n]*/i,
  ];
  try {
    const text = await readFile('docker-compose.yml', 'utf8');
    const hits = composePatterns.filter((pattern) => pattern.test(text)).map(String);
    add('secrets-docker-compose.yml', hits.length ? 'FAIL' : 'PASS', hits.length ? 'Potential hard-coded secret found' : 'No obvious hard-coded secret pattern');
  } catch {
    add('secrets-docker-compose.yml', 'INFO', 'File not present');
  }
}

await checkHealth();
await checkHeaders();
await checkUnauthenticatedAccess();
await checkPathSanitization();
await checkCors();
await checkOpenApi();
await checkStaticSecrets();

const summary = { target: baseUrl, generatedAt: new Date().toISOString(), results, counts: results.reduce((a, r) => ({ ...a, [r.status]: (a[r.status] ?? 0) + 1 }), {}) };
await writeFile(reportPath, `${JSON.stringify(summary, null, 2)}\n`);
for (const item of results) console.log(`[${item.status}] ${item.id} - ${item.detail}`);
console.log(`\nReport written to ${reportPath}`);
if ((summary.counts.FAIL ?? 0) > 0) process.exitCode = 2;
