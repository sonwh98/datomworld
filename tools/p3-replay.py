#!/usr/bin/env python3
"""Submit unchanged U1 batches to the native ABI and compare GPU evidence."""

import argparse
import base64
import ctypes as ffi
import hashlib
import itertools
import json
import math
import struct
import subprocess
import sys
import time
from pathlib import Path

FACT_HEADER = struct.Struct("<HHQII")
READBACK = struct.Struct("<BIIIIQI")
LANES = ("metal", "chrome", "vulkan")
BACKENDS = {"metal": 2, "vulkan": 1}
CLASS_LIMITS = {"a": (1, 2, 2, 0.5, 4), "b": (2, 4, 8, 2, 8), "c": (2, 4, 8, 2, 8)}


def require(condition, message):
    if not condition:
        raise ValueError(message)


class Native:
    def __init__(self, library):
        handle = ffi.CDLL(str(library.resolve()))
        ptr, u32, u64 = ffi.c_void_p, ffi.c_uint32, ffi.c_uint64
        for name, result, args in (
            ("abi_version", u32, []),
            ("last_error", ffi.c_int64, [ptr, u32]),
            ("open", ffi.c_int64, [ptr, u32, ffi.POINTER(u64)]),
            ("submit_batch", ffi.c_int64, [u64, ptr, u32]),
            ("poll_facts", ffi.c_int64, [u64, ptr, u32, ffi.POINTER(u32)]),
            ("close", ffi.c_int64, [u64]),
        ):
            fn = getattr(handle, "jolt_wgpu_" + name)
            fn.restype, fn.argtypes = result, args
            setattr(self, name, fn)
        self.ctx = u64()
        require(self.abi_version() == 1, "Unexpected batch ABI version")
        self.check(self.open(struct.pack("<IIQQ", 1, 0, 0, 0), 24, ffi.byref(self.ctx)))

    def check(self, rc):
        if rc < 0:
            error = ffi.create_string_buffer(4096)
            self.last_error(error, len(error))
            raise ValueError(f"Native ABI status {rc}: {error.value.decode()}")

    def facts(self):
        buffer = ffi.create_string_buffer(1 << 20)
        deadline = time.monotonic() + 10
        while time.monotonic() < deadline:
            copied = ffi.c_uint32()
            rc = self.poll_facts(self.ctx, buffer, len(buffer), ffi.byref(copied))
            self.check(rc)
            require(rc <= len(buffer), f"Fact needs {rc} bytes")
            offset = 0
            while offset < copied.value:
                kind, flags, request, epoch, length = FACT_HEADER.unpack_from(buffer, offset)
                start = offset + FACT_HEADER.size
                offset = start + length
                require(flags == 0 and offset <= copied.value, "Malformed native fact")
                payload = buffer[start:offset]
                require(kind not in {4, 9, 10, 12, 13},
                        f"Native fact {kind} for request {request}: {payload!r}")
                yield kind, request, epoch, payload
            if copied.value == 0:
                time.sleep(0.001)
        raise ValueError("Timed out waiting for native facts")


def native_one(directory, library, lane, workload):
    batch = (directory / f"{workload['id']}.dwgb").read_bytes()
    native = Native(library)
    submitted = []
    facts = native.facts()
    try:
        kind, _, epoch, ready = next(facts)
        require(kind == 1 and epoch == 1 and ready[4] == BACKENDS[lane],
                f"{lane}: unexpected ready epoch/backend {epoch}/{ready[4]}")
        size = struct.unpack_from("<H", ready, 5)[0]
        adapter = {"name": ready[7:7 + size].decode(), "backend": ready[4]}
        native.check(native.submit_batch(native.ctx, batch, len(batch)))
        for kind, request, _, fact in facts:
            if kind == 3:
                submitted.append(request)
            if kind == 8:
                fmt, pitch, width, height, length, offset, row = READBACK.unpack_from(fact)
                pixels = fact[READBACK.size:]
                require(request == workload["readback-request"] and fmt == 1 and offset == 0
                        and [width, height] == workload["extent"]
                        and pitch >= row == width * 4 and length == len(pixels) == row * height,
                        "Native readback disagrees with the workload request")
                break
    finally:
        native.check(native.close(native.ctx))
    for kind, _, _, _ in native.facts():
        if kind == 14:
            break
    require(submitted == list(range(1, workload["readback-request"] + 1)),
            f"Native replay submitted requests {submitted}")
    return {"id": workload["id"], "extent": [width, height], "adapter": adapter,
            "sha256": hashlib.sha256(batch).hexdigest(),
            "pixels": base64.b64encode(pixels).decode("ascii")}


