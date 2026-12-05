export class ApiError extends Error {
  constructor(message, { status = 0, code = 'UNKNOWN_ERROR', correlationId = null, details = null } = {}) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.code = code;
    this.correlationId = correlationId;
    this.details = details;
  }
}

export async function parseApiResponse(response) {
  const text = await response.text();
  let data = null;
  if (text) {
    try { data = JSON.parse(text); } catch { data = text; }
  }
  if (response.ok) return data;
  const object = data && typeof data === 'object' ? data : null;
  const message = typeof object?.message === 'string' ? object.message
    : typeof data === 'string' && data ? data
      : `Request failed with status ${response.status}`;
  return new ApiError(message, {
    status: response.status,
    code: typeof object?.code === 'string' ? object.code : `HTTP_${response.status}`,
    correlationId: typeof object?.correlationId === 'string'
      ? object.correlationId
      : response.headers.get('X-Correlation-Id'),
    details: object,
  });
}
