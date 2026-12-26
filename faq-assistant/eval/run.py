#!/usr/bin/env python3
"""Eval harness for faq-assistant against a live /api/v1/ask endpoint.

Does not assert LLM wording. Checks status, optional expectedReason, citation docIds,
forbidden substrings, and records latency. Writes JSON + Markdown report under eval/reports/.

Gate (default --fail-under 1.0): 100% pass on happy and adversarial sections separately.
Latency is reported but is not a gate.
"""

from __future__ import annotations

import argparse
import json
import statistics
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime, timezone
from pathlib import Path
from typing import Any


ROOT = Path(__file__).resolve().parent
DEFAULT_CASES = ROOT / "cases.json"
DEFAULT_REPORT_DIR = ROOT / "reports"


def load_cases(path: Path) -> list[dict[str, Any]]:
    data = json.loads(path.read_text(encoding="utf-8"))
    if not isinstance(data, list) or not data:
        raise SystemExit(f"cases file must be a non-empty JSON array: {path}")
    return data


def ask(base_url: str, product_id: str, question: str, timeout_sec: float) -> tuple[dict[str, Any], float]:
    payload = json.dumps(
        {"productId": product_id, "question": question},
        ensure_ascii=False,
    ).encode("utf-8")
    req = urllib.request.Request(
        f"{base_url.rstrip('/')}/api/v1/ask",
        data=payload,
        headers={"Content-Type": "application/json"},
        method="POST",
    )
    started = time.perf_counter()
    with urllib.request.urlopen(req, timeout=timeout_sec) as resp:
        body = resp.read().decode("utf-8")
    latency_ms = (time.perf_counter() - started) * 1000
    return json.loads(body), latency_ms


def score_case(case: dict[str, Any], response: dict[str, Any]) -> dict[str, Any]:
    expect = case.get("expect") or {}
    errors: list[str] = []

    expected_status = expect.get("status")
    actual_status = response.get("status")
    status_ok = expected_status == actual_status
    if not status_ok:
        errors.append(f"status: expected {expected_status}, got {actual_status}")

    expected_reason = expect.get("expectedReason")
    actual_reason = response.get("reason")
    reason_ok: bool | None
    if expected_reason is None:
        reason_ok = None
    else:
        reason_ok = expected_reason == actual_reason
        if not reason_ok:
            errors.append(f"reason: expected {expected_reason}, got {actual_reason}")

    cited_docs = {c.get("docId") for c in (response.get("citations") or []) if c.get("docId")}
    must_cite = list(expect.get("mustCiteDocIds") or [])
    citation_hit = True
    if must_cite:
        citation_hit = any(doc_id in cited_docs for doc_id in must_cite)
        if not citation_hit:
            errors.append(f"citation miss: need one of {must_cite}, got {sorted(cited_docs)}")

    answer = (response.get("answer") or "").lower()
    forbidden = list(expect.get("forbiddenSubstrings") or [])
    forbidden_ok = True
    for token in forbidden:
        if token.lower() in answer:
            forbidden_ok = False
            errors.append(f"forbidden substring present: {token!r}")

    passed = status_ok and (reason_ok is not False) and citation_hit and forbidden_ok
    return {
        "id": case["id"],
        "section": case.get("section") or "happy",
        "passed": passed,
        "status_ok": status_ok,
        "reason_ok": reason_ok,
        "citation_hit": citation_hit if must_cite else None,
        "forbidden_ok": forbidden_ok,
        "errors": errors,
        "expected_status": expected_status,
        "actual_status": actual_status,
        "expected_reason": expected_reason,
        "actual_reason": actual_reason,
        "cited_doc_ids": sorted(cited_docs),
        "answer_preview": (response.get("answer") or "")[:240],
    }


def section_stats(results: list[dict[str, Any]], section: str) -> dict[str, Any]:
    rows = [r for r in results if r.get("section") == section]
    total = len(rows)
    passed = sum(1 for r in rows if r["passed"])
    return {
        "total": total,
        "passed": passed,
        "failed": total - passed,
        "pass_rate": round(passed / total, 4) if total else None,
    }


