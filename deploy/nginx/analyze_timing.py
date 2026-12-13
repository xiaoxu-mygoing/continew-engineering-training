"""Summarize the project's Nginx training-timing.log using Python's standard library."""

import argparse
from collections import Counter
import json
import math
from pathlib import Path
import re
import sys


UPSTREAM_SEPARATOR = re.compile(r",\s*|\s+:\s+")
SAMPLE_LIMIT = 10


def milliseconds(seconds):
    if seconds == "-":
        return None
    value = float(seconds) * 1000
    if not math.isfinite(value) or value < 0:
        raise ValueError("invalid duration")
    return round(value, 3)


def p95(values):
    if values:
        return sorted(values)[math.ceil(len(values) * 0.95) - 1]
    return None


def summarize(lines, path, request_id, slow_ms):
    groups = {}
    incidents = []
    skipped = 0
    for line in lines:
        if not line.strip():
            continue
        try:
            entry = json.loads(line)
            route = entry["path"]
            method = entry["method"]
            identifier = entry["request_id"]
            status = entry["status"]
            if isinstance(status, str) and status.isdecimal():
                status = int(status)
            if not isinstance(status, int) or not 100 <= status <= 599:
                raise ValueError("invalid HTTP status")
            elapsed = milliseconds(entry["request_seconds"])
            upstream_attempts = UPSTREAM_SEPARATOR.split(entry["upstream_status"])
            upstream_times = [milliseconds(value)
                              for value in UPSTREAM_SEPARATOR.split(entry["upstream_response_seconds"])]
            time = entry["time"]
            upstream = entry["upstream"]
            if not all(isinstance(field, str) and field for field in (method, route, identifier, time, upstream)):
                raise ValueError("invalid log fields")
            if elapsed is None:
                raise ValueError("missing gateway time")
        except (KeyError, TypeError, ValueError, OverflowError):
            skipped += 1
            continue
        if (path and route != path) or (request_id and identifier != request_id):
            continue

        group = groups.setdefault((method, route), {
            "status_counts": Counter(), "slow": 0, "upstream_retries": 0,
            "request_times": [], "upstream_times": [],
        })
        group["status_counts"][status] += 1
        retries = len(upstream_attempts) - 1
        group["upstream_retries"] += retries
        # For an upgraded connection, request_time describes the entire session.
        slow = status != 101 and elapsed >= slow_ms
        group["slow"] += int(slow)
        if status != 101:
            group["request_times"].append(elapsed)
            completed_times = [value for value in upstream_times if value is not None]
            if completed_times:
                group["upstream_times"].append(round(sum(completed_times), 3))
        if (slow or status >= 500 or retries or request_id) and len(incidents) < SAMPLE_LIMIT:
            incidents.append({
                "time": time, "request_id": identifier, "method": method, "path": route,
                "status": status, "request_ms": elapsed, "upstream": upstream,
                "upstream_status": upstream_attempts, "upstream_response_ms": upstream_times,
                "upstream_connect_seconds": entry.get("upstream_connect_seconds"),
                "upstream_header_seconds": entry.get("upstream_header_seconds"),
            })

    routes = []
    for (method, route), data in groups.items():
        statuses = data["status_counts"]
        routes.append({
            "method": method, "path": route, "requests": sum(statuses.values()),
            "status_counts": dict(sorted(statuses.items())),
            "client_errors": sum(count for code, count in statuses.items() if 400 <= code < 500),
            "server_errors": sum(count for code, count in statuses.items() if 500 <= code < 600),
            "slow": data["slow"], "upstream_retries": data["upstream_retries"],
            "request_p95_ms": p95(data["request_times"]),
            "upstream_total_p95_ms": p95(data["upstream_times"]),
        })
    routes.sort(key=lambda route: (-route["server_errors"], -route["slow"], -route["requests"], route["path"]))
    return {"slow_ms": slow_ms, "unparsed_lines": skipped, "routes": routes, "samples": incidents}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", help="path to training-timing.log, or - for stdin")
    parser.add_argument("--path", help="exact gateway path, excluding query parameters")
    parser.add_argument("--request-id", help="only show the given X-Request-Id")
    parser.add_argument("--slow-ms", type=float, default=250)
    args = parser.parse_args()
    if not math.isfinite(args.slow_ms) or args.slow_ms <= 0:
        parser.error("--slow-ms must be a positive finite number")
    if args.log == "-":
        report = summarize(sys.stdin, args.path, args.request_id, args.slow_ms)
    else:
        with Path(args.log).open(encoding="utf-8-sig", errors="replace") as lines:
            report = summarize(lines, args.path, args.request_id, args.slow_ms)
    print(json.dumps(report, ensure_ascii=True, indent=2))


if __name__ == "__main__":
    main()
