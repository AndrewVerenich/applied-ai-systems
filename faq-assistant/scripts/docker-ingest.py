#!/usr/bin/env python3
import json
import os
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

BASE_URL = os.environ.get("BASE_URL", "http://faq-assistant:8080").rstrip("/")
PRODUCT_ID = os.environ.get("PRODUCT_ID", "pdl")
DOCS_DIR = Path(os.environ.get("DOCS_DIR", f"/docs/{PRODUCT_ID}"))


def wait_healthy(timeout_sec: int = 180) -> None:
    url = f"{BASE_URL}/actuator/health"
    deadline = time.time() + timeout_sec
    while time.time() < deadline:
        try:
            with urllib.request.urlopen(url, timeout=3) as resp:
                body = resp.read().decode("utf-8")
                if '"status":"UP"' in body or '"status": "UP"' in body:
                    print(f"Healthy: {url}")
                    return
        except Exception:
            pass
        time.sleep(2)
    raise SystemExit(f"Timeout waiting for {url}")


def post_document(doc_id: str, title: str, content: str) -> None:
    payload = json.dumps(
        {
            "productId": PRODUCT_ID,
            "docId": doc_id,
            "title": title,
            "content": content,
        },
        ensure_ascii=False,
    ).encode("utf-8")
    req = urllib.request.Request(
        f"{BASE_URL}/api/v1/documents",
        data=payload,
        headers={"Content-Type": "application/json"},
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=120) as resp:
        print(f"Ingested {doc_id}: {resp.status} {resp.read().decode('utf-8')}")


def main() -> int:
    wait_healthy()
    files = sorted(DOCS_DIR.glob("*.md"))
    if not files:
        print(f"No markdown files in {DOCS_DIR}", file=sys.stderr)
        return 1
    for path in files:
        text = path.read_text(encoding="utf-8")
        title = next(
            (line[2:].strip() for line in text.splitlines() if line.startswith("# ")),
            path.stem,
        )
        print(f"→ {path.name}")
        try:
            post_document(path.stem, title, text)
        except urllib.error.HTTPError as exc:
            print(exc.read().decode("utf-8", errors="replace"), file=sys.stderr)
            raise
    print("Ingest complete")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
