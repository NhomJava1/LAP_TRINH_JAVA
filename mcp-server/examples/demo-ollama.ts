import * as readline from 'node:readline/promises';
import { stdin as input, stdout as output } from 'node:process';
import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { InMemoryTransport } from '@modelcontextprotocol/sdk/inMemory.js';
import { OctaPointClient } from '@octapoint/sdk';
import { createOctaPointMcpServer } from '../src/server.js';
import { loadRootEnv, resolveDemoAdminCredentials, resolveDemoBaseUrl } from './_env.js';

const rootEnv = loadRootEnv(import.meta.url);
const BASE_URL = resolveDemoBaseUrl();
const OLLAMA_URL = (process.env.OLLAMA_URL ?? 'http://127.0.0.1:11434').replace(/\/+$/, '');
const OLLAMA_MODEL = process.env.OLLAMA_MODEL?.trim() || 'qwen2.5:3b';
const { email: ADMIN_EMAIL, password: ADMIN_PASSWORD } = resolveDemoAdminCredentials(rootEnv);

const MAX_TOOL_ROUNDS = 6;

interface CliArgs {
  prompt?: string;
  readonly: boolean;
}

function parseCliArgs(argv: string[]): CliArgs {
  let prompt: string | undefined;
  let readonly = process.env.MCP_WRITE_TOOLS_ENABLED === 'false';
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === '--readonly') {
      readonly = true;
    } else if (arg === '--prompt' && i + 1 < argv.length) {
      prompt = argv[++i];
    } else if (arg.startsWith('--prompt=')) {
      prompt = arg.slice('--prompt='.length);
    }
  }
  return { prompt, readonly };
}

async function jsonPost(apiPath: string, body: unknown, token?: string) {
  const res = await fetch(`${BASE_URL}${apiPath}`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
    },
    body: JSON.stringify(body),
  });
  const data = await res.json();
  if (!res.ok) {
    throw new Error(`HTTP ${res.status} on ${apiPath}: ${JSON.stringify(data)}`);
  }
  return data;
}

