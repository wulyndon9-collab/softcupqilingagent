'use strict';

const fs = require('node:fs');
const path = require('node:path');
const { spawn } = require('node:child_process');

const root = path.resolve(__dirname, '..');
const output = path.resolve(process.env.SAFEOPS_MCP_EVIDENCE || path.join(
  root,
  'artifacts',
  'judge-demo-video',
  'latest-mcp-suite-evidence.json',
));
const config = JSON.parse(fs.readFileSync(path.join(__dirname, 'mcp-kylin-inspector.json'), 'utf8'));
const server = config.mcpServers['safeops-kylin'];

if (!server?.command || !Array.isArray(server.args)) {
  throw new Error('scripts/mcp-kylin-inspector.json does not define safeops-kylin.');
}

const expectedTools = [
  'inspect_logs',
  'inspect_network',
  'inspect_process',
  'inspect_resources',
  'inspect_services',
];
const calls = [
  ['inspect_resources', { operation: 'LOAD' }],
  ['inspect_process', { operation: 'LIST' }],
  ['inspect_network', { operation: 'LISTENING' }],
  ['inspect_services', { operation: 'STATUS', serviceName: 'nginx' }],
  ['inspect_logs', { operation: 'SERVICE', serviceName: 'nginx', minutes: 1440, lines: 20 }],
];

function createClient() {
  const child = spawn(server.command, server.args, {
    cwd: root,
    windowsHide: true,
    stdio: ['pipe', 'pipe', 'pipe'],
  });
  let nextId = 1;
  let stdoutBuffer = '';
  let stderr = '';
  const pending = new Map();

  child.stderr.setEncoding('utf8');
  child.stderr.on('data', chunk => { stderr += chunk; });
  child.stdout.setEncoding('utf8');
  child.stdout.on('data', chunk => {
    stdoutBuffer += chunk;
    const lines = stdoutBuffer.split(/\r?\n/);
    stdoutBuffer = lines.pop() || '';
    for (const line of lines) {
      if (!line.trim()) continue;
      let frame;
      try {
        frame = JSON.parse(line);
      } catch (error) {
        for (const entry of pending.values()) {
          clearTimeout(entry.timer);
          entry.reject(new Error(`MCP stdout contained a non-JSON frame: ${line}`));
        }
        pending.clear();
        continue;
      }
      const entry = pending.get(frame.id);
      if (!entry) continue;
      pending.delete(frame.id);
      clearTimeout(entry.timer);
      if (frame.error) {
        entry.reject(new Error(`MCP ${entry.method} failed: ${JSON.stringify(frame.error)}`));
      } else {
        entry.resolve(frame.result);
      }
    }
  });

  child.on('exit', (code, signal) => {
    if (pending.size === 0) return;
    const error = new Error(`MCP process exited early: code=${code} signal=${signal}\n${stderr}`);
    for (const entry of pending.values()) {
      clearTimeout(entry.timer);
      entry.reject(error);
    }
    pending.clear();
  });

  function request(method, params = {}, timeoutMs = 90_000) {
    const id = nextId++;
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        pending.delete(id);
        reject(new Error(`Timed out waiting for MCP ${method}. Diagnostics:\n${stderr}`));
      }, timeoutMs);
      pending.set(id, { method, resolve, reject, timer });
      child.stdin.write(`${JSON.stringify({ jsonrpc: '2.0', id, method, params })}\n`, 'utf8');
    });
  }

  function notify(method, params = {}) {
    child.stdin.write(`${JSON.stringify({ jsonrpc: '2.0', method, params })}\n`, 'utf8');
  }

  async function close() {
    child.stdin.end();
    await new Promise(resolve => {
      const timer = setTimeout(() => {
        if (!child.killed) child.kill();
        resolve();
      }, 10_000);
      child.once('exit', () => {
        clearTimeout(timer);
        resolve();
      });
    });
  }

  return { request, notify, close, diagnostics: () => stderr };
}

function validateCall(name, result) {
  if (result?.isError || result?._meta?.['safeops/status'] !== 'COMPLETED') {
    throw new Error(`${name} did not complete: ${JSON.stringify(result)}`);
  }
  const structured = result.structuredContent;
  if (structured?.toolName !== name) {
    throw new Error(`${name} returned mismatched structuredContent.toolName.`);
  }
  if (!/^[0-9a-f]{64}$/.test(structured?.evidenceHash || '')) {
    throw new Error(`${name} returned an invalid SHA-256 evidenceHash.`);
  }
}

async function main() {
  const client = createClient();
  try {
    process.stdout.write('[MCP] Initializing one persistent SSH/stdio session ...\n');
    const initialized = await client.request('initialize', {
      protocolVersion: '2025-11-25',
      capabilities: {},
      clientInfo: { name: 'safeops-industrial-evidence', version: '1.0.0' },
    });
    client.notify('notifications/initialized');

    const listed = await client.request('tools/list');
    const names = (listed.tools || []).map(tool => tool.name).sort();
    if (JSON.stringify(names) !== JSON.stringify(expectedTools)) {
      throw new Error(`Unexpected MCP tool set: ${names.join(', ')}`);
    }
    process.stdout.write(`[MCP] PASS discovery ${names.length}/5: ${names.join(', ')}\n`);

    const results = [];
    for (const [name, arguments_] of calls) {
      const started = Date.now();
      const result = await client.request('tools/call', { name, arguments: arguments_ });
      validateCall(name, result);
      const structured = result.structuredContent;
      results.push({
        toolName: name,
        arguments: arguments_,
        elapsedMs: Date.now() - started,
        status: result._meta['safeops/status'],
        traceId: result._meta['safeops/traceId'],
        collectedAt: structured.collectedAt,
        hostId: structured.hostId,
        evidenceHash: structured.evidenceHash,
        truncated: structured.truncated,
        redacted: structured.redacted,
        operation: structured.data?.operation,
        records: structured.data?.records || [],
      });
      process.stdout.write(`[MCP] PASS ${name} operation=${structured.data?.operation} trace=${result._meta['safeops/traceId']}\n`);
    }

    const evidence = {
      collectedAt: new Date().toISOString(),
      transport: 'SSH + MCP stdio JSON-RPC',
      protocolVersion: initialized.protocolVersion,
      serverInfo: initialized.serverInfo,
      discovery: { expected: 5, actual: names.length, tools: names },
      calls: results,
      summary: { discovered: names.length, completed: results.length, failed: 0 },
    };
    fs.mkdirSync(path.dirname(output), { recursive: true });
    fs.writeFileSync(output, `${JSON.stringify(evidence, null, 2)}\n`, 'utf8');
    process.stdout.write(`[MCP] SUITE PASS 5/5; evidence=${output}\n`);
  } finally {
    await client.close();
  }
}

main().catch(error => {
  process.stderr.write(`${error.stack || error}\n`);
  process.exitCode = 1;
});