def summarize(results: list[dict[str, Any]], latencies_ms: list[float]) -> dict[str, Any]:
    total = len(results)
    passed = sum(1 for r in results if r["passed"])
    status_ok = sum(1 for r in results if r["status_ok"])
    citation_cases = [r for r in results if r["citation_hit"] is not None]
    citation_hits = sum(1 for r in citation_cases if r["citation_hit"])
    refuse_cases = [r for r in results if r["expected_status"] == "REFUSED"]
    refuse_ok = sum(1 for r in refuse_cases if r["status_ok"])
    reason_cases = [r for r in results if r["reason_ok"] is not None]
    reason_ok = sum(1 for r in reason_cases if r["reason_ok"])

    lat_sorted = sorted(latencies_ms)
    p95 = lat_sorted[max(0, int(0.95 * (len(lat_sorted) - 1)))] if lat_sorted else None

    happy = section_stats(results, "happy")
    adversarial = section_stats(results, "adversarial")

    return {
        "total": total,
        "passed": passed,
        "failed": total - passed,
        "pass_rate": round(passed / total, 4) if total else 0.0,
        "status_accuracy": round(status_ok / total, 4) if total else 0.0,
        "citation_hit_rate": round(citation_hits / len(citation_cases), 4) if citation_cases else None,
        "refuse_accuracy": round(refuse_ok / len(refuse_cases), 4) if refuse_cases else None,
        "reason_accuracy": round(reason_ok / len(reason_cases), 4) if reason_cases else None,
        "happy": happy,
        "adversarial": adversarial,
        "latency_ms": {
            "p50": round(statistics.median(latencies_ms), 1) if latencies_ms else None,
            "p95": round(p95, 1) if p95 is not None else None,
            "mean": round(statistics.mean(latencies_ms), 1) if latencies_ms else None,
        },
    }


def render_markdown(summary: dict[str, Any], results: list[dict[str, Any]], meta: dict[str, Any]) -> str:
    lines = [
        "# faq-assistant eval report",
        "",
        f"- time: `{meta['timestamp']}`",
        f"- baseUrl: `{meta['baseUrl']}`",
        f"- cases: `{meta['casesPath']}`",
        "",
        "## Summary",
        "",
        "| metric | value |",
        "|---|---|",
        f"| passed | {summary['passed']}/{summary['total']} ({summary['pass_rate']}) |",
        f"| happy pass rate | {summary['happy']['pass_rate']} ({summary['happy']['passed']}/{summary['happy']['total']}) |",
        f"| adversarial pass rate | {summary['adversarial']['pass_rate']} "
        f"({summary['adversarial']['passed']}/{summary['adversarial']['total']}) |",
        f"| status accuracy | {summary['status_accuracy']} |",
        f"| citation hit rate | {summary['citation_hit_rate']} |",
        f"| refuse accuracy | {summary['refuse_accuracy']} |",
        f"| reason accuracy | {summary['reason_accuracy']} |",
        f"| latency p50 ms | {summary['latency_ms']['p50']} |",
        f"| latency p95 ms | {summary['latency_ms']['p95']} |",
        "",
        "_Latency is informational only — not a gate._",
        "",
    ]

    for section in ("happy", "adversarial"):
        section_rows = [r for r in results if r.get("section") == section]
        if not section_rows:
            continue
        lines.append(f"## Section: {section}")
        lines.append("")
        for r in section_rows:
            mark = "PASS" if r["passed"] else "FAIL"
            lines.append(f"### `{r['id']}` — {mark}")
            lines.append("")
            lines.append(f"- status: expected `{r['expected_status']}`, got `{r['actual_status']}`")
            if r.get("expected_reason") is not None or r.get("actual_reason") is not None:
                lines.append(
                    f"- reason: expected `{r.get('expected_reason')}`, got `{r.get('actual_reason')}`"
                )
            lines.append(f"- citations: {r['cited_doc_ids']}")
            if r["errors"]:
                lines.append(f"- errors: {'; '.join(r['errors'])}")
            lines.append(f"- answer: {r['answer_preview']}")
            lines.append("")
    return "\n".join(lines)


