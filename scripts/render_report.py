#!/usr/bin/env python3
# 评测/实验室 JSONL → 单文件 HTML 图形化报告（纯标准库，无 CDN，离线可看）
# 用法: python3 scripts/render_report.py <jsonl...> [-o out.html]
import argparse
import html
import json
import sys
from pathlib import Path

METRICS = [("hitRate", "HitRate"), ("recall", "Recall"), ("mrr", "MRR"), ("precision", "Precision")]
LAT = [("avgLatencyMs", "avg latency"), ("p95LatencyMs", "p95 latency")]
BAR_COLOR = {"native": "#4a6fa5", "spring_ai": "#c47f3d", "langchain4j": "#5d8a66",
             "vector_only": "#4a6fa5", "hybrid": "#c47f3d"}


def load_summaries(paths):
    summaries = []
    for p in paths:
        for line in Path(p).read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if not line or line.startswith("#"):
                continue
            try:
                row = json.loads(line)
            except json.JSONDecodeError:
                continue
            if row.get("summary"):
                summaries.append(row)
    return summaries


def fmt(v):
    return f"{v:.3f}" if isinstance(v, float) and v <= 1.5 else f"{v:.1f}"


def hbar(group_rows, label_key, max_v, unit=""):
    """group_rows: [(scenario, metric_key)]；一行一个场景的水平条形组，按 max_v 归一"""
    rows = []
    for scen_name, key in group_rows:
        r = scen_row[scen_name]
        v = max(r.get(key, 0), 0)
        w = int(320 * (v / max_v)) if max_v else 0
        color = BAR_COLOR.get(scen_name, "#666")
        rows.append(
            f'<div class="brow"><span class="blabel">{html.escape(scen_name)}</span>'
            f'<span class="btrack"><span class="bbar" style="width:{w}px;background:{color}"></span></span>'
            f'<span class="bval">{fmt(v)}{unit}</span></div>')
    return f'<div class="bgroup"><div class="btitle">{html.escape(label_key)}</div>{"".join(rows)}</div>'


def render(summaries):
    global scen_row
    scen = []
    for r in summaries:
        s = r["scenario"]
        if s in scen:
            continue
        scen.append(s)
    rows_by_scen = {r["scenario"]: r for r in summaries}
    scen_row = rows_by_scen

    metric_groups = "".join(
        hbar([(s, k) for s in scen], label, 1.0)
        for k, label in METRICS)

    latency_groups = "".join(
        hbar([(s, k) for s in scen], label, max(rows_by_scen[s].get(k, 0) for s in scen) or 1.0, unit=" ms")
        for k, label in LAT)

    header = "".join(f"<th>{html.escape(s)}</th>" for s in scen)
    body = "".join(
        "<tr><td>" + label + "</td>" + "".join(
            f'<td class="num">{fmt(rows_by_scen[s].get(k, "-"))}</td>' for s in scen) + "</tr>"
        for k, label in METRICS + LAT)

    cases = summaries[0].get("cases", "?")
    topk = summaries[0].get("topK", "?")
    return f"""<!doctype html>
<html lang="zh"><head><meta charset="utf-8">
<title>RAG 实验报告</title>
<style>
 body {{ font: 14px/1.6 -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif;
        max-width: 860px; margin: 24px auto; color: #1c2733; padding: 0 16px; }}
 h1 {{ font-size: 20px; border-bottom: 2px solid #1c2733; padding-bottom: 8px; }}
 .meta {{ color: #5a6a7a; margin-bottom: 18px; }}
 .panel {{ border: 1px solid #d4dce4; border-radius: 6px; padding: 16px 20px; margin-bottom: 20px; }}
 .panel h2 {{ font-size: 15px; margin: 0 0 12px; }}
 .bgroup {{ margin-bottom: 14px; }}
 .btitle {{ font-weight: 600; margin-bottom: 4px; }}
 .brow {{ display: flex; align-items: center; margin: 3px 0; }}
 .blabel {{ width: 110px; color: #40506a; }}
 .btrack {{ width: 330px; background: #eef2f6; border-radius: 3px; height: 16px; }}
 .bbar {{ display: block; height: 16px; border-radius: 3px; }}
 .bval {{ margin-left: 8px; font-variant-numeric: tabular-nums; }}
 table {{ border-collapse: collapse; width: 100%; }}
 th, td {{ border-bottom: 1px solid #e2e8ee; padding: 6px 10px; text-align: left; }}
 th {{ background: #f4f7fa; }}
 td.num {{ font-variant-numeric: tabular-nums; }}
 .foot {{ color: #7a8a9a; font-size: 12px; margin-top: 14px; }}
</style></head><body>
<h1>RAG 检索实验报告</h1>
<div class="meta">用例 {html.escape(str(cases))} 条 · topK {html.escape(str(topk))} ·
场景 {html.escape(", ".join(scen))}</div>
<div class="panel"><h2>检索质量指标（越接近 1 越好）</h2>{metric_groups}</div>
<div class="panel"><h2>检索延迟（越低越好；native 含改写+意图的 LLM 前置，与框架直连不在一个量级）</h2>{latency_groups}</div>
<div class="panel"><h2>数值明细</h2>
<table><tr><th>指标</th>{header}</tr>{body}</table>
<div class="foot">数据源 summary 行 · 生成于 {html.escape(__import__('datetime').datetime.now().strftime("%Y-%m-%d %H:%M"))}</div>
</div>
</body></html>"""


def main():
    ap = argparse.ArgumentParser(description="render lab/eval JSONL summary lines as a standalone HTML report")
    ap.add_argument("jsonl", nargs="+", help="one or more summary-bearing JSONL files")
    ap.add_argument("-o", "--out", default=None, help="output html path (default: <first jsonl>.report.html)")
    args = ap.parse_args()

    summaries = load_summaries(args.jsonl)
    if not summaries:
        print("no summary lines found", file=sys.stderr)
        sys.exit(1)
    out = args.out or str(Path(args.jsonl[0]).with_suffix(".report.html"))
    Path(out).write_text(render(summaries), encoding="utf-8")
    print(f"report written: {out} ({len(summaries)} scenarios)")


if __name__ == "__main__":
    main()
