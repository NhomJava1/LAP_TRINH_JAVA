import 'dotenv/config';

const contractVersion = (process.env.SUI_CONTRACT_VERSION ?? 'v1').trim().toLowerCase();

function parseBooleanFlag(envValue: string | undefined, defaultValue: boolean): boolean {
  if (envValue === undefined || envValue.trim() === '') {
    return defaultValue;
  }
  return envValue.trim().toLowerCase() === 'true';
}

export interface SignerConfig {
  port: number;
  rpcUrl: string;
  privateKey: string;
  packageId: string;
  moduleName: string;
  adminCapId: string;
  balanceId: string;
  contractVersion: string;
  redeemEnabled: boolean;
  anchorEnabled: boolean;
  serviceToken: string;
}

export const config: SignerConfig = {
  port: Number(process.env.PORT ?? 3001),
  rpcUrl: process.env.SUI_RPC_URL ?? 'https://fullnode.testnet.sui.io:443',
  privateKey: process.env.SUI_PRIVATE_KEY ?? '',
  packageId: process.env.SUI_PACKAGE_ID ?? '',
  moduleName: process.env.SUI_MODULE_NAME ?? 'octapoint',
  adminCapId: process.env.SUI_ADMIN_CAP_ID ?? '',
  balanceId: process.env.SUI_BALANCE_ID ?? '',
  contractVersion,
  redeemEnabled: parseBooleanFlag(process.env.SUI_REDEEM_ENABLED, contractVersion !== 'v0'),
  anchorEnabled: parseBooleanFlag(process.env.SUI_ANCHOR_ENABLED, contractVersion !== 'v0'),
  serviceToken: process.env.SERVICE_TOKEN ?? 'replace-with-random-internal-token',
};
