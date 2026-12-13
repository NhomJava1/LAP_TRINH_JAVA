import * as fs from 'node:fs';
import * as path from 'node:path';
import { fileURLToPath } from 'node:url';

export function loadRootEnv(fromImportMetaUrl: string = import.meta.url): Record<string, string> {
  const envPath = path.resolve(path.dirname(fileURLToPath(fromImportMetaUrl)), '..', '..', '.env');
  if (!fs.existsSync(envPath)) return {};
  const parsed: Record<string, string> = {};
  for (const rawLine of fs.readFileSync(envPath, 'utf8').split(/\r?\n/)) {
    const line = rawLine.trim();
    if (!line || line.startsWith('#')) continue;
    const eqIdx = line.indexOf('=');
    if (eqIdx <= 0) continue;
    const key = line.slice(0, eqIdx).trim();
    const val = line.slice(eqIdx + 1).trim().replace(/^(['"])(.*)\1$/, '$2');
    parsed[key] = val;
  }
  return parsed;
}

export function resolveDemoBaseUrl(): string {
  return (process.env.OCTAPOINT_BASE_URL ?? 'http://127.0.0.1:8080').replace(/\/+$/, '');
}

export function resolveDemoAdminCredentials(rootEnv: Record<string, string>) {
  return {
    email:
      process.env.OCTAPOINT_ADMIN_EMAIL ??
      process.env.DEFAULT_ADMIN_EMAIL ??
      rootEnv.OCTAPOINT_ADMIN_EMAIL ??
      rootEnv.DEFAULT_ADMIN_EMAIL ??
      'admin@octapoint.io',
    password:
      process.env.OCTAPOINT_ADMIN_PASSWORD ??
      process.env.DEFAULT_ADMIN_PASSWORD ??
      rootEnv.OCTAPOINT_ADMIN_PASSWORD ??
      rootEnv.DEFAULT_ADMIN_PASSWORD ??
      'admin123',
  };
}
