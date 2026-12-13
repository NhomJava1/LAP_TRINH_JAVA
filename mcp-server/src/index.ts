#!/usr/bin/env node
import { StdioServerTransport } from '@modelcontextprotocol/sdk/server/stdio.js';
import { OctaPointClient } from '@octapoint/sdk';
import { createOctaPointMcpServer } from './server.js';

const VERSION = '1.0.0';

function requiredEnv(name: string): string {
  const val = process.env[name];
  if (!val || val.trim() === '') {
    throw new Error(`Missing required environment variable: ${name}`);
  }
  return val.trim();
}

function printUsage(): void {
  console.log(
    [
      `octapoint-mcp v${VERSION} — OctaPoint Model Context Protocol Server (stdio)`,
      '',
      'Usage:',
      '  octapoint-mcp [--help | --version]',
      '  node dist/index.js',
      '',
      'Required environment variables:',
      '  OCTAPOINT_API_KEY         Merchant HMAC API key (e.g., ak_...)',
      '  OCTAPOINT_API_SECRET      Merchant HMAC API secret (kept server-side only)',
      '',
      'Optional environment variables:',
      '  OCTAPOINT_BASE_URL        Core API base URL (default: http://127.0.0.1:8080)',
      '  MCP_WRITE_TOOLS_ENABLED   Set to "true" to enable FR-32 2-step write tools (default: false)',
    ].join('\n'),
  );
}

async function main() {
  const args = new Set(process.argv.slice(2));
  if (args.has('--help') || args.has('-h')) {
    printUsage();
    return;
  }
  if (args.has('--version') || args.has('-v')) {
    console.log(VERSION);
    return;
  }

  const baseUrl = process.env.OCTAPOINT_BASE_URL?.trim() || 'http://127.0.0.1:8080';
  const apiKey = requiredEnv('OCTAPOINT_API_KEY');
  const apiSecret = requiredEnv('OCTAPOINT_API_SECRET');
  const writeToolsEnabled = process.env.MCP_WRITE_TOOLS_ENABLED === 'true';

  const sdkClient = new OctaPointClient({ baseUrl, apiKey, apiSecret });
  const mcpServer = createOctaPointMcpServer(sdkClient, { writeToolsEnabled });

  let shuttingDown = false;
  const shutdown = async () => {
    if (shuttingDown) return;
    shuttingDown = true;
    try {
      await mcpServer.close();
    } catch {
      // Ignore close errors on shutdown
    }
    process.exit(0);
  };
  process.once('SIGINT', () => void shutdown());
  process.once('SIGTERM', () => void shutdown());

  const transport = new StdioServerTransport();
  await mcpServer.connect(transport);
  console.error(
    `[octapoint-mcp] Connected via stdio (baseUrl=${baseUrl}, writeTools=${writeToolsEnabled})`,
  );
}

main().catch((err) => {
  console.error(
    '[octapoint-mcp] Fatal startup error:',
    err instanceof Error ? err.message : String(err),
  );
  process.exit(1);
});
