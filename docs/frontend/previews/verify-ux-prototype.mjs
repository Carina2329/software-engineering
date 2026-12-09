import { spawn } from "node:child_process";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { pathToFileURL } from "node:url";

const chromePath = "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe";
const previewRoot = path.resolve("docs/frontend/previews");
const evidenceRoot = path.join(previewRoot, "ux-redesign-v1-evidence");
const userDataDir = fs.mkdtempSync(path.join(os.tmpdir(), "codex-ux-preview-"));
const debugPort = 9337;
const previewUrl = pathToFileURL(path.join(previewRoot, "ux-redesign-v1.html")).href;
const scenarios = [
  { name: "account-1280", view: "home", width: 1280, height: 1000 },
  { name: "account-375", view: "home", width: 375, height: 900 },
  { name: "account-demo-feedback-1280", view: "home", action: "demo-toast", width: 1280, height: 1000 },
  { name: "account-teacher-1280", view: "home", role: "teacher", width: 1280, height: 1000 },
  { name: "account-admin-1280", view: "home", role: "admin", width: 1280, height: 1000 },
  { name: "account-reviewer-1280", view: "home", role: "reviewer", width: 1280, height: 1000 },
  { name: "contests-1280", view: "contests", width: 1280, height: 1000 },
  { name: "contests-375", view: "contests", width: 375, height: 900 },
  { name: "contests-search-1280", view: "contests", action: "search", width: 1280, height: 1000 },
  { name: "work-1280", view: "work", width: 1280, height: 1000 },
  { name: "work-375", view: "work", width: 375, height: 900 },
  { name: "work-save-375", view: "work", action: "save", width: 375, height: 900 },
  { name: "work-error-375", view: "work", width: 375, height: 900, submitEmpty: true }
];
const expectedNav = {
  student: ["首页", "竞赛中心", "我的队伍", "我的作品"],
  teacher: ["首页", "待确认报名", "指导队伍"],
  admin: ["首页", "赛事配置", "报名审核", "作品与评审"],
  reviewer: ["首页", "全部任务", "已完成"]
};

fs.mkdirSync(evidenceRoot, { recursive: true });

const chrome = spawn(chromePath, [
  "--headless=new",
  "--disable-gpu",
  "--hide-scrollbars",
  "--no-first-run",
  "--no-default-browser-check",
  `--remote-debugging-port=${debugPort}`,
  `--user-data-dir=${userDataDir}`,
  "about:blank"
], { stdio: "ignore" });

async function waitForPage() {
  for (let attempt = 0; attempt < 50; attempt += 1) {
    try {
      const response = await fetch(`http://127.0.0.1:${debugPort}/json/list`);
      const pages = await response.json();
      const page = pages.find((item) => item.type === "page");
      if (page) return page;
    } catch {
      // Chrome is still starting.
    }
    await new Promise((resolve) => setTimeout(resolve, 100));
  }
  throw new Error("Chrome DevTools endpoint did not become ready");
}

const page = await waitForPage();
const socket = new WebSocket(page.webSocketDebuggerUrl);
const pending = new Map();
let nextId = 1;
const runtimeErrors = [];

await new Promise((resolve, reject) => {
  socket.addEventListener("open", resolve, { once: true });
  socket.addEventListener("error", reject, { once: true });
});

socket.addEventListener("message", (event) => {
  const message = JSON.parse(event.data);
  if (message.id && pending.has(message.id)) {
    const { resolve, reject } = pending.get(message.id);
    pending.delete(message.id);
    if (message.error) reject(new Error(message.error.message));
    else resolve(message.result);
  }
  if (message.method === "Runtime.exceptionThrown") {
    runtimeErrors.push(message.params.exceptionDetails.text);
  }
});

function send(method, params = {}) {
  const id = nextId;
  nextId += 1;
  socket.send(JSON.stringify({ id, method, params }));
  return new Promise((resolve, reject) => pending.set(id, { resolve, reject }));
}

async function evaluate(expression) {
  const result = await send("Runtime.evaluate", {
    expression,
    awaitPromise: true,
    returnByValue: true
  });
  if (result.exceptionDetails) {
    throw new Error(result.exceptionDetails.text);
  }
  return result.result.value;
}

await send("Page.enable");
await send("Runtime.enable");

const report = [];

