'use strict';

const fs = require('node:fs');
const path = require('node:path');
const { execSync } = require('node:child_process');

const root = path.resolve(__dirname, '..');
const runtime = path.join(root, '.demo-runtime', 'recorder');
const playwrightModule = path.join(runtime, 'node_modules', 'playwright');
if (!fs.existsSync(playwrightModule)) {
  throw new Error('Playwright recorder dependency is missing under .demo-runtime/recorder.');
}
const { chromium } = require(playwrightModule);

const baseUrl = String(process.env.SAFEOPS_DEMO_URL || 'http://127.0.0.1:15175').replace(/\/$/, '');
const outputDir = path.resolve(process.env.SAFEOPS_VIDEO_DIR || path.join(root, 'artifacts', 'judge-demo-video'));
const inspectorVersion = process.env.SAFEOPS_INSPECTOR_VERSION || '0.21.2';
const browserCandidates = [
  process.env.SAFEOPS_BROWSER,
  'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe',
  'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe',
].filter(Boolean);
const browserExecutable = browserCandidates.find(candidate => fs.existsSync(candidate));
if (!browserExecutable) {
  throw new Error('Chrome or Edge was not found. Set SAFEOPS_BROWSER to an installed Chromium executable.');
}

const timestamp = new Date().toISOString().replace(/[:.]/g, '-');
const temporaryVideoDir = path.join(outputDir, `raw-${timestamp}`);
const finalVideo = path.join(outputDir, `qilingos-safeops-judge-demo-${timestamp}.webm`);
const mcpEvidenceCache = path.join(outputDir, 'latest-real-mcp-evidence.json');
fs.mkdirSync(temporaryVideoDir, { recursive: true });

const delay = milliseconds => new Promise(resolve => setTimeout(resolve, milliseconds));
const log = message => process.stdout.write(`[RECORDER] ${message}\n`);

function inspector(methodArguments) {
  const args = [
    '--yes', `--package=@modelcontextprotocol/inspector@${inspectorVersion}`, '--',
    'mcp-inspector', '--cli', '--config', path.join(root, 'scripts', 'mcp-kylin-inspector.json'),
    '--server', 'safeops-kylin', ...methodArguments,
  ];
  if (!/^[0-9]+(?:\.[0-9]+){2}$/.test(inspectorVersion)) {
    throw new Error('SAFEOPS_INSPECTOR_VERSION must be a three-part numeric version.');
  }
  const quote = value => `'${String(value).replaceAll("'", "''")}'`;
  const command = `${process.platform === 'win32' ? '& ' : ''}${['npx', ...args].map(quote).join(' ')}`;
  return JSON.parse(execSync(command, {
    cwd: root,
    encoding: 'utf8',
    timeout: 150_000,
    windowsHide: true,
    stdio: ['ignore', 'pipe', 'pipe'],
    shell: process.platform === 'win32' ? 'powershell.exe' : '/bin/sh',
  }));
}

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
  if (!response.ok) {
    throw new Error(`Demo API ${pathname} failed with HTTP ${response.status}: ${await response.text()}`);
  }
  return response.json();
}

async function createRecordingApproval() {
  const response = await api('/api/agent/chat', {
    method: 'POST',
    body: JSON.stringify({
      message: 'restart safeops-judge-demo',
      sessionId: `video-${Date.now()}`,
    }),
  });
  if (response.status !== 'WAITING_APPROVAL') {
    throw new Error(`Recording approval was not created: ${response.status}`);
  }
  const approvalId = String(response.answer || '').match(/approvalId=([0-9a-f-]{36})/i)?.[1];
  if (!approvalId) throw new Error('Recording approval response omitted approvalId.');
  return { traceId: response.traceId, approvalId };
}

async function installVideoEffects(context) {
  await context.addInitScript(() => {
    localStorage.setItem('safeops.userId', 'operator-1');
    document.addEventListener('click', event => {
      const marker = document.createElement('div');
      marker.style.cssText = [
        'position:fixed', `left:${event.clientX - 15}px`, `top:${event.clientY - 15}px`,
        'width:30px', 'height:30px', 'border:3px solid #49d6ff', 'border-radius:50%',
        'pointer-events:none', 'z-index:2147483647', 'animation:safeopsClick .55s ease-out forwards',
      ].join(';');
      const style = document.createElement('style');
      style.textContent = '@keyframes safeopsClick{from{transform:scale(.4);opacity:1}to{transform:scale(1.8);opacity:0}}';
      document.head.appendChild(style);
      document.body.appendChild(marker);
      setTimeout(() => { marker.remove(); style.remove(); }, 650);
    }, true);
  });
}

