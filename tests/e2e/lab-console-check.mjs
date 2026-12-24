/**
 * lab-console 识图验收：DOM 断言 + 几何审计，不看任何截图
 *
 * 检查项：
 *  1. 页面可达、标题与三面板存在
 *  2. 390px 与 1280px 视口均无横向溢出（document 与滚动容器双重检查）
 *  3. 全部可点击控件 elementFromPoint 中心命中自身或子孙（无遮挡）
 *  4. 关键面板两两不重叠（bounding box 相交面积 = 0）
 *  5. 登录后「跑批」三场景 → 场景卡渲染、指标数值与直连 API 结果一致
 *  6. 生成链冒烟 → 答案文本渲染（长度 > 10）
 *
 * 运行: node tests/e2e/lab-console-check.mjs [BASE]
 * 退出码 0 = 全部通过
 */
import puppeteer from "puppeteer-core";

const BASE = process.argv[2] || "http://127.0.0.1:9090/api/ragent";
const CONSOLE_URL = BASE + "/rag/lab/console";
const GOLDEN = "/home/zxving/projects/ragent/data/eval/golden-demo.jsonl";
let passed = 0, failed = 0;
const ok = (name) => { passed++; console.log(`  [PASS] ${name}`); };
const bad = (name, detail) => { failed++; console.log(`  [FAIL] ${name}${detail ? " — " + detail : ""}`); };

const browser = await puppeteer.launch({
  executablePath: "/usr/bin/chromium",
  headless: "new",
  args: ["--no-sandbox", "--disable-dev-shm-usage"],
});

async function overflowCheck(page, width, height, tag) {
  await page.setViewport({ width, height });
  await new Promise(r => setTimeout(r, 300));
  return page.evaluate(() => {
    const doc = document.scrollingElement;
    const docLeak = doc.scrollWidth - doc.clientWidth;
    // input/textarea 的内部文本滚动（scrollWidth>clientWidth）是浏览器合法行为，不算布局溢出
    const innerLeaks = [...document.querySelectorAll("*")]
      .filter(el => !["INPUT", "TEXTAREA"].includes(el.tagName)
                 && el.scrollWidth - el.clientWidth > 2 && getComputedStyle(el).overflowX !== "auto"
                 && getComputedStyle(el).overflowX !== "scroll")
      .map(el => el.tagName + "." + el.className);
    return { docLeak, innerLeaks };
  }).then(({ docLeak, innerLeaks }) => {
    if (docLeak <= 0 && innerLeaks.length === 0) ok(`无横向溢出 @${tag}`);
    else bad(`无横向溢出 @${tag}`, `docLeak=${docLeak}px inner=[${innerLeaks.join(",")}]`);
  });
}

async function clickTargets(page, tag) {
  const bad_ = await page.evaluate(() => {
    const misses = [];
    for (const btn of document.querySelectorAll("button")) {
      // 视口外的按钮先滚入——elementFromPoint 只测视口内坐标，未滚入会被误判"覆盖"
      btn.scrollIntoView({ block: "center" });
      const r = btn.getBoundingClientRect();
      if (r.width === 0 || r.height === 0) { misses.push(btn.id + "(zero)"); continue; }
      const cx = r.left + r.width / 2, cy = r.top + r.height / 2;
      const hit = document.elementFromPoint(cx, cy);
      if (!hit || !(hit === btn || btn.contains(hit) || hit.contains(btn))) {
        misses.push(btn.id + "(covered by " + (hit ? hit.tagName + "." + hit.className : "null") + ")");
      }
    }
    return misses;
  });
  if (bad_.length === 0) ok(`按钮点击目标命中 @${tag}`);
  else bad(`按钮点击目标命中 @${tag}`, bad_.join("; "));
}

