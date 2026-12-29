#!/usr/bin/env python3
"""Checks results that people sent: python3 -I ci/check_sent.py <file with the text of one issue>, or - for standard input.
Says whether the numbers are still those that the app wrote (its check code, Send.code in Send.kt). Two results are similar
when their scores are at most 5% apart: python3 -I ci/check_sent.py --similar 800 815"""
import hashlib, re, sys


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


EXAMPLE = """Phone: Samsung S26 Ultra (SM-S948B)
Android: 16
Chip: QTI SM8850
Memory: 11.0 GB
Test: CPU heat test, 20 minutes
Peak: 1,084
After 20 minutes: 559, keeps 52%
Big cores: 4.6 → 2.3 GHz
Small cores: 3.5 → 1.8 GHz
Power mode: Normal (Standard)
Battery at the start: 84%, 27.1 °C
Heat warning from phone: None given
App: VST Bench 0.9.8, CPU test version 2"""

if __name__ == "__main__":
    a = sys.argv[1:]
    if a[:1] == ["--test"]:
        c = code(EXAMPLE.split("\n"))
        assert check(f"### Result\n\n```text\n{EXAMPLE}\nCheck code: {c}\n```").startswith("OK")
        assert check(f"{EXAMPLE.replace('1,084', '1,984')}\nCheck code: {c}").startswith("CHANGED")
        assert similar(800, 840) and similar(840, 800) and not similar(800, 841)
        print(c)
    elif a[:1] == ["--similar"]: print("similar" if similar(*(float(x.replace(",", "")) for x in a[1:3])) else "NOT similar")
    else: print(check(sys.stdin.read() if a == ["-"] else open(a[0], encoding="utf-8").read()))
