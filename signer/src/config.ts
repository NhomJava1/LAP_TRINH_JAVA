import 'dotenv/config';

const contractVersion = (process.env.SUI_CONTRACT_VERSION ?? 'v2').trim().toLowerCase();

export interface SignerConfig {
  port: number;
  network: string;
  rpcUrl: string;
  privateKey: string;
  packageId: string;
  moduleName: string;
  adminCapId: string;
  contractVersion: string;
  serviceToken: string;
  enokiApiKey: string;
  enokiBaseUrl: string;
  mtlsEnabled: boolean;
  mtlsCertPath: string;
  mtlsKeyPath: string;
  mtlsCaPath: string;
}

export const config: SignerConfig = {
  port: Number(process.env.PORT ?? 3001),
  network: (process.env.SUI_NETWORK ?? 'testnet').trim().toLowerCase(),
  rpcUrl: process.env.SUI_RPC_URL ?? 'https://fullnode.testnet.sui.io:443',
  privateKey: process.env.SUI_PRIVATE_KEY ?? '',
  packageId: process.env.SUI_PACKAGE_ID ?? '',
  moduleName: process.env.SUI_MODULE_NAME ?? 'octapoint',
  adminCapId: process.env.SUI_ADMIN_CAP_ID ?? '',
  contractVersion,
  serviceToken: process.env.SERVICE_TOKEN ?? 'replace-with-random-internal-token',
  enokiApiKey: process.env.ENOKI_API_KEY ?? '',
  enokiBaseUrl: (process.env.ENOKI_BASE_URL ?? 'https://api.enoki.mystenlabs.com').replace(/\/+$/, ''),
  mtlsEnabled: (process.env.MTLS_ENABLED ?? 'false').trim().toLowerCase() === 'true',
  mtlsCertPath: process.env.MTLS_CERT_PATH ?? '',
  mtlsKeyPath: process.env.MTLS_KEY_PATH ?? '',
  mtlsCaPath: process.env.MTLS_CA_PATH ?? '',
};
