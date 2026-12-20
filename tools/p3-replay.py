#!/usr/bin/env python3
"""Replay unchanged U1 batches and judge every lane under the amended §9.

dao.postgraphics.p3-replay writes a directory holding manifest.json, one DWGB
batch per workload and each workload's CPU reference. A lane is one handler
reading those bytes:

  metal, vulkan  The eight-symbol C ABI of native/jolt-wgpu, driven from this
                 process through ctypes: open, submit_batch, poll_facts and
                 close, with no surface. The Rust decoder and executor receive
                 the batch unchanged and answer with an offscreen readback.
  chrome         `node demo/p2_server.mjs --headless --replay DIR` writes
                 chrome.json after the browser decodes each batch with the
                 portable decoder and replays it through the portable terminal
                 to the web handler.
  jolt           dao.nao.wgpu.jolt on the same library: the native host seam
                 above the C entries (portable decoder, shared boundary,
                 batch-abi lowering). Evidence for the gate's Jolt leg.

  native-one DIR LANE LIBRARY ID   capture one workload and print its row
  native DIR LANE LIBRARY          capture every workload, serialized, into
                                   DIR/LANE.json
  jolt DIR LIBRARY [--jolt BIN]    capture every workload through the Jolt
                                   host, one process each, into DIR/jolt.json
  compare DIR                      the verdict table and verdict.json; exit 0
                                   only when metal, chrome and vulkan are
                                   present and every cell passes its class
  selftest                         the comparator's mutation checks
"""

import argparse
import base64
import ctypes as ffi
import hashlib
import itertools
import json
import math
import os
import struct
import subprocess
import sys
import time
from pathlib import Path

FACT_HEADER = struct.Struct("<HHQII")
READBACK = struct.Struct("<BIIIIQI")
STRICT = "strict"
OTHER_TIER = {"tight": "loose", "loose": "tight"}
ROOT = Path(__file__).resolve().parents[1]
JOLT_DRIVER = "src/dev/dao/postgraphics/p3_jolt.clj"
# Lane name and the backend tag its native `ready` fact must carry.
NATIVE_LANES = (("metal", 2), ("vulkan", 1), ("jolt", 2))
# The execution matrix the gate names; jolt is evidence beside it.
REQUIRED = ("metal", "chrome", "vulkan")
BACKENDS = dict(NATIVE_LANES)


def require(condition, message):
    if not condition:
        raise ValueError(message)


def workloads_of(directory):
    manifest = json.loads((directory / "manifest.json").read_text())
    return manifest, manifest["workloads"]


class Native:
    """The six C entries this lane crosses, as the crate README fixes them."""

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
        # Version 1, zero flags, no native or WebGPU feature words.
        self.check(self.open(struct.pack("<IIQQ", 1, 0, 0, 0), 24, ffi.byref(self.ctx)))

    def check(self, rc):
        if rc < 0:
            error = ffi.create_string_buffer(4096)
            self.last_error(error, len(error))
            raise ValueError(f"Native ABI status {rc}: {error.value.decode()}")

    def facts(self):
        """Yield whole fact records until a refusal, a failure or a timeout."""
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
                # acceptance unknown, readback failed, refused, diagnostic, lost
                require(kind not in {4, 9, 10, 12, 13},
                        f"Native fact {kind} for request {request}: {payload!r}")
                yield kind, request, epoch, payload
            if copied.value == 0:
                time.sleep(0.001)
        raise ValueError("Timed out waiting for native facts")


def native_one(directory, library, lane, workload):
    """Submit one workload's bytes unchanged and return its capture row."""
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


def jolt(directory, library, binary):
    """Capture every workload through the Jolt host seam, one process each:
    the native ABI numbers a process's epochs across its contexts, so a
    second stream in one process is stale against a batch that pins epoch 1."""
    _, workloads = workloads_of(directory)
    env = dict(os.environ, JOLT_WGPU_BATCH_LIBRARY=str(library.resolve()))
    rows = []
    for workload in workloads:
        target = directory / f"jolt-{workload['id']}.json"
        if target.exists():
            target.unlink()
        subprocess.run([str(binary), "-Srepro", "-M:jolt:jolt-test", JOLT_DRIVER,
                        str(directory.resolve()), workload["id"]], cwd=ROOT, env=env, check=True)
        rows.append(json.loads(target.read_text()))
    (directory / "jolt.json").write_text(json.dumps(rows))
    print(directory / "jolt.json")