async function provisionDemoCredentials(writeToolsEnabled: boolean) {
  const suffix = Date.now().toString().slice(-6);
  const email = `ollama-mcp-${suffix}@octamart.io`;

  const reg = await jsonPost('/api/portal/auth/register', {
    businessName: `OctaMart Ollama Demo ${suffix}`,
    name: 'Demo Owner',
    email,
    phone: '0909123456',
    password: 'Password123!',
  });

  const adminLogin = await jsonPost('/api/portal/auth/login', {
    email: ADMIN_EMAIL,
    password: ADMIN_PASSWORD,
  });

  const approveRes = await fetch(`${BASE_URL}/api/admin/tenants/${reg.tenantId}/status`, {
    method: 'PATCH',
    headers: {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${adminLogin.token}`,
    },
    body: JSON.stringify({ status: 'APPROVED' }),
  });
  if (!approveRes.ok) {
    throw new Error(`HTTP ${approveRes.status} approving demo tenant`);
  }

  const merchantLogin = await jsonPost('/api/portal/auth/login', {
    email,
    password: 'Password123!',
  });

  const fullKey = await jsonPost(
    '/api/portal/api-keys',
    { name: 'POS Seed & AI Key', scopes: 'ISSUE,REDEEM,READ' },
    merchantLogin.token,
  );
  const seedClient = new OctaPointClient({
    baseUrl: BASE_URL,
    apiKey: fullKey.apiKey,
    apiSecret: fullKey.apiSecret,
  });
  const seeded = await seedClient.issue({
    customerId: 'CUST_01',
    orderId: `ORD_OLLAMA_${suffix}`,
    amountVnd: 250000,
  });
  console.log(
    `[Setup] Store "${reg.tenantId}" approved & seeded CUST_01 (+${seeded.pointsIssued} pts, tx=${seeded.transactionId}).`,
  );

  if (writeToolsEnabled) {
    return { apiKey: fullKey.apiKey as string, apiSecret: fullKey.apiSecret as string };
  }

  const readKey = await jsonPost(
    '/api/portal/api-keys',
    { name: 'Ollama Read-Only Key', scopes: 'READ' },
    merchantLogin.token,
  );
  return { apiKey: readKey.apiKey as string, apiSecret: readKey.apiSecret as string };
}

function extractTextContent(result: unknown): string {
  if (typeof result !== 'object' || result === null || !('content' in result)) {
    return JSON.stringify(result);
  }
  const content = (result as { content?: Array<{ type?: string; text?: string }> }).content;
  if (!Array.isArray(content) || content.length === 0) return '{}';
  return content.map((item) => item.text ?? JSON.stringify(item)).join('\n');
}

function sanitizeSchema(schema: unknown): Record<string, unknown> {
  if (!schema || typeof schema !== 'object') {
    return { type: 'object', properties: {} };
  }
  const copy = { ...(schema as Record<string, unknown>) };
  delete copy.$schema;
  return copy;
}

interface OllamaToolCall {
  function?: {
    name?: string;
    arguments?: Record<string, unknown> | string;
  };
}

interface OllamaMessage {
  role: 'system' | 'user' | 'assistant' | 'tool';
  content: string;
  tool_calls?: OllamaToolCall[];
  tool_name?: string;
}

interface OllamaToolDef {
  type: 'function';
  function: {
    name: string;
    description: string;
    parameters: Record<string, unknown>;
  };
}

function parseToolArgs(rawArgs: Record<string, unknown> | string | undefined): Record<string, unknown> {
  if (!rawArgs) return {};
  if (typeof rawArgs === 'string') {
    try {
      const parsed = JSON.parse(rawArgs);
      return parsed && typeof parsed === 'object' ? (parsed as Record<string, unknown>) : {};
    } catch {
      return {};
    }
  }
  return rawArgs;
}

async function chatWithTools(
  messages: OllamaMessage[],
  tools: OllamaToolDef[],
  mcpClient: Client,
): Promise<string> {
  for (let round = 0; round < MAX_TOOL_ROUNDS; round++) {
    const res = await fetch(`${OLLAMA_URL}/api/chat`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        model: OLLAMA_MODEL,
        messages,
        tools,
        stream: false,
        options: { temperature: 0.1 },
      }),
    });

    if (!res.ok) {
      throw new Error(`Ollama /api/chat failed (${res.status}): ${await res.text()}`);
    }

    const data = (await res.json()) as { message?: OllamaMessage };
    const assistantMsg = data.message ?? { role: 'assistant', content: '' };
    messages.push(assistantMsg);

    const toolCalls = assistantMsg.tool_calls ?? [];
    if (toolCalls.length === 0) {
      return assistantMsg.content?.trim() || '(Ollama không trả về nội dung)';
    }

    for (const call of toolCalls) {
      const toolName = call.function?.name;
      if (!toolName) continue;
      const args = parseToolArgs(call.function?.arguments);
      console.log(`  [Ollama -> MCP] Calling ${toolName}(${JSON.stringify(args)})`);

      let toolOutput: string;
      try {
        const mcpResult = await mcpClient.callTool({ name: toolName, arguments: args });
        toolOutput = extractTextContent(mcpResult);
      } catch (err) {
        toolOutput = JSON.stringify({
          error: err instanceof Error ? err.message : String(err),
        });
      }

      const preview = toolOutput.replace(/\s+/g, ' ').slice(0, 220);
      console.log(`  [MCP -> Core HMAC] Result: ${preview}${toolOutput.length > 220 ? '...' : ''}`);

      messages.push({
        role: 'tool',
        tool_name: toolName,
        content: toolOutput,
      });
    }
  }

  return 'Đã đạt giới hạn số vòng gọi tool trong một lượt. Vui lòng thử câu hỏi ngắn gọn hơn.';
}

async function main() {
  const cli = parseCliArgs(process.argv.slice(2));
  const writeToolsEnabled = !cli.readonly;

  console.log(`=== OctaPoint + Ollama (${OLLAMA_MODEL}) + MCP Demo ===`);
  console.log(`Core: ${BASE_URL} | Ollama: ${OLLAMA_URL} | Mode: ${writeToolsEnabled ? 'READ + HUMAN-CONFIRMED WRITE (FR-32)' : 'READ-ONLY (FR-17)'}`);

  let apiKey = process.env.OCTAPOINT_API_KEY?.trim();
  let apiSecret = process.env.OCTAPOINT_API_SECRET?.trim();
  if (!apiKey || !apiSecret) {
    const minted = await provisionDemoCredentials(writeToolsEnabled);
    apiKey = minted.apiKey;
    apiSecret = minted.apiSecret;
  } else {
    console.log('[Setup] Using OCTAPOINT_API_KEY / OCTAPOINT_API_SECRET from environment.');
  }

  const sdkClient = new OctaPointClient({ baseUrl: BASE_URL, apiKey, apiSecret });
  const mcpServer = createOctaPointMcpServer(sdkClient, { writeToolsEnabled });
  const mcpClient = new Client({ name: 'octapoint-ollama-bridge', version: '1.0.0' });
  const [cTransport, sTransport] = InMemoryTransport.createLinkedPair();
  await Promise.all([mcpServer.connect(sTransport), mcpClient.connect(cTransport)]);

  const listed = await mcpClient.listTools();
  const ollamaTools: OllamaToolDef[] = listed.tools.map((t) => ({
    type: 'function',
    function: {
      name: t.name,
      description: t.description ?? '',
      parameters: sanitizeSchema(t.inputSchema),
    },
  }));
  console.log(`[MCP Ready] Loaded ${ollamaTools.length} tools: ${listed.tools.map((t) => t.name).join(', ')}`);

  const messages: OllamaMessage[] = [
    {
      role: 'system',
      content: [
        'Bạn là trợ lý vận hành OctaPoint trả lời bằng tiếng Việt ngắn gọn, tự nhiên và chính xác tuyệt đối theo số liệu tool trả về.',
        'Luôn gọi MCP tools để lấy dữ liệu thật từ hệ thống, tuyệt đối không tự bịa số dư hay giao dịch.',
        'Giải nghĩa đúng các trường dữ liệu:',
        '- `balance` và `spendableBalance` là số điểm khả dụng thật mà khách đang có thể sử dụng.',
        '- `settlementStatus: "OFFCHAIN_ONLY"` nghĩa là điểm đã được ghi nhận hợp lệ trên sổ cái PostgreSQL và khách dùng đổi thưởng bình thường, chỉ là chưa đồng bộ lên blockchain Sui (tuyệt đối KHÔNG nói số dư bằng 0 hay không dùng được).',
        '- `settlementStatus: "PENDING"` là đang chờ đồng bộ lên Sui; `"SETTLED"` là đã đồng bộ lên Sui.',
        writeToolsEnabled
          ? 'Khi người dùng yêu cầu tặng điểm thưởng, chỉ gọi `prepare_bonus_grant` để lấy `confirmationToken`, báo lại chi tiết và hỏi xác nhận; CHỈ gọi `confirm_bonus_grant` với `humanApproved: true` sau khi người dùng trả lời đồng ý.'
          : 'Đang ở chế độ chỉ đọc (READ-ONLY); nếu người dùng yêu cầu tặng điểm hãy báo cần bật quyền ghi.',
      ].join(' '),
    },
  ];

  try {
    if (cli.prompt) {
      console.log(`\nBan: ${cli.prompt}`);
      messages.push({ role: 'user', content: cli.prompt });
      const answer = await chatWithTools(messages, ollamaTools, mcpClient);
      console.log(`\nOllama (${OLLAMA_MODEL}): ${answer}\n`);
      return;
    }

    console.log('\nGoi y cau hoi demo:');
    console.log('  1) Cho toi xem tong quan diem thuong cua cua hang va so du cua khach CUST_01');
    console.log('  2) Kiem tra quy tac tich diem va lich su giao dich cua CUST_01');
    if (writeToolsEnabled) {
      console.log('  3) Tang diem thuong tuong duong don 100000 VND cho CUST_01 vi ho tro su co');
      console.log('     -> Sau do go "Dong y" de xac nhan confirm_bonus_grant (FR-32)');
    }
    console.log('  Go "exit" de thoat.\n');

    const rl = readline.createInterface({ input, output });
    try {
      while (true) {
        const line = (await rl.question('Ban > ')).trim();
        if (!line) continue;
        if (line.toLowerCase() === 'exit' || line.toLowerCase() === 'quit') break;
        messages.push({ role: 'user', content: line });
        const answer = await chatWithTools(messages, ollamaTools, mcpClient);
        console.log(`\nOllama (${OLLAMA_MODEL}) > ${answer}\n`);
      }
    } finally {
      rl.close();
    }
  } finally {
    await Promise.all([mcpClient.close(), mcpServer.close()]);
  }
}

main().catch((err) => {
  console.error('[demo-ollama] Failed:', err instanceof Error ? err.message : String(err));
  process.exit(1);
});