def metrics(left, right, extent, mask=None):
    width, height = extent
    count = width * height
    require(count > 0 and len(left) == len(right) == 4 * count
            and (mask is None or len(mask) == count), "Invalid image or mask size")
    deltas = []
    tiles = {}
    for pixel in range(count):
        if mask is not None and not mask[pixel]:
            continue
        start = 4 * pixel
        delta = max(abs(x - y) for x, y in zip(left[start:start + 4], right[start:start + 4]))
        deltas.append(delta)
        tile = (pixel % width // 8, pixel // width // 8)
        tiles.setdefault(tile, []).append(delta)
    require(deltas, "Comparison has no pixels")
    deltas.sort()
    n = len(deltas)
    return {
        "pixels": n, "max": deltas[-1], "mean": sum(deltas) / n,
        "p95": deltas[math.ceil(n * 0.95) - 1], "p99": deltas[math.ceil(n * 0.99) - 1],
        "outliers": sum(delta > 2 for delta in deltas) * 100 / n,
        "tile": max(sum(tile) / len(tile) for tile in tiles.values()),
    }


def compare(directory, manifest):
    captures = {}
    for lane in LANES:
        path = directory / f"{lane}.json"
        if path.exists():
            rows = json.loads(path.read_text())
            require([row["id"] for row in rows] == [workload["id"] for workload in manifest],
                    f"{lane}: missing, duplicated or reordered captures")
            captures[lane] = {row["id"]: row for row in rows}

    passed = True
    print("| Workload | Pair | Class | Pixels | Max | Mean | p95 | p99 | Outliers % | Tile | Verdict |")
    print("|---|---|---|---:|---:|---:|---:|---:|---:|---:|---|")

    def row(id_, pair, tier, left, right, extent, mask=None):
        nonlocal passed
        if left is None or right is None:
            print(f"| {id_.upper()} | {pair} | {tier} | — | — | — | — | — | — | — | BLOCKED |")
            passed = False
            return
        m = metrics(left, right, extent, mask)
        if tier.startswith("Strict"):
            ok = m["max"] <= 2
        else:
            ok = all(m[key] <= limit for key, limit in
                     zip(("mean", "p95", "p99", "outliers", "tile"), CLASS_LIMITS[id_]))
        passed &= ok
        print(f"| {id_.upper()} | {pair} | {tier} | {m['pixels']} | {m['max']} | "
              f"{m['mean']:.6f} | {m['p95']} | {m['p99']} | {m['outliers']:.6f} | "
              f"{m['tile']:.6f} | {'PASS' if ok else 'FAIL'} |")

    for workload in manifest:
        id_, extent = workload["id"], workload["extent"]
        digest = hashlib.sha256((directory / f"{id_}.dwgb").read_bytes()).hexdigest()
        images = {}
        for lane, data in captures.items():
            capture = data[id_]
            adapter = capture["adapter"]
            hardware = (adapter.get("backend") == BACKENDS[lane] if lane in BACKENDS
                        else adapter.get("vendor") == "apple" and adapter.get("fallback?") is False)
            require(hardware and capture["sha256"] == digest and capture["extent"] == extent,
                    f"{lane}/{id_}: adapter, stream digest or extent mismatch: {adapter}")
            images[lane] = base64.b64decode(capture["pixels"], validate=True)
        for left, right in itertools.combinations(LANES, 2):
            pair = f"{left} ↔ {right}"
            a, b = images.get(left), images.get(right)
            if (left, right) == ("metal", "chrome"):
                row(id_, pair, "Strict same GPU", a, b, extent)
            else:
                row(id_, pair, id_.upper(), a, b, extent)
                if id_ == "c":
                    row(id_, pair, "Strict NV12", a, b, extent)
        oracle = base64.b64decode(workload["oracle"], validate=True)
        mask = workload["oracle-mask"]
        mask = base64.b64decode(mask, validate=True) if mask else None
        for lane in LANES:
            row(id_, f"{lane} ↔ CPU", "Strict oracle", images.get(lane), oracle, extent, mask)
    print("\n§9.5 gate CLOSES" if passed else "\n§9.5 gate remains open")
    return 0 if passed else 1


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path, help="Emitter output with manifest.json and U1 batches")
    commands = parser.add_subparsers(dest="command", required=True)
    for name in ("native", "native-one"):
        native = commands.add_parser(name)
        native.add_argument("lane", choices=BACKENDS)
        native.add_argument("library", type=Path)
        if name == "native-one":
            native.add_argument("id", choices=CLASS_LIMITS)
    commands.add_parser("compare")
    args = parser.parse_args()
    manifest = json.loads((args.directory / "manifest.json").read_text())
    require([workload["id"] for workload in manifest] == list(CLASS_LIMITS), "Incomplete workload manifest")
    if args.command == "compare":
        return compare(args.directory, manifest)
    if args.command == "native-one":
        workload = next(workload for workload in manifest if workload["id"] == args.id)
        print(json.dumps(native_one(args.directory, args.library, args.lane, workload)))
    else:
        # A fresh ABI process starts at epoch 1. Preserve the epoch in every batch.
        captures = [json.loads(subprocess.check_output(
            [sys.executable, __file__, str(args.directory), "native-one",
             args.lane, str(args.library), workload["id"]])) for workload in manifest]
        (args.directory / f"{args.lane}.json").write_text(json.dumps(captures))
    return 0


if __name__ == "__main__":
    sys.exit(main())