def metrics(left, right, extent, outlier, tile, mask=None):
    """d(p) is the per-pixel maximum of the RGB channel deltas in 1/255 units.

    Returns the mean, the nearest-rank p95 and p99, the percentage of pixels
    above the outlier delta, and over the non-overlapping tiles (edge tiles
    clipped) the greatest tile mean and tile outlier percentage.
    """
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
        delta = max(abs(left[start + k] - right[start + k]) for k in range(3))
        deltas.append(delta)
        key = (pixel % width // tile, pixel // width // tile)
        cell = tiles.setdefault(key, [0, 0, 0])
        cell[0] += 1
        cell[1] += delta
        cell[2] += delta > outlier
    require(deltas, "Comparison has no pixels")
    deltas.sort()
    n = len(deltas)
    return {
        "pixels": n, "max": deltas[-1], "mean": sum(deltas) / n,
        "p95": deltas[math.ceil(n * 0.95) - 1], "p99": deltas[math.ceil(n * 0.99) - 1],
        "outliers": sum(delta > outlier for delta in deltas) * 100 / n,
        "tile": max(cell[1] / cell[0] for cell in tiles.values()),
        "tile-outliers": max(cell[2] * 100 / cell[0] for cell in tiles.values()),
    }


def judge(m, cls, outlier):
    """Judge one comparison under a class: STRICT, or a tier
    [mean p95 p99 outlier-percent tile-mean]. Returns the failed bounds."""
    if cls == STRICT:
        return [] if m["max"] <= outlier else [f"max {m['max']} > {outlier}"]
    mean, p95, p99, outliers, tile = cls
    return [f"{name} {m[name]:.6g} > {limit}"
            for name, limit in (("mean", mean), ("p95", p95), ("p99", p99),
                                ("outliers", outliers), ("tile", tile),
                                ("tile-outliers", 4 * outliers))
            if m[name] > limit]


def opaque(pixels, what):
    require(all(pixels[i] == 255 for i in range(3, len(pixels), 4)),
            f"{what}: alpha is not uniformly opaque; alpha conventions differ")


def load_capture(lane, workload, row, directory):
    """Check one lane's evidence and return its pixels and adapter."""
    adapter = row["adapter"]
    if lane == "chrome":
        require(adapter.get("vendor") == "apple" and adapter.get("fallback?") is False,
                f"chrome/{workload['id']}: not the hardware Metal adapter: {adapter}")
    else:
        require(adapter.get("backend") == BACKENDS[lane],
                f"{lane}/{workload['id']}: unexpected backend: {adapter}")
    digest = hashlib.sha256((directory / f"{workload['id']}.dwgb").read_bytes()).hexdigest()
    require(digest == workload["sha256"] == row["sha256"] and row["extent"] == workload["extent"],
            f"{lane}/{workload['id']}: the stream digest or extent differs from the manifest")
    pixels = base64.b64decode(row["pixels"], validate=True)
    require(len(pixels) == 4 * workload["extent"][0] * workload["extent"][1],
            f"{lane}/{workload['id']}: readback size differs from the extent")
    opaque(pixels, f"{lane}/{workload['id']}")
    return pixels, adapter


def adapter_text(lane, adapter):
    if lane == "chrome":
        fields = " / ".join(str(adapter.get(key, ""))
                            for key in ("vendor", "architecture", "device", "description"))
        return f"{fields} / fallback {adapter.get('fallback?')}"
    return f"{adapter['name']} (backend {adapter['backend']})"


def compare(directory):
    manifest, workloads = workloads_of(directory)
    outlier, tile, tiers = manifest["outlier-delta"], manifest["tile"], manifest["tiers"]
    captures, lanes = {}, []
    for lane in REQUIRED + ("jolt",):
        path = directory / f"{lane}.json"
        if not path.exists():
            continue
        rows = json.loads(path.read_text())
        require([row["id"] for row in rows] == [workload["id"] for workload in workloads],
                f"{lane}: missing, duplicated or reordered captures")
        lanes.append(lane)
        captures[lane] = {}
        for workload, row in zip(workloads, rows):
            pixels, adapter = load_capture(lane, workload, row, directory)
            captures[lane][workload["id"]] = pixels
    missing = [lane for lane in REQUIRED if lane not in captures]

    print("## Lanes\n")
    print("| Lane | Adapter | Workload | Stream digest (first 16) |")
    print("|---|---|---|---|")
    for lane in lanes:
        for workload, row in zip(workloads, json.loads((directory / f"{lane}.json").read_text())):
            print(f"| {lane} | {adapter_text(lane, row['adapter'])} | {workload['id']} | "
                  f"{row['sha256'][:16]} |")

    passed, verdict = not missing, {"lanes": {}, "rows": []}
    for lane in lanes:
        verdict["lanes"][lane] = sorted({adapter_text(lane, row["adapter"])
                                         for row in json.loads((directory / f"{lane}.json").read_text())})
    print("\n## Verdicts\n")
    print("| Workload | Pair | Class | Pixels | Max | Mean | p95 | p99 | Outliers % | "
          "Tile mean | Tile outliers % | Verdict | Other tier |")
    print("|---|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---|---|")

    def row(workload, pair, name, cls, left, right, mask=None, alt=None):
        nonlocal passed
        id_ = workload["id"]
        if left is None or right is None:
            print(f"| {id_.upper()} | {pair} | {name} | — | — | — | — | — | — | — | — | BLOCKED | — |")
            passed = False
            return
        m = metrics(left, right, workload["extent"], outlier, tile, mask)
        failed = judge(m, cls, outlier)
        other = "" if alt is None else ("PASS" if not judge(m, alt, outlier) else "FAIL")
        passed = passed and not failed
        verdict["rows"].append({"workload": id_, "pair": pair, "class": name, "metrics": m,
                                "verdict": "FAIL" if failed else "PASS", "failed": failed,
                                "other-tier": other or None})
        print(f"| {id_.upper()} | {pair} | {name} | {m['pixels']} | {m['max']} | {m['mean']:.6f} | "
              f"{m['p95']} | {m['p99']} | {m['outliers']:.6f} | {m['tile']:.6f} | "
              f"{m['tile-outliers']:.6f} | {'FAIL ' + '; '.join(failed) if failed else 'PASS'} | {other} |")

    for workload in workloads:
        id_, tier = workload["id"], workload["tier"]
        strict_probe = tier == STRICT
        tier_cls = STRICT if strict_probe else tiers[tier]
        other_cls = None if strict_probe else tiers[OTHER_TIER[tier]]
        images = {lane: captures.get(lane, {}).get(id_) for lane in lanes}
        oracle = base64.b64decode(workload["oracle"], validate=True)
        opaque(oracle, f"cpu/{id_}")
        mask = (base64.b64decode(workload["oracle-mask"], validate=True)
                if workload["oracle-mask"] else None)

        def reference(lane, prefix=""):
            """A lane against the CPU reference, under the workload's class."""
            pair = f"{lane} ↔ CPU"
            if strict_probe:
                row(workload, pair, prefix + "Strict probe against CPU reference", STRICT,
                    images.get(lane), oracle)
                return
            row(workload, pair, prefix + f"Tier {tier} against CPU reference", tier_cls,
                images.get(lane), oracle, alt=other_cls)
            if mask is not None:
                # The deterministic interior samples the CPU rasterizer and
                # every GPU agree on: triangle edges and texel ties excluded.
                row(workload, pair, prefix + "Strict deterministic samples", STRICT,
                    images.get(lane), oracle, mask)

        for left, right in itertools.combinations(REQUIRED, 2):
            pair = f"{left} ↔ {right}"
            if {left, right} == {"metal", "chrome"}:
                # One GPU, two API layers: Dawn against wgpu on the same silicon.
                row(workload, pair, "Strict same-hardware cross-API", STRICT, images[left], images[right])
            elif strict_probe:
                row(workload, pair, "Strict probe", STRICT, images[left], images[right])
            else:
                row(workload, pair, f"Tier {tier} cross-hardware", tier_cls,
                    images[left], images[right], alt=other_cls)
        for lane in REQUIRED:
            reference(lane)
        if "jolt" in captures:
            # The host seam over the library the ctypes lane drove: one adapter,
            # one decoder and executor, so no difference is admissible.
            row(workload, "jolt ↔ metal", "Strict Jolt host seam over one library", STRICT,
                images["jolt"], images["metal"])
            reference("jolt", "Jolt host ")
    verdict["gate"] = "CLOSES" if passed else "OPEN"
    (directory / "verdict.json").write_text(json.dumps(verdict, indent=1))
    if missing:
        print(f"\nMissing lanes: {', '.join(missing)}")
    print("\n§9.5 gate CLOSES" if passed else "\n§9.5 gate remains open")
    return 0 if passed else 1


def selftest(manifest_path):
    """Mutation checks of the comparator on a synthetic axis-aligned frame."""
    if manifest_path and manifest_path.exists():
        manifest = json.loads(manifest_path.read_text())
        outlier, tile, tiers = manifest["outlier-delta"], manifest["tile"], manifest["tiers"]
    else:
        outlier, tile, tiers = 2, 32, {"tight": [1, 2, 2, 0.5, 4], "loose": [2, 4, 8, 2, 8]}
    side = tile * 4
    extent = (side, side)
    base = bytes(channel for y in range(side) for x in range(side)
                 for channel in ((40, 80, 120, 255) if (x // tile + y // tile) % 2 else (200, 160, 100, 255)))

    def mutate(change):
        data = bytearray(base)
        change(data)
        return bytes(data)

    def blank(data):
        for y in range(tile, 2 * tile):
            for x in range(tile, 2 * tile):
                at = 4 * (x + side * y)
                data[at:at + 3] = b"\x00\x00\x00"

    def shift(data):
        data[:] = b"".join(data[4 * (side * y + 1):4 * side * (y + 1)]
                           + data[4 * side * y:4 * (side * y + 1)] for y in range(side))

    def flip_edge(data):
        at = 4 * (tile * side + tile)     # a corner shared by four rectangles
        data[at:at + 3] = b"\xff\xff\xff"

    cases = [
        ("identical frames", base, False, False, False),
        ("one 255/255 edge pixel", mutate(flip_edge), True, False, False),
        ("one blank tile, a missing draw", mutate(blank), True, True, True),
        ("frame shifted by one pixel", mutate(shift), True, True, True),
    ]
    failed = 0
    for name, image, strict_fails, tight_fails, loose_fails in cases:
        m = metrics(base, image, extent, outlier, tile)
        outcomes = {"strict": bool(judge(m, STRICT, outlier))}
        outcomes.update({tier: bool(judge(m, cls, outlier)) for tier, cls in tiers.items()})
        expected = {"strict": strict_fails, "tight": tight_fails, "loose": loose_fails}
        ok = outcomes == expected
        failed += not ok
        print(f"{'PASS' if ok else 'FAIL'} {name}: max {m['max']}, outliers {m['outliers']:.4f}%, "
              f"tile {m['tile']:.4f}; fails {sorted(k for k, v in outcomes.items() if v)}")
    print("selftest PASS" if not failed else "selftest FAIL")
    return 1 if failed else 0


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("directory", type=Path, nargs="?", help="Emitter output with manifest.json and U1 batches")
    commands = parser.add_subparsers(dest="command", required=True)
    for name in ("native", "native-one"):
        native = commands.add_parser(name)
        native.add_argument("lane", choices=("metal", "vulkan"))
        native.add_argument("library", type=Path)
        if name == "native-one":
            native.add_argument("id")
    host = commands.add_parser("jolt")
    host.add_argument("library", type=Path)
    host.add_argument("--jolt", type=Path, default=Path(os.environ.get("JOLT_HOME", "/nonexistent")) / "bin" / "jolt")
    commands.add_parser("compare")
    commands.add_parser("selftest")
    args = parser.parse_args()
    if args.command == "selftest":
        return selftest(args.directory and args.directory / "manifest.json")
    require(args.directory is not None, "A replay directory is required")
    _, workloads = workloads_of(args.directory)
    if args.command == "compare":
        return compare(args.directory)
    if args.command == "jolt":
        jolt(args.directory, args.library, args.jolt)
        return 0
    if args.command == "native-one":
        workload = next((workload for workload in workloads if workload["id"] == args.id), None)
        require(workload is not None, f"No workload {args.id} in the manifest")
        print(json.dumps(native_one(args.directory, args.library, args.lane, workload)))
        return 0
    # A fresh ABI process starts at epoch 1, which every batch preserves. One
    # process per workload keeps the GPU runs serialized.
    captures = [json.loads(subprocess.check_output(
        [sys.executable, __file__, str(args.directory), "native-one",
         args.lane, str(args.library), workload["id"]])) for workload in workloads]
    (args.directory / f"{args.lane}.json").write_text(json.dumps(captures))
    print(args.directory / f"{args.lane}.json")
    return 0


if __name__ == "__main__":
    sys.exit(main())
