import 'dotenv/config';

const contractVersion = (process.env.SUI_CONTRACT_VERSION ?? 'v2').trim().toLowerCase();

export interface SignerConfig {
  port: number;
  rpcUrl: string;
  privateKey: string;
  packageId: string;
  moduleName: string;
  adminCapId: string;
  contractVersion: string;
  serviceToken: string;
}

export const config: SignerConfig = {
  port: Number(process.env.PORT ?? 3001),
  rpcUrl: process.env.SUI_RPC_URL ?? 'https://fullnode.testnet.sui.io:443',
  privateKey: process.env.SUI_PRIVATE_KEY ?? '',
  packageId: process.env.SUI_PACKAGE_ID ?? '',
  moduleName: process.env.SUI_MODULE_NAME ?? 'octapoint',
  adminCapId: process.env.SUI_ADMIN_CAP_ID ?? '',
  contractVersion,
  serviceToken: process.env.SERVICE_TOKEN ?? 'replace-with-random-internal-token',
};