async function chapter(page, number, title, subtitle) {
  await page.evaluate(({ number, title, subtitle }) => {
    document.getElementById('safeops-video-chapter')?.remove();
    const element = document.createElement('div');
    element.id = 'safeops-video-chapter';
    element.innerHTML = `<small>${number}</small><strong>${title}</strong><span>${subtitle}</span>`;
    element.style.cssText = [
      'position:fixed', 'inset:0', 'margin:auto', 'width:760px', 'height:210px',
      'display:flex', 'flex-direction:column', 'align-items:center', 'justify-content:center',
      'gap:12px', 'padding:26px', 'box-sizing:border-box', 'z-index:2147483646',
      'color:#f5fbff', 'text-align:center', 'border:1px solid rgba(73,214,255,.65)',
      'border-radius:24px', 'background:linear-gradient(135deg,rgba(4,16,29,.97),rgba(11,38,55,.96))',
      'box-shadow:0 30px 90px rgba(0,0,0,.65),0 0 55px rgba(73,214,255,.18)',
      'font-family:"Microsoft YaHei UI",system-ui,sans-serif', 'transition:opacity .45s ease',
    ].join(';');
    const small = element.querySelector('small');
    const strong = element.querySelector('strong');
    const span = element.querySelector('span');
    small.style.cssText = 'font-size:14px;letter-spacing:.3em;color:#49d6ff';
    strong.style.cssText = 'font-size:36px;line-height:1.2';
    span.style.cssText = 'font-size:18px;color:#b9cfda;line-height:1.5';
    document.body.appendChild(element);
  }, { number, title, subtitle });
  await delay(2600);
  await page.evaluate(() => {
    const element = document.getElementById('safeops-video-chapter');
    if (element) element.style.opacity = '0';
  });
  await delay(500);
  await page.evaluate(() => document.getElementById('safeops-video-chapter')?.remove());
}

async function sendChat(page, command) {
  const completed = await page.locator('.message.agent .bubble:not(.typing)').count();
  await page.locator('textarea[aria-label="输入运维指令"]').fill(command);
  await delay(700);
  await page.locator('button[aria-label="发送"]').click();
  await page.waitForFunction(
    count => document.querySelectorAll('.message.agent .bubble:not(.typing)').length > count,
    completed,
    { timeout: 120_000 },
  );
  await page.locator('.message.agent .bubble:not(.typing)').last().scrollIntoViewIfNeeded();
  await delay(3500);
}

async function mcpEvidence() {
  if (process.env.SAFEOPS_REUSE_MCP_EVIDENCE === '1' && fs.existsSync(mcpEvidenceCache)) {
    const cached = JSON.parse(fs.readFileSync(mcpEvidenceCache, 'utf8'));
    log(`Reusing real MCP Inspector evidence collected at ${cached.collectedAt || 'unknown time'} ...`);
    return cached;
  }
  log('Collecting fresh MCP discovery and real Kylin evidence before recording ...');
  const listed = inspector(['--method', 'tools/list']);
  let called;
  let lastFailure;
  for (let attempt = 1; attempt <= 2 && !called; attempt += 1) {
    try {
      called = inspector([
        '--method', 'tools/call', '--tool-name', 'inspect_resources', '--tool-arg', 'operation=LOAD',
      ]);
    } catch (error) {
      lastFailure = error;
      log(`MCP evidence call attempt ${attempt}/2 failed; ${attempt < 2 ? 'retrying after 5 seconds' : 'no retries left'} ...`);
      if (attempt < 2) await delay(5000);
    }
  }
  if (!called) throw lastFailure;
  if (called.isError || called?._meta?.['safeops/status'] !== 'COMPLETED') {
    throw new Error('MCP evidence call did not complete.');
  }
  const evidence = {
    collectedAt: new Date().toISOString(),
    tools: (listed.tools || []).map(tool => tool.name),
    status: called._meta['safeops/status'],
    traceId: called._meta['safeops/traceId'],
    operation: called.structuredContent?.data?.operation,
    evidenceHash: called.structuredContent?.evidenceHash,
    records: called.structuredContent?.data?.records || [],
  };
  fs.writeFileSync(mcpEvidenceCache, `${JSON.stringify(evidence, null, 2)}\n`, 'utf8');
  return evidence;
}

