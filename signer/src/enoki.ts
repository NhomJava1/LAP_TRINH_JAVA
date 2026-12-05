export class EnokiUnconfiguredError extends Error {
  constructor(message = 'Enoki API key is not configured') {
    super(message);
    this.name = 'EnokiUnconfiguredError';
  }
}

export class EnokiProviderError extends Error {
  constructor(
    message: string,
    public readonly statusCode: number = 502,
  ) {
    super(message);
    this.name = 'EnokiProviderError';
  }
}

export interface EnokiSponsorRequest {
  transactionBlockKindBytes: string;
  sender: string;
  network?: string;
  allowedMoveCallTargets?: string[];
  allowedAddresses?: string[];
}

export interface EnokiSponsorResponse {
  digest: string;
  bytes: string;
}

export interface EnokiExecuteRequest {
  digest: string;
  signature: string;
}

export interface EnokiConfig {
  enokiApiKey: string;
  enokiBaseUrl: string;
  network: string;
}

function isRealSecret(value: string): boolean {
  const normalized = value.trim().toLowerCase();
  return normalized.length > 0 && !normalized.includes('replace') && !normalized.includes('placeholder');
}

export function createEnokiClient(
  cfg: EnokiConfig,
  fetchImpl: typeof fetch = fetch,
) {
  const baseUrl = cfg.enokiBaseUrl.replace(/\/+$/, '');

  function isConfigured(): boolean {
    return isRealSecret(cfg.enokiApiKey);
  }

  function getStatus() {
    const configured = isConfigured();
    return {
      configured,
      network: cfg.network,
      provider: configured ? ('ENOKI' as const) : ('SIGNER_DIRECT' as const),
    };
  }

  function requireApiKey(): string {
    if (!isConfigured()) {
      throw new EnokiUnconfiguredError();
    }
    return cfg.enokiApiKey.trim();
  }

  async function sponsorTransaction(input: EnokiSponsorRequest): Promise<EnokiSponsorResponse> {
    const apiKey = requireApiKey();
    if (!input.transactionBlockKindBytes || !input.transactionBlockKindBytes.trim()) {
      throw new EnokiProviderError('transactionBlockKindBytes is required', 400);
    }
    if (!input.sender || !input.sender.trim()) {
      throw new EnokiProviderError('sender is required', 400);
    }

    const res = await fetchImpl(`${baseUrl}/v1/transaction-blocks/sponsor`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${apiKey}`,
      },
      body: JSON.stringify({
        network: input.network ?? cfg.network,
        transactionBlockKindBytes: input.transactionBlockKindBytes.trim(),
        sender: input.sender.trim(),
        ...(input.allowedMoveCallTargets?.length ? { allowedMoveCallTargets: input.allowedMoveCallTargets } : {}),
        ...(input.allowedAddresses?.length ? { allowedAddresses: input.allowedAddresses } : {}),
      }),
    });

    const data = await safeJson(res);
    if (!res.ok) {
      throw new EnokiProviderError(extractError(data, `Enoki sponsor HTTP ${res.status}`), res.status >= 500 ? 502 : res.status);
    }
    const payload = (data && typeof data === 'object' && 'data' in data ? (data as { data: Record<string, unknown> }).data : data) as Record<string, unknown> | null;
    const digest = typeof payload?.digest === 'string' ? payload.digest : '';
    const bytes = typeof payload?.bytes === 'string' ? payload.bytes : '';
    if (!digest || !bytes) {
      throw new EnokiProviderError('Enoki sponsor response missing digest or bytes', 502);
    }
    return { digest, bytes };
  }

  async function executeSponsoredTransaction(input: EnokiExecuteRequest): Promise<{ digest: string }> {
    const apiKey = requireApiKey();
    if (!input.digest || !input.digest.trim() || !input.signature || !input.signature.trim()) {
      throw new EnokiProviderError('digest and signature are required', 400);
    }

    const res = await fetchImpl(`${baseUrl}/v1/transaction-blocks/sponsor/${encodeURIComponent(input.digest.trim())}`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${apiKey}`,
      },
      body: JSON.stringify({ signature: input.signature.trim() }),
    });

    const data = await safeJson(res);
    if (!res.ok) {
      throw new EnokiProviderError(extractError(data, `Enoki execute HTTP ${res.status}`), res.status >= 500 ? 502 : res.status);
    }
    const payload = (data && typeof data === 'object' && 'data' in data ? (data as { data: Record<string, unknown> }).data : data) as Record<string, unknown> | null;
    const digest = typeof payload?.digest === 'string' ? payload.digest : input.digest.trim();
    return { digest };
  }

  return {
    isConfigured,
    getStatus,
    sponsorTransaction,
    executeSponsoredTransaction,
  };
}

async function safeJson(res: Response): Promise<unknown> {
  const text = await res.text();
  if (!text) return null;
  try {
    return JSON.parse(text) as unknown;
  } catch {
    return text;
  }
}

function extractError(data: unknown, fallback: string): string {
  if (data && typeof data === 'object') {
    const obj = data as Record<string, unknown>;
    if (typeof obj.message === 'string' && obj.message.trim()) return obj.message;
    if (typeof obj.error === 'string' && obj.error.trim()) return obj.error;
  }
  return fallback;
}
