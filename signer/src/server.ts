import express from 'express';
import fs from 'node:fs';
import https from 'node:https';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { config, type SignerConfig } from './config.js';
import { createEnokiClient, EnokiProviderError, EnokiUnconfiguredError } from './enoki.js';
import {
  anchorHash,
  type BatchSettlementOperation,
  createAccount,
  isConfigured,
  keypair,
  listChainAccounts,
  provisionTenantPolicy,
  readOnChainBalance,
  readTreasuryStatus,
  setPackageCapabilities,
  settleBatch,
  settleIssue,
  settleRedeem,
  settleExpire,
  SignerUnconfiguredError,
  suiClient,
} from './sui.js';
import { detectPackageCapabilities } from './readiness.js';
import { parseNonNegativeSafeInteger } from './validation.js';

function parseNonNegativeBigInt(value: unknown): bigint | null {
  if (typeof value === 'bigint') return value >= 0n ? value : null;
  if (typeof value === 'number') {
    return Number.isSafeInteger(value) && value >= 0 ? BigInt(value) : null;
  }
  if (typeof value === 'string' && /^\d+$/.test(value.trim())) {
    return BigInt(value.trim());
  }
  return null;
}

export interface SignerAppDeps {
  cfg?: SignerConfig;
  enokiClient?: ReturnType<typeof createEnokiClient>;
  readTreasury?: (enokiConfigured: boolean) => Promise<unknown>;
  listAccounts?: (tenantId?: string) => Promise<unknown>;
  runBatchSettlement?: (ops: ReadonlyArray<BatchSettlementOperation>) => Promise<unknown>;
  provisionPolicy?: (input: Parameters<typeof provisionTenantPolicy>[0]) => Promise<unknown>;
}

export function buildTlsServerOptions(
  cfg: Pick<SignerConfig, 'mtlsEnabled' | 'mtlsCertPath' | 'mtlsKeyPath' | 'mtlsCaPath'>,
  readFileFn: (filePath: string) => Buffer = (p) => fs.readFileSync(p),
): https.ServerOptions | null {
  if (!cfg.mtlsEnabled) {
    return null;
  }
  if (!cfg.mtlsCertPath.trim() || !cfg.mtlsKeyPath.trim() || !cfg.mtlsCaPath.trim()) {
    throw new Error('MTLS_CERT_PATH, MTLS_KEY_PATH, and MTLS_CA_PATH are required when MTLS_ENABLED=true');
  }
  return {
    cert: readFileFn(cfg.mtlsCertPath.trim()),
    key: readFileFn(cfg.mtlsKeyPath.trim()),
    ca: readFileFn(cfg.mtlsCaPath.trim()),
    requestCert: true,
    rejectUnauthorized: true,
  };
}