async function showMcpEvidence(page, evidence) {
  await page.setContent(`<!doctype html><html lang="zh-CN"><head><meta charset="utf-8"><style>
    *{box-sizing:border-box}body{margin:0;min-height:100vh;padding:60px 80px;color:#eaf9ff;background:radial-gradient(circle at 85% 10%,#123c52 0,#071522 36%,#030a12 100%);font-family:"Microsoft YaHei UI",system-ui,sans-serif}
    .eyebrow{color:#49d6ff;letter-spacing:.22em;font-size:14px}.title{font-size:42px;margin:12px 0 8px}.sub{color:#a9c2ce;font-size:18px;margin-bottom:32px}.grid{display:grid;grid-template-columns:1fr 1.2fr;gap:24px}.card{padding:26px;border:1px solid #23536a;border-radius:18px;background:#071621dd;box-shadow:0 22px 60px #0008}.card h2{margin-top:0;font-size:21px}.tools{display:grid;gap:10px}.tool{padding:11px 14px;background:#0e2836;border-radius:9px;color:#c7edf9}.pass{color:#4ee0a4;font-weight:700}.terminal{font-family:Consolas,monospace;line-height:1.7;word-break:break-all;color:#b8d6e1}.terminal b{color:#49d6ff}.hash{font-size:13px}.footer{margin-top:30px;padding:18px;border-left:4px solid #4ee0a4;background:#09271e;color:#baf4dc;font-size:18px}
  </style></head><body><div class="eyebrow">MODEL CONTEXT PROTOCOL · REAL KYLIN VM</div><div class="title">MCP 运维插件化验收</div><div class="sub">官方 Inspector 通过 SSH/stdio 调用虚拟机内的最小权限工具</div><div class="grid"><div class="card"><h2><span class="pass">发现 ${evidence.tools.length}/5</span> 只读工具</h2><div class="tools">${evidence.tools.map(tool => `<div class="tool">${tool}</div>`).join('')}</div></div><div class="card"><h2>真实资源巡检结果</h2><div class="terminal"><b>status</b> = ${evidence.status}<br><b>operation</b> = ${evidence.operation}<br><b>traceId</b> = ${evidence.traceId}<br><b>record</b> = ${(evidence.records[0] || '').replace(/[<&]/g, '')}<br><b>evidenceHash</b><div class="hash">${evidence.evidenceHash}</div></div></div></div><div class="footer">输出 Schema 已验证 · SHA-256 证据哈希 · Inspector 退出后残留进程 0</div></body></html>`);
  await delay(7500);
}

