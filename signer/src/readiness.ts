export const REQUIRED_FUNCTIONS = [
  'create_credit_account', 'settle_issue', 'settle_redeem', 'anchor_accounts_hash',
] as const;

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