export function createSignerApp(deps: SignerAppDeps = {}) {
  const cfg = deps.cfg ?? config;
  const enoki = deps.enokiClient ?? createEnokiClient(cfg);
  const app = express();
  app.use(express.json({ limit: '256kb' }));

  app.get('/health', (_request, response) => {
    response.json({
      status: 'UP',
      configured: isConfigured,
      network: cfg.network,
      contractVersion: cfg.contractVersion,
      enokiConfigured: enoki.isConfigured(),
      mtlsEnabled: cfg.mtlsEnabled,
      address: keypair ? keypair.toSuiAddress() : null,
    });
  });

  app.use((request, response, next) => {
    if (request.header('X-Service-Token') !== cfg.serviceToken) {
      response.status(401).json({ error: 'Unauthorized' });
      return;
    }
    next();
  });

  app.get('/internal/balance', async (_request, response) => {
    try {
      response.json(await readOnChainBalance());
    } catch (error) {
      handleChainError(response, error, 'Failed to read Sui on-chain balance');
    }
  });

  app.get('/internal/accounts', async (request, response) => {
    const rawTenantId = typeof request.query.tenantId === 'string' ? request.query.tenantId.trim() : undefined;
    try {
      const result = deps.listAccounts
        ? await deps.listAccounts(rawTenantId || undefined)
        : await listChainAccounts(rawTenantId || undefined);
      response.json(result);
    } catch (error) {
      handleChainError(response, error, 'Failed to list Sui CreditAccount objects');
    }
  });

  app.get('/internal/treasury', async (_request, response) => {
    try {
      const result = deps.readTreasury
        ? await deps.readTreasury(enoki.isConfigured())
        : await readTreasuryStatus(enoki.isConfigured());
      response.json(result);
    } catch (error) {
      handleChainError(response, error, 'Failed to read Sui treasury status');
    }
  });

  app.post('/internal/anchor', async (request, response) => {
    const batchHash = request.body?.batchHash;
    const entryCount = parseNonNegativeSafeInteger(request.body?.entryCount ?? 0);
    if (typeof batchHash !== 'string' || !/^[0-9a-fA-F]{64}$/.test(batchHash)) {
      response.status(400).json({ error: 'batchHash must be a 64-char SHA-256 hex string' });
      return;
    }
    if (entryCount === null) {
      response.status(400).json({ error: 'entryCount must be a non-negative safe integer' });
      return;
    }

    try {
      response.json(await anchorHash(batchHash, entryCount));
    } catch (error) {
      handleChainError(response, error, 'Sui anchor transaction failed');
    }
  });

  app.post('/internal/accounts', async (request, response) => {
    const tenantId = request.body?.tenantId;
    const customerId = request.body?.customerId;
    const initialBalance = parseNonNegativeBigInt(request.body?.initialBalance ?? 0);
    const nextSequence = parseNonNegativeBigInt(request.body?.nextSequence ?? 0);
    if (typeof tenantId !== 'string' || !tenantId.trim() || typeof customerId !== 'string' || !customerId.trim()) {
      response.status(400).json({ error: 'tenantId and customerId are required' });
      return;
    }
    if (initialBalance === null || nextSequence === null) {
      response.status(400).json({ error: 'initialBalance and nextSequence must be non-negative safe integers' });
      return;
    }

    try {
      response.json(await createAccount(tenantId, customerId, initialBalance, nextSequence));
    } catch (error) {
      handleChainError(response, error, 'Sui create_account transaction failed');
    }
  });

  app.post('/internal/accounts/:accountObjectId/settle-issue', async (request, response) => {
    await handleSingleSettle(request, response, 'ISSUE');
  });

  app.post('/internal/accounts/:accountObjectId/settle-redeem', async (request, response) => {
    await handleSingleSettle(request, response, 'REDEEM');
  });

  app.post('/internal/accounts/:accountObjectId/settle-expire', async (request, response) => {
    await handleSingleSettle(request, response, 'EXPIRE');
  });

  app.post('/internal/settlements/batch', async (request, response) => {
    const rawOps = request.body?.operations;
    if (!Array.isArray(rawOps) || rawOps.length === 0 || rawOps.length > 50) {
      response.status(400).json({ error: 'operations must be a non-empty array of at most 50 items' });
      return;
    }

    const parsedOps: BatchSettlementOperation[] = [];
    for (const item of rawOps) {
      if (!item || typeof item !== 'object') {
        response.status(400).json({ error: 'Each operation must be an object' });
        return;
      }
      const accountObjectId = (item as Record<string, unknown>).accountObjectId;
      const actionRaw = (item as Record<string, unknown>).action;
      const amount = parseNonNegativeBigInt((item as Record<string, unknown>).amount);
      const expectedSeq = parseNonNegativeBigInt((item as Record<string, unknown>).expectedSeq);
      const eventId = (item as Record<string, unknown>).eventId;
      const tenantCapId = (item as Record<string, unknown>).tenantCapId;
      const tenantPolicyId = (item as Record<string, unknown>).tenantPolicyId;
      const action = typeof actionRaw === 'string' ? actionRaw.trim().toUpperCase() : '';

      if (
        typeof accountObjectId !== 'string' ||
        !/^0x[0-9a-fA-F]{64}$/.test(accountObjectId) ||
        (action !== 'ISSUE' && action !== 'REDEEM' && action !== 'EXPIRE') ||
        amount === null ||
        amount <= 0n ||
        expectedSeq === null ||
        typeof eventId !== 'string' ||
        !eventId.trim()
      ) {
        response.status(400).json({ error: 'Invalid operation in batch' });
        return;
      }
      parsedOps.push({
        accountObjectId,
        action,
        amount,
        expectedSeq,
        eventId,
        ...(typeof tenantCapId === 'string' && tenantCapId.trim() ? { tenantCapId: tenantCapId.trim() } : {}),
        ...(typeof tenantPolicyId === 'string' && tenantPolicyId.trim() ? { tenantPolicyId: tenantPolicyId.trim() } : {}),
      });
    }

    try {
      const result = deps.runBatchSettlement
        ? await deps.runBatchSettlement(parsedOps)
        : await settleBatch(parsedOps);
      response.json(result);
    } catch (error) {
      handleChainError(response, error, 'Sui batch PTB settlement failed');
    }
  });

  app.post('/internal/tenants/policy', async (request, response) => {
    const body = request.body ?? {};
    const tenantId = body.tenantId;
    const earnVndPerPoint = parseNonNegativeBigInt(body.earnVndPerPoint);
    const redeemValueVndPerPoint = parseNonNegativeBigInt(body.redeemValueVndPerPoint);
    const maxSingleIssue = parseNonNegativeBigInt(body.maxSingleIssue ?? 0);
    const expiryDays = parseNonNegativeBigInt(body.expiryDays ?? 365);
    const silverThreshold = parseNonNegativeBigInt(body.silverThreshold ?? 500);
    const goldThreshold = parseNonNegativeBigInt(body.goldThreshold ?? 2000);
    const silverMultiplierBps = parseNonNegativeBigInt(body.silverMultiplierBps ?? 12000);
    const goldMultiplierBps = parseNonNegativeBigInt(body.goldMultiplierBps ?? 15000);

    if (
      typeof tenantId !== 'string' || !tenantId.trim() ||
      earnVndPerPoint === null || earnVndPerPoint <= 0n ||
      redeemValueVndPerPoint === null || redeemValueVndPerPoint <= 0n ||
      maxSingleIssue === null ||
      expiryDays === null || expiryDays <= 0n ||
      silverThreshold === null || goldThreshold === null || goldThreshold < silverThreshold ||
      silverMultiplierBps === null || silverMultiplierBps < 10_000n ||
      goldMultiplierBps === null || goldMultiplierBps < silverMultiplierBps
    ) {
      response.status(400).json({ error: 'Invalid tenant policy parameters' });
      return;
    }

    try {
      const result = deps.provisionPolicy
        ? await deps.provisionPolicy({
            tenantId: tenantId.trim(),
            earnVndPerPoint,
            redeemValueVndPerPoint,
            maxSingleIssue,
            expiryDays,
            silverThreshold,
            goldThreshold,
            silverMultiplierBps,
            goldMultiplierBps,
          })
        : await provisionTenantPolicy({
            tenantId: tenantId.trim(),
            earnVndPerPoint,
            redeemValueVndPerPoint,
            maxSingleIssue,
            expiryDays,
            silverThreshold,
            goldThreshold,
            silverMultiplierBps,
            goldMultiplierBps,
          });
      response.json(result);
    } catch (error) {
      handleChainError(response, error, 'Sui tenant policy provisioning failed');
    }
  });

  app.post('/internal/enoki/sponsor', async (request, response) => {
    try {
      const sponsored = await enoki.sponsorTransaction({
        transactionBlockKindBytes: request.body?.transactionBlockKindBytes,
        sender: request.body?.sender,
        network: typeof request.body?.network === 'string' ? request.body.network : undefined,
        allowedMoveCallTargets: Array.isArray(request.body?.allowedMoveCallTargets) ? request.body.allowedMoveCallTargets : undefined,
        allowedAddresses: Array.isArray(request.body?.allowedAddresses) ? request.body.allowedAddresses : undefined,
      });
      response.json(sponsored);
    } catch (error) {
      if (error instanceof EnokiUnconfiguredError) {
        response.status(503).json({ error: error.message });
        return;
      }
      if (error instanceof EnokiProviderError) {
        response.status(error.statusCode).json({ error: error.message });
        return;
      }
      response.status(502).json({ error: 'Enoki sponsorship request failed' });
    }
  });

  app.post('/internal/enoki/execute', async (request, response) => {
    try {
      const executed = await enoki.executeSponsoredTransaction({
        digest: request.body?.digest,
        signature: request.body?.signature,
      });
      response.json(executed);
    } catch (error) {
      if (error instanceof EnokiUnconfiguredError) {
        response.status(503).json({ error: error.message });
        return;
      }
      if (error instanceof EnokiProviderError) {
        response.status(error.statusCode).json({ error: error.message });
        return;
      }
      response.status(502).json({ error: 'Enoki execution request failed' });
    }
  });

  app.use((error: unknown, _request: express.Request, response: express.Response, next: express.NextFunction) => {
    if (error instanceof SyntaxError && 'status' in error && error.status === 400) {
      response.status(400).json({ error: 'request body must be valid JSON' });
      return;
    }
    next(error);
  });

  return app;
}