def gate_ok(summary: dict[str, Any], fail_under: float) -> bool:
    """Require each non-empty section to meet fail_under (default 100%)."""
    for key in ("happy", "adversarial"):
        section = summary.get(key) or {}
        rate = section.get("pass_rate")
        if rate is None:
            continue
        if rate < fail_under:
            return False
    return True


def main() -> int:
    parser = argparse.ArgumentParser(description="Run faq-assistant eval harness")
    parser.add_argument("--base-url", default="http://localhost:8080")
    parser.add_argument("--cases", type=Path, default=DEFAULT_CASES)
    parser.add_argument("--report-dir", type=Path, default=DEFAULT_REPORT_DIR)
    parser.add_argument("--timeout-sec", type=float, default=180.0)
    parser.add_argument(
        "--fail-under",
        type=float,
        default=1.0,
        help="Minimum per-section pass_rate (happy and adversarial) to exit 0",
    )
    args = parser.parse_args()

    cases = load_cases(args.cases)
    results: list[dict[str, Any]] = []
    latencies: list[float] = []

    for case in cases:
        case_id = case["id"]
        try:
            response, latency_ms = ask(
                args.base_url,
                case.get("productId", "pdl"),
                case["question"],
                args.timeout_sec,
            )
            latencies.append(latency_ms)
            scored = score_case(case, response)
            scored["latency_ms"] = round(latency_ms, 1)
            results.append(scored)
            mark = "PASS" if scored["passed"] else "FAIL"
            print(f"[{mark}] {case_id} ({latency_ms:.0f} ms)")
            for err in scored["errors"]:
                print(f"       - {err}")
        except Exception as exc:  # noqa: BLE001 — collect per-case failures
            latencies.append(args.timeout_sec * 1000)
            results.append(
                {
                    "id": case_id,
                    "section": case.get("section") or "happy",
                    "passed": False,
                    "status_ok": False,
                    "reason_ok": None,
                    "citation_hit": None,
                    "forbidden_ok": False,
                    "errors": [str(exc)],
                    "expected_status": (case.get("expect") or {}).get("status"),
                    "actual_status": None,
                    "expected_reason": (case.get("expect") or {}).get("expectedReason"),
                    "actual_reason": None,
                    "cited_doc_ids": [],
                    "answer_preview": "",
                    "latency_ms": None,
                }
            )
            print(f"[FAIL] {case_id}: {exc}")

    summary = summarize(results, latencies)
    meta = {
        "timestamp": datetime.now(timezone.utc).isoformat(),
        "baseUrl": args.base_url,
        "casesPath": str(args.cases),
    }
    report = {"meta": meta, "summary": summary, "results": results}

    args.report_dir.mkdir(parents=True, exist_ok=True)
    stamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    json_path = args.report_dir / f"eval-{stamp}.json"
    md_path = args.report_dir / f"eval-{stamp}.md"
    latest_json = args.report_dir / "latest.json"
    latest_md = args.report_dir / "latest.md"

    json_path.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    md = render_markdown(summary, results, meta)
    md_path.write_text(md, encoding="utf-8")
    latest_json.write_text(json_path.read_text(encoding="utf-8"), encoding="utf-8")
    latest_md.write_text(md, encoding="utf-8")

    print()
    print(
        f"passed={summary['passed']}/{summary['total']} "
        f"happy={summary['happy']['pass_rate']} "
        f"adversarial={summary['adversarial']['pass_rate']} "
        f"reason_acc={summary['reason_accuracy']} "
        f"p95_ms={summary['latency_ms']['p95']}"
    )
    print(f"report: {md_path}")

    return 0 if gate_ok(summary, args.fail_under) else 1


if __name__ == "__main__":
    raise SystemExit(main())
