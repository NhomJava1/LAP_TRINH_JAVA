import express from 'express';
import { config } from './config.js';
import {
  anchorHash,
  createAccount,
  isConfigured,
  keypair,
  readOnChainBalance,
  settleIssue,
  settleRedeem,
  SignerUnconfiguredError,
  suiClient,
} from './sui.js';
import { verifyContractFunctions } from './readiness.js';
import { parseNonNegativeSafeInteger } from './validation.js';

const app = express();
app.use(express.json({ limit: '64kb' }));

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

app.get('/health', (_request, response) => {
  response.json({
    status: 'UP',
    configured: isConfigured,
    contractVersion: config.contractVersion,
    address: keypair ? keypair.toSuiAddress() : null,
  });
});

app.use((request, response, next) => {
  if (request.header('X-Service-Token') !== config.serviceToken) {
    response.status(401).json({ error: 'Unauthorized' });
    return;
  }
  next();
});

app.get('/internal/balance', async (_request, response) => {
  try {
    response.json(await readOnChainBalance());
  } catch (error) {
    if (error instanceof SignerUnconfiguredError) {
      response.status(503).json({ error: error.message });
      return;
    }
    console.error('Sui readOnChainBalance failed', error instanceof Error ? error.message : 'unknown error');
    response.status(502).json({ error: 'Failed to read Sui on-chain balance' });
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
    if (error instanceof SignerUnconfiguredError) {
      response.status(503).json({ error: error.message });
      return;
    }
    console.error('Sui anchor failed', error instanceof Error ? error.message : 'unknown error');
    response.status(502).json({ error: 'Sui anchor transaction failed' });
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
    if (error instanceof SignerUnconfiguredError) {
      response.status(503).json({ error: error.message });
      return;
    }
    console.error('Sui create_account failed', error instanceof Error ? error.message : 'unknown error');
    response.status(502).json({ error: 'Sui create_account transaction failed' });
  }
});

app.post('/internal/accounts/:accountObjectId/settle-issue', async (request, response) => {
  const accountObjectId = request.params.accountObjectId;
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
    response.json(await settleIssue(accountObjectId, amount, expectedSeq, eventId));
  } catch (error) {
    if (error instanceof SignerUnconfiguredError) {
      response.status(503).json({ error: error.message });
      return;
    }
    console.error('Sui settle_issue failed', error instanceof Error ? error.message : 'unknown error');
    response.status(502).json({ error: 'Sui settle_issue transaction failed' });
  }
});

app.post('/internal/accounts/:accountObjectId/settle-redeem', async (request, response) => {
  const accountObjectId = request.params.accountObjectId;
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
    response.json(await settleRedeem(accountObjectId, amount, expectedSeq, eventId));
  } catch (error) {
    if (error instanceof SignerUnconfiguredError) {
      response.status(503).json({ error: error.message });
      return;
    }
    console.error('Sui settle_redeem failed', error instanceof Error ? error.message : 'unknown error');
    response.status(502).json({ error: 'Sui settle_redeem transaction failed' });
  }
});

app.use((error: unknown, _request: express.Request, response: express.Response, next: express.NextFunction) => {
  if (error instanceof SyntaxError && 'status' in error && error.status === 400) {
    response.status(400).json({ error: 'request body must be valid JSON' });
    return;
  }
  next(error);
});

if (!isConfigured) {
  throw new Error('Signer requires a Sui key, v2 package ID, AdminCap ID, and service token before startup');
}
if (!config.serviceToken || config.serviceToken.toLowerCase().includes('replace')) {
  throw new Error('Signer requires a non-placeholder SERVICE_TOKEN before startup');
}

await verifyContractFunctions(name => suiClient.getMoveFunction({
  packageId: config.packageId, moduleName: config.moduleName, name,
}));

app.listen(config.port, () => {
  console.log(`Signer listening on port ${config.port} (configured=${isConfigured})`);
});