for (const scenario of scenarios) {
  await send("Emulation.setDeviceMetricsOverride", {
    width: scenario.width,
    height: scenario.height,
    deviceScaleFactor: 1,
    mobile: scenario.width <= 720
  });
  const params = new URLSearchParams({ view: scenario.view });
  if (scenario.role) params.set("role", scenario.role);
  const url = `${previewUrl}?${params.toString()}`;
  await send("Page.navigate", { url });

  for (let attempt = 0; attempt < 50; attempt += 1) {
    const ready = await evaluate("document.readyState");
    if (ready === "complete") break;
    await new Promise((resolve) => setTimeout(resolve, 100));
  }
  await new Promise((resolve) => setTimeout(resolve, 250));

  if (scenario.submitEmpty) {
    await evaluate(`(() => {
      document.getElementById('project-description').value = '';
      document.getElementById('work-form').requestSubmit();
    })()`);
    await new Promise((resolve) => setTimeout(resolve, 250));
  }
  if (scenario.action === "search") {
    await evaluate(`document.getElementById('contest-filter').requestSubmit()`);
    await new Promise((resolve) => setTimeout(resolve, 100));
  }
  if (scenario.action === "save") {
    await evaluate(`document.getElementById('save-draft').click()`);
    await new Promise((resolve) => setTimeout(resolve, 800));
  }
  if (scenario.action === "demo-toast") {
    await evaluate(`document.querySelector('#page-home [data-demo-message]').click()`);
    await new Promise((resolve) => setTimeout(resolve, 100));
  }

  const metrics = await evaluate(`(() => {
    const active = document.querySelector('.page.is-active');
    const visibleButtons = Array.from(active.querySelectorAll('button')).filter((button) => {
      const rect = button.getBoundingClientRect();
      return rect.width > 0 && rect.height > 0;
    });
    const shortButtons = visibleButtons
      .filter((button) => button.getBoundingClientRect().height < 44)
      .map((button) => button.textContent.trim());
    const unnamedButtons = visibleButtons
      .filter((button) => !(button.getAttribute('aria-label') || button.textContent.trim()))
      .length;
    const controls = Array.from(document.querySelectorAll('input, select, textarea'))
      .filter((control) => control.offsetParent !== null);
    const unlabeledControls = controls
      .filter((control) => {
        if (control.getAttribute('aria-label') || control.getAttribute('aria-labelledby')) return false;
        return control.id ? !document.querySelector('label[for="' + control.id + '"]') : true;
      })
      .map((control) => control.id || control.tagName);
    const ids = Array.from(document.querySelectorAll('[id]')).map((element) => element.id);
    const duplicateIds = ids.filter((id, index) => ids.indexOf(id) !== index);
    const toastRect = document.getElementById('toast')?.getBoundingClientRect();
    const queryField = document.querySelector('#contest-query');
    const queryButton = document.querySelector('#contest-filter .button--primary');
    const navLabels = Array.from(document.querySelectorAll('#app-nav .app-nav__item'))
      .map((button) => button.textContent.trim());
    return {
      viewportWidth: window.innerWidth,
      scrollWidth: document.documentElement.scrollWidth,
      pageOverflow: document.documentElement.scrollWidth > window.innerWidth,
      activePage: active?.id,
      heading: active?.querySelector('h1')?.textContent.trim(),
      shortButtons,
      unnamedButtons,
      unlabeledControls,
      duplicateIds,
      navLabels,
      toastVisible: document.getElementById('toast')?.classList.contains('is-visible') ?? false,
      toastTop: toastRect?.top ?? null,
      toastCenterOffset: toastRect
        ? Math.abs((toastRect.left + toastRect.right) / 2 - window.innerWidth / 2)
        : null,
      contestFeedbackVisible: document.getElementById('contest-feedback')?.classList.contains('is-visible') ?? false,
      saveStatus: document.getElementById('save-status')?.textContent.trim() ?? '',
      mobileFilterOrder: queryField && queryButton
        ? queryField.getBoundingClientRect().top < queryButton.getBoundingClientRect().top
        : null,
      errorSummaryVisible: document.getElementById('error-summary')?.classList.contains('is-visible') ?? false
    };
  })()`);

  const screenshot = await send("Page.captureScreenshot", {
    format: "png",
    captureBeyondViewport: false
  });
  const screenshotPath = path.join(evidenceRoot, `${scenario.name}.png`);
  fs.writeFileSync(screenshotPath, Buffer.from(screenshot.data, "base64"));
  const resolvedRole = scenario.role || "student";
  report.push({
    ...scenario,
    ...metrics,
    expectedNav: expectedNav[resolvedRole],
    navMatchesRole: JSON.stringify(metrics.navLabels) === JSON.stringify(expectedNav[resolvedRole]),
    screenshotPath
  });
}

const failures = report.filter((item) =>
  item.pageOverflow ||
  item.shortButtons.length > 0 ||
  item.unnamedButtons > 0 ||
  item.unlabeledControls.length > 0 ||
  item.duplicateIds.length > 0 ||
  !item.navMatchesRole ||
  (item.action === "search" && (!item.contestFeedbackVisible || item.toastVisible)) ||
  (item.action === "save" && (!item.saveStatus.includes("已保存") || item.toastVisible)) ||
  (item.action === "demo-toast" && (!item.toastVisible || item.toastTop < 150 || item.toastTop > 260 || item.toastCenterOffset > 2)) ||
  (item.view === "contests" && item.width <= 720 && item.mobileFilterOrder !== true) ||
  (item.submitEmpty && !item.errorSummaryVisible)
);

const reportPath = path.join(evidenceRoot, "report.json");
fs.writeFileSync(reportPath, JSON.stringify({
  previewUrl,
  generatedAt: new Date().toISOString(),
  runtimeErrors,
  failures,
  results: report
}, null, 2));

socket.close();
chrome.kill();

console.log(JSON.stringify({
  reportPath,
  scenarios: report.length,
  failures: failures.length,
  runtimeErrors: runtimeErrors.length
}, null, 2));

if (failures.length > 0 || runtimeErrors.length > 0) {
  process.exitCode = 1;
}