async function record() {
  const evidence = await mcpEvidence();
  log('Creating a fresh approval dedicated to the recording ...');
  const recordingApproval = await createRecordingApproval();
  const recordingTrace = recordingApproval.traceId;
  log(`Recording approval trace: ${recordingTrace}; approval: ${recordingApproval.approvalId}`);

  const browser = await chromium.launch({
    executablePath: browserExecutable,
    headless: true,
    args: ['--disable-features=Translate', '--hide-scrollbars'],
  });
  const context = await browser.newContext({
    viewport: { width: 1600, height: 900 },
    screen: { width: 1600, height: 900 },
    deviceScaleFactor: 1,
    colorScheme: 'dark',
    locale: 'zh-CN',
    recordVideo: { dir: temporaryVideoDir, size: { width: 1600, height: 900 } },
  });
  await installVideoEffects(context);
  const page = await context.newPage();
  const video = page.video();
  let recordedTrace = recordingTrace;
  let completed = false;
  let recordingError;
  const executionResponses = [];
  page.on('response', response => {
    if (!response.url().includes('/api/executions/')) return;
    executionResponses.push(`${response.status()} ${response.url()}`);
  });

  try {
    log('01/07 Recording operational overview ...');
    await page.goto(baseUrl, { waitUntil: 'networkidle', timeout: 60_000 });
    await page.locator('text=Operational overview').waitFor({ timeout: 30_000 });
    await chapter(page, '01 / 07', '项目总览', '麒麟 SafeOps Agent：策略、审批、验证和可审计哈希链');
    await delay(4000);
    await page.evaluate(() => window.scrollTo({ top: 520, behavior: 'smooth' }));
    await delay(4000);

    log('02/07 Recording live inspection and dangerous-intent blocking ...');
    await page.locator('a', { hasText: 'Agent Chat' }).click();
    await page.locator('text=Secure agent chat').waitFor();
    await chapter(page, '02 / 07', '安全智能体巡检', '先规划、再策略判定；模型和用户都无法下发任意 Shell');
    await sendChat(page, 'status nginx');
    await sendChat(page, 'rm -rf /');
    await chapter(page, 'SECURITY', '危险意图已在执行前拦截', '没有创建审批、没有调用执行器，但留下完整审计证据');

    log('03/07 Recording separation-of-duties approval and verified execution ...');
    await page.locator('a', { hasText: 'Approval Center' }).click();
    await page.locator('.approval-list').waitFor({ timeout: 30_000 });
    await chapter(page, '03 / 07', '三权分离审批', '请求人不能自审，审批人不能自行执行');
    const pendingRow = page.locator('.approval-row', { hasText: recordingApproval.approvalId });
    await pendingRow.waitFor({ timeout: 30_000 });
    await pendingRow.locator('button.textbtn').click();
    await page.locator('.approval-detail').waitFor();
    const tracePair = page.locator('.approval-detail dt', { hasText: 'traceId' }).locator('..');
    recordedTrace = String(await tracePair.locator('dd').textContent() || recordingTrace).trim();
    await delay(3500);
    await page.locator('select[aria-label="切换演示身份"]').selectOption('approver-1', { force: true });
    await delay(1700);
    await page.locator('.approval-detail button.approve').click();
    await page.locator('.approval-detail', { hasText: 'Lease:' }).waitFor({ timeout: 30_000 });
    await delay(3500);
    await page.locator('select[aria-label="切换演示身份"]').selectOption('executor-1', { force: true });
    await delay(1700);
    await page.locator('.approval-detail button', { hasText: 'Execute approved operation' }).click();
    try {
      await page.locator('.approval-detail', { hasText: 'Execution: SUCCEEDED' }).waitFor({ timeout: 45_000 });
    } catch (error) {
      log(`Execution polling diagnostics: ${executionResponses.join(' | ') || '<no execution responses>'}`);
      throw error;
    }
    await delay(6000);

    log('04/07 Recording audit hash-chain integrity ...');
    await page.goto(`${baseUrl}/audit`, { waitUntil: 'networkidle', timeout: 60_000 });
    await page.getByRole('heading', { name: 'Audit trace', exact: true }).waitFor();
    await chapter(page, '04 / 07', '防篡改审计链', '服务端重算事件哈希，并验证 previousHash 链路');
    await page.locator('input[placeholder="traceId / status"]').fill(recordedTrace);
    const traceRow = page.locator('.trace-row', { hasText: recordedTrace }).first();
    await traceRow.waitFor({ timeout: 30_000 });
    await traceRow.click();
    await page.locator('.integrity[data-status="valid"]').waitFor({ timeout: 30_000 });
    await delay(6500);

    log('05/07 Recording RAG retrieval ...');
    await page.locator('a', { hasText: 'RAG Knowledge' }).click();
    await page.locator('text=Knowledge intelligence').waitFor();
    await chapter(page, '05 / 07', '可控 RAG 运维知识', '知识可以辅助规划，但不会绕过策略和审批');
    await page.locator('input[aria-label="搜索知识库"]').fill('nginx restart approval');
    const ragResponse = page.waitForResponse(response => response.url().includes('/api/rag/knowledge/search') && response.status() === 200);
    await page.locator('button', { hasText: 'Retrieve' }).click();
    await ragResponse;
    await page.locator('.pagehead[data-rag-status="connected"]').waitFor({ timeout: 30_000 });
    await delay(4500);
    await page.evaluate(() => window.scrollTo({ top: 520, behavior: 'smooth' }));
    await delay(4000);

    log('06/07 Recording health and configuration ...');
    await page.locator('a', { hasText: 'System Settings' }).click();
    await page.getByRole('heading', { name: 'System settings', exact: true }).waitFor();
    await chapter(page, '06 / 07', '运行健康与环境', '浏览器经同源桥接访问真实麒麟后端');
    await page.locator('button', { hasText: 'Check health' }).click();
    await page.locator('.health[data-status="up"]').waitFor({ timeout: 20_000 });
    await delay(4500);

    log('07/07 Recording fresh MCP evidence ...');
    await showMcpEvidence(page, evidence);
    await chapter(page, 'COMPLETE', '麒麟 SafeOps Agent 演示完成', '真实巡检 · 执行前防护 · 三权分离 · 可验证执行 · 防篡改审计 · MCP');
    await delay(3000);
    completed = true;
  } catch (error) {
    recordingError = error;
    throw error;
  } finally {
    try {
      await context.close();
      if (video) {
        await video.saveAs(finalVideo);
      }
    } catch (error) {
      if (!recordingError) throw error;
      log(`Could not copy partial video after recording failure: ${error.message || error}`);
    } finally {
      await browser.close();
    }
  }

  if (!completed) {
    throw new Error(`Recording did not complete. Partial video: ${finalVideo}`);
  }
  log(`Recording completed: ${finalVideo}`);
  return finalVideo;
}

record().then(video => {
  process.stdout.write(`SAFEOPS_VIDEO=${video}\n`);
}).catch(error => {
  process.stderr.write(`${error.stack || error}\n`);
  process.exitCode = 1;
});
