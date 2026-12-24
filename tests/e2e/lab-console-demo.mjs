/**
 * lab-console 有头演示：真实窗口、慢速点击，全程肉眼可见
 * 跑完浏览器不关闭，留在桌面供人工继续操作
 * 运行: node tests/e2e/lab-console-demo.mjs
 */
import puppeteer from "puppeteer-core";

const BASE = "http://127.0.0.1:9090/api/ragent";
const GOLDEN = "/home/zxving/projects/ragent/data/eval/golden-demo.jsonl";
const step = (m) => console.log("▸ " + m);

const browser = await puppeteer.launch({
  executablePath: "/usr/bin/chromium",
  headless: false,
  defaultViewport: null,                 // 跟随窗口
  args: ["--no-sandbox", "--disable-dev-shm-usage", "--start-maximized", "--window-size=1280,900"],
  slowMo: 350,                           // 每个动作放慢，肉眼可跟
});
const page = (await browser.pages())[0] || await browser.newPage();
page.setDefaultTimeout(180000);

step("打开测试台 " + BASE + "/rag/lab/console");
await page.goto(BASE + "/rag/lab/console", { waitUntil: "networkidle2" });

step("登录 admin");
await page.bringToFront();
await page.click("#btnLogin");
await page.waitForFunction(() => !document.getElementById("loginTag").classList.contains("hidden"));
console.log("  ✓ 已登录");

step("① 三场景检索对比——流式渲染：spring_ai/langchain4j 秒出，native（LLM 前置）最后收尾");
await page.click("#btnLab");
await page.waitForFunction(() => document.querySelectorAll("#labCharts .gbar").length > 0, { polling: 500 });
console.log("  ✓ 第一个场景已出图（约 2s）");
await page.waitForFunction(() => document.querySelectorAll("#labSteps .pstep.done").length >= 3
  || document.getElementById("labErr").textContent.length > 0, { polling: 2000 });
const verdict = await page.$eval("#labVerdict", el => el.textContent.trim());
console.log("  ✓ 结论:", verdict.replace(/<[^>]+>/g, ""));
await page.evaluate(() => document.getElementById("labTable").scrollIntoView({ block: "center" }));

step("② 通道 A/B 回归（vector_only / hybrid）");
await page.evaluate(() => document.getElementById("btnEval").scrollIntoView({ block: "center" }));
await page.click("#btnEval");
await page.waitForFunction(() => document.querySelectorAll("#evalCharts .gbar").length > 0, { polling: 2000 });
console.log("  ✓ A/B 图渲染完成");

step("③ 生成链冒烟（langchain4j · 完整编排）——数秒");
await page.evaluate(() => document.getElementById("smokeSc").scrollIntoView({ block: "center" }));
await page.select("#smokeSc", "langchain4j");
await page.click("#btnSmoke");
await page.waitForFunction(() =>
  !document.getElementById("smokeOut").classList.contains("hidden")
  && document.getElementById("smokeOut").textContent.trim().length > 10, { polling: 2000 });
const answer = await page.$eval("#smokeOut", el => el.textContent.trim());
console.log("  ✓ 答案:", answer.slice(0, 80) + (answer.length > 80 ? "…" : ""));

step("换 spring_ai 再冒烟一次");
await page.select("#smokeSc", "spring_ai");
await page.click("#btnSmoke");
await page.waitForFunction(() => {
  const out = document.getElementById("smokeOut");
  return !out.classList.contains("hidden") && out.textContent.trim().length > 10;
}, { polling: 2000 });
console.log("  ✓ spring_ai 答案已渲染");

step("展开名词速查，滚到底给你看");
await page.$$eval("details.gloss", els => els.forEach(e => e.open = true));
await page.evaluate(() => document.querySelector("details.gloss").scrollIntoView({ block: "start" }));

console.log("\n✔ 演示完成——浏览器留在桌面，你可以自己改问题/勾场景继续玩");
await page.close().catch(() => {});      // 先关页面，清掉挂着的 waitForFunction，避免 frame detach 崩溃
await browser.disconnect();              // 只断开控制，不关浏览器
process.exit(0);