async function handleSingleSettle(
  request: express.Request,
  response: express.Response,
  action: 'ISSUE' | 'REDEEM' | 'EXPIRE',
) {
  const accountObjectId = String(request.params.accountObjectId ?? '');
  const amount = parseNonNegativeBigInt(request.body?.amount);
  const expectedSeq = parseNonNegativeBigInt(request.body?.expectedSeq);
  const eventId = request.body?.eventId;
  if (
    !accountObjectId ||
    !/^0x[0-9a-fA-F]{64}$/.test(accountObjectId) ||
    amount === null ||
    amount <= 0n ||
    expectedSeq === null ||
    typeof eventId !== 'string' ||
    !eventId.trim()
  ) {
    response.status(400).json({ error: 'amount (>0), expectedSeq (>=0), and eventId are required' });
    return;
  }

  try {
    const result = action === 'ISSUE'
      ? await settleIssue(accountObjectId, amount, expectedSeq, eventId)
      : action === 'EXPIRE'
        ? await settleExpire(accountObjectId, amount, expectedSeq, eventId)
        : await settleRedeem(accountObjectId, amount, expectedSeq, eventId);
    response.json(result);
  } catch (error) {
    handleChainError(response, error, `Sui settle_${action.toLowerCase()} transaction failed`);
  }
}