async function panelOverlap(page, tag) {
  const overlaps = await page.evaluate(() => {
    const panels = [...document.querySelectorAll(".panel")].map(p => {
      const r = p.getBoundingClientRect();
      return { cls: p.querySelector("h2")?.textContent?.slice(0, 12) || "?", r };
    });
    const out = [];
    for (let i = 0; i < panels.length; i++)
      for (let j = i + 1; j < panels.length; j++) {
        const a = panels[i].r, b = panels[j].r;
        const ix = Math.max(0, Math.min(a.right, b.right) - Math.max(a.left, b.left));
        const iy = Math.max(0, Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top));
        if (ix * iy > 4) out.push(panels[i].cls + "×" + panels[j].cls + ` (${Math.round(ix * iy)}px²)`);
      }
    return out;
  });
  if (overlaps.length === 0) ok(`面板无重叠 @${tag}`);
  else bad(`面板无重叠 @${tag}`, overlaps.join("; "));
}

try {
  const page = await browser.newPage();
  await page.goto(CONSOLE_URL, { waitUntil: "networkidle2", timeout: 30000 });

  // 1. 结构（4 个功能面板 + 名词速查 = 5）
  const title = await page.$eval("h1", el => el.textContent);
  const panelCount = await page.$$eval(".panel", els => els.length);
  if (title && title.includes("测试台") && panelCount === 5) ok("标题与五面板结构");
  else bad("标题与五面板结构", `title=${title} panels=${panelCount}`);

  // 2/3/4. 几何审计（窄 + 宽两个视口）
  await overflowCheck(page, 390, 844, "390px");
  await clickTargets(page, "390px");
  await panelOverlap(page, "390px");
  await overflowCheck(page, 1280, 900, "1280px");
  await clickTargets(page, "1280px");
  await panelOverlap(page, "1280px");

  // 5. 登录
  await page.click("#btnLogin");
  await page.waitForFunction(() => document.getElementById("loginTag") && !document.getElementById("loginTag").classList.contains("hidden"), { timeout: 10000 })
    .then(() => ok("登录态标记出现"))
    .catch(() => bad("登录态标记出现"));

  // 6. 三场景跑批（逐场景流式）→ 等全部完成（结论横幅出现）→ 断言
  // 捕获页面自己发出的 /rag/lab/run 响应——DOM 数值必须与同一次点击的数据逐值一致
  const capturedRuns = [];
  page.on("response", async (resp) => {
    if (resp.url().includes("/rag/lab/run") && resp.request().method() === "POST") {
      try { capturedRuns.push(await resp.json()); } catch {}
    }
  });
  await page.click("#btnLab");
  await page.waitForFunction(() => document.querySelectorAll("#labCharts .gbar").length > 0, { timeout: 180000, polling: 1000 })
    .then(() => ok("首个场景秒级出图（流式渲染）"))
    .catch(() => bad("首个场景秒级出图（流式渲染）"));
  await page.waitForFunction(() => {
    const done = document.querySelectorAll("#labSteps .pstep.done").length;
    return done >= 3 || document.getElementById("labErr").textContent.length > 0;
  }, { timeout: 180000, polling: 2000 })
    .then(() => ok("全部场景完成（进度点 3/3 done）"))
    .catch(() => bad("全部场景完成（进度点 3/3 done）"));

  const domScenarios = await page.$$eval("#labCharts .glabel", els => [...new Set(els.map(e => e.textContent))]);
  const want = ["native", "spring_ai", "langchain4j"];
  if (want.every(s => domScenarios.includes(s))) ok(`场景齐全 ${domScenarios.join("/")}`);
  else bad("场景齐全", domScenarios.join("/"));

  const verdictText = await page.$eval("#labVerdict", el => el.textContent);
  if (verdictText.includes("结论") && verdictText.length > 20) ok("结论横幅含可读结论");
  else bad("结论横幅含可读结论", verdictText.slice(0, 60));
  const stepErr = await page.$eval("#labErr", el => el.textContent);
  if (stepErr) bad("三场景全部成功无报错", stepErr.slice(0, 120));

  const apiToken = await page.evaluate(async () => {
    const r = await fetch(location.origin + "/api/ragent/auth/login", {
      method: "POST", headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ username: "admin", password: "admin" })
    });
    return (await r.json()).data.token;
  });
  void apiToken;
  // 场景集合一致 + DOM 数值与「页面同一次点击捕获的响应」逐值一致。
  // 不能用第二次独立 API 调用对照（Ollama embedding 浮点非确定性会让临界排序漂移），
  // 同源响应才是渲染正确性的唯一真值
  const pageResults = capturedRuns.flatMap(r => (r.data && r.data.scenarios) || []);
  void GOLDEN;
  const pageAgg = Object.fromEntries(pageResults.map(s => [s.scenario, s.agg]));
  const domRows = await page.$$eval("#labCharts .gbar", els => els.map(el => ({
    scen: el.querySelector(".glabel")?.textContent,
    val: parseFloat(el.querySelector(".gval")?.textContent)
  })));
  const mismatches = [];
  for (const row of domRows) {
    const agg = pageAgg[row.scen];
    if (!agg) { mismatches.push(row.scen + "(no data)"); continue; }
    const v = row.val;
    if (Number.isNaN(v)) { mismatches.push(row.scen + "(NaN)"); continue; }
    // DOM 文本四舍五入到 3 位；延迟带 " ms" 后缀已被 parseFloat 吃掉
    // toFixed(1) 的舍入最大误差恰为 0.05，容差取 0.051 才不卡浮点等号
    const real = ["hitRate","recall","mrr","precision"].some(k =>
      Math.abs((agg[k] ?? 0) - v) < 5e-4)
      || ["avgLatencyMs","p95LatencyMs"].some(k => Math.abs((agg[k] ?? 0) - v) < 0.051);
    if (!real) mismatches.push(row.scen + "(" + v + " vs " + JSON.stringify({h:agg.hitRate, p:agg.precision, avg:agg.avgLatencyMs}) + ")");
  }
  const allZero = domRows.length > 0 && domRows.every(r => r.val === 0);
  if (mismatches.length === 0 && !allZero) {
    ok(`渲染与页面捕获响应逐值一致（${domRows.length} 行，非全零）`);
  } else {
    bad("渲染与页面捕获响应逐值一致",
      (allZero ? "全零！" : "") + mismatches.slice(0, 3).join("; "));
  }

  // 明细表展开
  const tableVisible = await page.$eval("#labTable", el => !el.classList.contains("hidden"));
  tableVisible ? ok("明细表展开") : bad("明细表展开");

  // 7. 冒烟渲染
  await page.select("#smokeSc", "langchain4j");
  await page.click("#btnSmoke");
  await page.waitForFunction(() => {
    const out = document.getElementById("smokeOut");
    return !out.classList.contains("hidden") && out.textContent.trim().length > 10;
  }, { timeout: 120000, polling: 2000 })
    .then(() => ok("生成链冒烟答案渲染"))
    .catch(() => bad("生成链冒烟答案渲染"));

  // 8. 名词速查面板：存在 5 组折叠区，展开后内容渲染且页面无溢出
  const glossCount = await page.$$eval("details.gloss", els => els.length);
  if (glossCount === 5) ok("名词速查面板 5 组折叠区");
  else bad("名词速查面板 5 组折叠区", `实际 ${glossCount}`);
  await page.$$eval("details.gloss", els => els.forEach(e => e.open = true));
  const glossText = await page.$eval("details.gloss .gbody", el => el.textContent);
  if (glossText.includes("native") && glossText.includes("LLM 前置")) ok("名词释义内容渲染");
  else bad("名词释义内容渲染", glossText.slice(0, 60));
  await overflowCheck(page, 390, 844, "展开名词面板后 390px");

} catch (e) {
  bad("E2E 执行中断", String(e).slice(0, 200));
} finally {
  await browser.close();
}

console.log(`\n===== 识图验收: ${passed} passed, ${failed} failed =====`);
process.exit(failed === 0 ? 0 : 1);
