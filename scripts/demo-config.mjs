import { readFileSync } from 'node:fs';
import { parseEnv } from 'node:util';

export function readDemoConfig(path = '.env') {
  return parseEnv(readFileSync(path, 'utf8'));
}
if (process.argv[1]?.endsWith('demo-config.mjs')) {
  const env = readDemoConfig(process.argv[2]);
  for (const key of ['POSTGRES_DB', 'POSTGRES_USER', 'POSTGRES_PASSWORD', 'API_KEY_MASTER_KEY',
    'API_KEY_ADMIN_TOKEN', 'JWT_SECRET', 'DEFAULT_ADMIN_EMAIL', 'DEFAULT_ADMIN_PASSWORD',
    'SIGNER_SERVICE_TOKEN', 'SUI_PRIVATE_KEY', 'SUI_PACKAGE_ID', 'SUI_ADMIN_CAP_ID']) {
    if (!env[key]) throw new Error(`Configure ${key} in .env`);
  }
  if (!/^[a-z][a-z0-9_]{0,62}$/.test(env.POSTGRES_DB)) throw new Error('Invalid database name');
  if (!/^[a-z][a-z0-9_]{0,62}$/.test(env.POSTGRES_USER)) throw new Error('Invalid database user');
  if (!/^0x[0-9a-f]{64}$/i.test(env.SUI_PACKAGE_ID) || !/^0x[0-9a-f]{64}$/i.test(env.SUI_ADMIN_CAP_ID)) {
    throw new Error('Configure published Sui v2 package and AdminCap IDs in .env');
  }
  console.log(JSON.stringify({ database: env.POSTGRES_DB, user: env.POSTGRES_USER }));
}