function handleChainError(response: express.Response, error: unknown, fallbackMessage: string) {
  if (error instanceof SignerUnconfiguredError) {
    response.status(503).json({ error: error.message });
    return;
  }
  console.error(fallbackMessage, error instanceof Error ? error.message : 'unknown error');
  response.status(502).json({ error: fallbackMessage });
}

const isMainModule =
  typeof process.argv[1] === 'string' &&
  path.resolve(process.argv[1]) === path.resolve(fileURLToPath(import.meta.url));

if (isMainModule) {
  if (!isConfigured) {
    throw new Error('Signer requires a Sui key, v2 package ID, AdminCap ID, and service token before startup');
  }
  if (!config.serviceToken || config.serviceToken.toLowerCase().includes('replace')) {
    throw new Error('Signer requires a non-placeholder SERVICE_TOKEN before startup');
  }

  const tlsOptions = buildTlsServerOptions(config);

  const capabilities = await detectPackageCapabilities(name => suiClient.getMoveFunction({
    packageId: config.packageId, moduleName: config.moduleName, name,
  }));
  setPackageCapabilities(capabilities);
  if (!capabilities.hasSettleExpire) {
    console.warn('Configured Sui package lacks settle_expire; expiry settlement will fall back to settle_redeem until the updated Move package is published.');
  }

  const app = createSignerApp();
  if (tlsOptions) {
    https.createServer(tlsOptions, app).listen(config.port, () => {
      console.log(`Signer listening over mTLS on port ${config.port} (configured=${isConfigured})`);
    });
  } else {
    app.listen(config.port, () => {
      console.log(`Signer listening on port ${config.port} (configured=${isConfigured})`);
    });
  }
}
