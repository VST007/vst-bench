#!/usr/bin/env python3
"""Checks results that people sent: python3 -I ci/check_sent.py <file with the text of one issue>, or - for standard input.
Says whether the numbers are still those that the app wrote (its check code, Send.code in Send.kt). Two results are similar
when their scores are at most 5% apart: python3 -I ci/check_sent.py --similar 800 815"""
import hashlib, pathlib, re, sys


def code(lines):
    h = hashlib.sha256(("VST Bench\n" + "\n".join(lines)).encode()).hexdigest()[:8].upper()
    return h[:4] + "-" + h[4:]


def similar(a, b): return abs(a - b) <= 0.05 * min(a, b)


def check(text):
    lines = [x.strip() for x in text.replace("\r", "").split("\n")]
    try: start = next(i for i, x in enumerate(lines) if x.startswith("Phone: "))
    except StopIteration: return "NO RESULT FOUND"
    end = next((i for i, x in enumerate(lines) if x.startswith("Check code: ")), None)
    if end is None or end < start: return "NO CHECK CODE"
    return "OK, as the app wrote it" if lines[end].removeprefix("Check code: ") == code(lines[start:end]) else "CHANGED after the app wrote it"


if __name__ == "__main__":
    a = sys.argv[1:]
    if a[:1] == ["--test"]:
        # Results as the app writes them today, and the first ones that people sent with version 0.9.9.
        files = sorted((pathlib.Path(__file__).parent / "sent").glob("*.txt"))
        assert len(files) >= 6
        for f in files:
            t = f.read_text(encoding="utf-8").strip()
            assert check(f"Sent from the app, not checked yet.\n\n### Result\n\n```text\n{t}\n```\n").startswith("OK"), f.name
            assert check(re.sub(r"(?m)^(Peak|One core|Score): .*", r"\1: 1,984", t)).startswith("CHANGED"), f.name
        assert similar(800, 840) and similar(840, 800) and not similar(800, 841)
        print("sent results: ok,", len(files), "examples")
    elif a[:1] == ["--similar"]: print("similar" if similar(*(float(x.replace(",", "")) for x in a[1:3])) else "NOT similar")
    else: print(check(sys.stdin.read() if a == ["-"] else open(a[0], encoding="utf-8").read()))
