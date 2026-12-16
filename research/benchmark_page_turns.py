#!/usr/bin/env python3
"""Measure Inkframe debug draw callbacks on an already-open comic in full-page mode."""

import argparse
import math
import re
import subprocess
import time
import uuid
import xml.etree.ElementTree as ET


def adb(serial, *args):
    return subprocess.check_output(["adb", "-s", serial, *map(str, args)], text=True)


def get_screen(serial):
    path = "/data/local/tmp/inkframe-benchmark.xml"
    adb(serial, "shell", "uiautomator", "dump", path)
    root = ET.fromstring(adb(serial, "shell", "cat", path))
    return [node for node in root.iter("node") if node.get("package") == "dev.inkframe"]


def location(screen):
    for node in screen:
        match = re.fullmatch(r"Page (\d+) of (\d+)\. Activate to show reader controls\.",
                             node.get("content-desc", ""))
        if match:
            return tuple(map(int, match.groups())), node
    raise RuntimeError("Open a comic in full-page mode before running the benchmark.")


def center(node):
    left, top, right, bottom = map(int, re.findall(r"\d+", node.get("bounds", "")))
    return (left + right) // 2, (top + bottom) // 2


def control(screen, label):
    return next((node for node in screen if node.get("content-desc") == label), None)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial")
    parser.add_argument("--distance", type=int, default=6)
    parser.add_argument("--dwell", type=float, default=0.7,
                        help="Seconds between turns, including time for prefetch")
    parser.add_argument("--backward-first", action="store_true",
                        help="Start with Previous, useful after a fresh reader open that prefetches forward")
    args = parser.parse_args()
    if args.distance < 1 or args.dwell < 0.3:
        parser.error("Use a positive distance and at least 0.3 s between turns.")
    serial = args.serial
    screen = get_screen(serial)
    (start, total), artwork = location(screen)
    controls_were_visible = control(screen, "Next") is not None
    if not controls_were_visible:
        adb(serial, "shell", "input", "tap", *center(artwork))
        screen = get_screen(serial)
    backward = args.backward_first or start + args.distance > total
    remaining = start - 1 if backward else total - start
    if remaining < args.distance:
        parser.error("There are too few pages in the selected direction.")
    labels = ("Previous", "Next") if backward else ("Next", "Previous")
    controls = [control(screen, label) for label in labels]
    if any(node is None for node in controls):
        raise RuntimeError("Reader navigation controls are unavailable.")
    marker = f"benchmark-{uuid.uuid4().hex}"
    adb(serial, "shell", "log", "-p", "d", "-t", "InkframePerf", marker)
    for node in controls:
        x, y = center(node)
        for _ in range(args.distance):
            adb(serial, "shell", "input", "tap", x, y)
            time.sleep(args.dwell)
    (end, _), _ = location(get_screen(serial))
    if end != start:
        raise RuntimeError(f"Reader stopped at page {end}; original page was {start}.")
    trace = adb(serial, "shell", "logcat", "-d", "-s", "InkframePerf:D")
    if marker not in trace:
        raise RuntimeError("Benchmark start marker is missing from logcat.")
    samples = re.findall(r"page boundary input-to-draw ms=(\d+) prefetched=(true|false)",
                         trace.split(marker, 1)[1])
    if len(samples) != args.distance * 2:
        raise RuntimeError(f"Expected {args.distance * 2} draw samples, found {len(samples)}.")
    print(f"Restored page {start} of {total}. Samples measure app input handler to draw callback.")
    print("Samples (ms, cache hit): " + ", ".join(f"{value}/{hit}" for value, hit in samples))
    for cached in ("true", "false"):
        values = sorted(int(value) for value, hit in samples if hit == cached)
        if values:
            percentile = lambda p: values[math.ceil(p * len(values)) - 1]
            print(f"cache_hit={cached} n={len(values)} p50={percentile(.50)} ms "
                  f"p95={percentile(.95)} ms max={max(values)} ms")
        else:
            print(f"cache_hit={cached} n=0")
    if not controls_were_visible:
        adb(serial, "shell", "input", "tap", *center(artwork))


if __name__ == "__main__":
    main()
