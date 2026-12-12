function newIdempotencyKey() {
  if (typeof globalThis !== 'undefined' && globalThis.crypto?.randomUUID) {
    return `idem_${globalThis.crypto.randomUUID()}`;
  }
  return `idem_${Date.now()}_${Math.random().toString(36).slice(2, 10)}`;
}

function cleanString(value) {
  return String(value ?? '').trim();
}

function positiveInteger(value) {
  const number = Number(value);
  if (!Number.isSafeInteger(number) || number <= 0) {
    throw new Error('Giá trị phải là số nguyên dương.');
  }
  return number;
}

export function isDefinitiveRejection(status) {
  if (status == null) return false;
  const code = Number(status);
  if (!Number.isSafeInteger(code) || code < 400 || code >= 600) return false;
  // Timeouts / gateway unavailability do not prove the backend rejected the request.
  return code !== 408 && code !== 500 && code !== 502 && code !== 503 && code !== 504;
}

export function planSubmission({ existing, form }) {
  if (existing) {
    return {
      action: 'retry',
      request: {
        kind: cleanString(existing.kind),
        customerId: cleanString(existing.customerId),
        orderId: cleanString(existing.orderId),
        value: existing.value,
        idempotencyKey: existing.idempotencyKey,
      },
    };
  }

  const kind = cleanString(form.kind);
  const customerId = cleanString(form.customerId);
  const orderId = cleanString(form.orderId);
  const value = positiveInteger(form.value);

  return {
    action: 'create',
    request: {
      kind,
      customerId,
      orderId,
      value,
      idempotencyKey: newIdempotencyKey(),
    },
  };
}
