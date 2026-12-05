export async function collectPanelResults({ webhook, deliveries, staff }) {
  const run = async (promise) => {
    try {
      const value = await promise;
      return { value, error: null };
    } catch (error) {
      return { value: null, error: error instanceof Error ? error : new Error(String(error)) };
    }
  };

  return {
    webhook: await run(webhook),
    deliveries: await run(deliveries),
    staff: await run(staff),
  };
}
