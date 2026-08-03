'use strict';

const fs = require('node:fs');
const path = require('node:path');
const { chromium } = require(path.resolve(__dirname, '..', '.demo-runtime', 'recorder', 'node_modules', 'playwright'));

const root = path.resolve(__dirname, '..');
const baseUrl = String(process.env.SAFEOPS_DEMO_URL || 'http://127.0.0.1:15175').replace(/\/$/, '');
const browserExecutable = process.env.SAFEOPS_BROWSER || 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe';
const artifactDir = path.join(root, 'artifacts', 'judge-demo-video');
const delay = milliseconds => new Promise(resolve => setTimeout(resolve, milliseconds));

async function api(pathname, options = {}) {
  const response = await fetch(`${baseUrl}${pathname}`, {
    ...options,
    headers: {
      'Content-Type': 'application/json',
      'X-Actor-Id': options.actor || 'operator-1',
      'X-Actor-Roles': 'OPERATOR,APPROVER,EXECUTOR,AUDITOR',
      ...(options.headers || {}),
    },
  });
  if (!response.ok) throw new Error(`${pathname} returned HTTP ${response.status}: ${await response.text()}`);
  return response.json();
}

async function main() {
  fs.mkdirSync(artifactDir, { recursive: true });
  const pending = await api('/api/agent/chat', {
    method: 'POST',
    body: JSON.stringify({ message: 'restart safeops-judge-demo', sessionId: `approval-ui-${Date.now()}` }),
  });
  if (!pending.traceId || pending.status !== 'WAITING_APPROVAL') {
    throw new Error(`Chat did not create an approval: ${JSON.stringify(pending)}`);
  }

  const browser = await chromium.launch({ executablePath: browserExecutable, headless: true });
  const context = await browser.newContext({ viewport: { width: 1600, height: 900 } });
  const page = await context.newPage();
  page.on('console', message => process.stdout.write(`[browser:${message.type()}] ${message.text()}\n`));
  page.on('pageerror', error => process.stdout.write(`[browser:error] ${error.stack || error}\n`));
  page.on('requestfailed', request => process.stdout.write(`[requestfailed] ${request.url()} ${request.failure()?.errorText}\n`));
  page.on('response', response => {
    if (!response.url().includes('/api/executions/')) return;
    process.stdout.write(`[execution-response] ${response.status()} ${response.url()}\n`);
  });

  try {
    await page.addInitScript(() => {
      localStorage.setItem('safeops.userId', 'operator-1');
    });
    await page.goto(`${baseUrl}/approvals`, { waitUntil: 'networkidle', timeout: 60_000 });
    const row = page.locator('.approval-row', { hasText: 'safeops-judge-demo' })
      .filter({ hasText: 'PENDING' }).first();
    await row.locator('button.textbtn').click();
    const detail = page.locator('.approval-detail');
    await detail.waitFor();
    const traceId = String(await detail.locator('dt', { hasText: 'traceId' }).locator('..').locator('dd').textContent() || '').trim();
    if (traceId !== pending.traceId) throw new Error(`Opened trace ${traceId}; expected newest trace ${pending.traceId}`);
    await page.locator('select[aria-label="切换演示身份"]').selectOption('approver-1', { force: true });
    await detail.locator('button.approve').click();
    await detail.filter({ hasText: 'Lease:' }).waitFor({ timeout: 30_000 });
    await page.locator('select[aria-label="切换演示身份"]').selectOption('executor-1', { force: true });
    await detail.locator('button', { hasText: 'Execute approved operation' }).click();

    let approvalSucceeded = false;
    for (let attempt = 0; attempt < 40; attempt += 1) {
      const text = await detail.innerText();
      const executionLine = text.split('\n').find(line => line.startsWith('Execution:')) || '<missing>';
      process.stdout.write(`[ui:${attempt}] ${executionLine}\n`);
      if (executionLine.includes('Execution: SUCCEEDED') && executionLine.includes('Verified: true')) {
        process.stdout.write(`APPROVAL_UI_OK traceId=${pending.traceId}\n`);
        approvalSucceeded = true;
        break;
      }
      await delay(500);
    }
    if (!approvalSucceeded) {
      await page.screenshot({ path: path.join(artifactDir, 'approval-ui-failure.png'), fullPage: true });
      throw new Error(`Approval UI did not render SUCCEEDED. Final text: ${await detail.innerText()}`);
    }

    await page.goto(`${baseUrl}/audit`, { waitUntil: 'networkidle', timeout: 60_000 });
    await page.getByRole('heading', { name: 'Audit trace', exact: true }).waitFor();
    await page.locator('input[placeholder="traceId / status"]').fill(pending.traceId);
    const traceRow = page.locator('.trace-row', { hasText: pending.traceId });
    await traceRow.waitFor({ timeout: 30_000 });
    await traceRow.click();
    await page.locator('.integrity[data-status="valid"]').waitFor({ timeout: 30_000 });
    process.stdout.write(`AUDIT_UI_OK traceId=${pending.traceId}\n`);

    await page.goto(`${baseUrl}/knowledge`, { waitUntil: 'networkidle', timeout: 60_000 });
    await page.getByRole('heading', { name: 'Knowledge intelligence', exact: true }).waitFor();
    await page.locator('input[aria-label="搜索知识库"]').fill('nginx restart approval');
    const ragResponse = page.waitForResponse(response => response.url().includes('/api/rag/knowledge/search') && response.status() === 200);
    await page.locator('button', { hasText: 'Retrieve' }).click();
    await ragResponse;
    await page.locator('.pagehead[data-rag-status="connected"]').waitFor({ timeout: 30_000 });
    process.stdout.write('RAG_UI_OK\n');

    await page.goto(`${baseUrl}/settings`, { waitUntil: 'networkidle', timeout: 60_000 });
    await page.getByRole('heading', { name: 'System settings', exact: true }).waitFor();
    await page.locator('button', { hasText: 'Check health' }).click();
    await page.locator('.health[data-status="up"]').waitFor({ timeout: 20_000 });
    process.stdout.write('SETTINGS_UI_OK\n');
  } finally {
    await context.close();
    await browser.close();
  }
}

main().catch(error => {
  process.stderr.write(`${error.stack || error}\n`);
  process.exitCode = 1;
});
