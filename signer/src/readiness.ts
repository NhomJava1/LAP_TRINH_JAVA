export const REQUIRED_FUNCTIONS = [
  'create_credit_account', 'settle_issue', 'settle_redeem', 'settle_expire', 'anchor_accounts_hash',
] as const;

export const CORE_REQUIRED_FUNCTIONS = [
  'create_credit_account', 'settle_issue', 'settle_redeem', 'anchor_accounts_hash',
] as const;

export interface PackageCapabilities {
  hasSettleExpire: boolean;
  hasTenantPolicy: boolean;
}

export async function verifyContractFunctions(
  lookup: (name: string) => Promise<unknown>,
): Promise<void> {
  for (const name of REQUIRED_FUNCTIONS) {
    try {
      await lookup(name);
    } catch {
      throw new Error(`Configured Sui package is unavailable or incompatible: ${name}`);
    }
  }
}

async function probeFunction(
  lookup: (name: string) => Promise<unknown>,
  name: string,
): Promise<boolean> {
  try {
    await lookup(name);
    return true;
  } catch {
    return false;
  }
}

export async function detectPackageCapabilities(
  lookup: (name: string) => Promise<unknown>,
): Promise<PackageCapabilities> {
  for (const name of CORE_REQUIRED_FUNCTIONS) {
    try {
      await lookup(name);
    } catch {
      throw new Error(`Configured Sui package is unavailable or incompatible: ${name}`);
    }
  }
  const hasSettleExpire = await probeFunction(lookup, 'settle_expire');
  const [hasCap, hasPolicy] = await Promise.all([
    probeFunction(lookup, 'create_tenant_cap'),
    probeFunction(lookup, 'create_tenant_policy'),
  ]);
  return {
    hasSettleExpire,
    hasTenantPolicy: hasCap && hasPolicy,
  };
}
