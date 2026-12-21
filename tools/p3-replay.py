#!/usr/bin/env python3
"""Replay unchanged U1 batches and judge every lane under the amended §9.

dao.postgraphics.p3-replay writes a directory holding manifest.json, one DWGB
batch per workload and each workload's CPU reference. The manifest keys every
workload to the letter dao.postgraphics.v11.md §9 gives it and to that
letter's SDR parity tier. A lane is one handler reading those bytes:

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
                 batch-abi lowering), one process per workload.
  warp           `tools/kraken-d3d12-validation.ps1` writes warp.json via the
                 native batch ABI on Kraken. Each serialized replay captures
                 both the readback and the device's D3D12 InfoQueue counts.

Every capture row records the host that produced it. A same-hardware
comparison is checked against those fingerprints, never assumed.

  native-one DIR LANE LIBRARY ID   capture one workload and print its row
  native DIR LANE LIBRARY          capture every workload, serialized, into
                                   DIR/LANE.json
  jolt DIR LIBRARY [--jolt BIN]    capture every workload through the Jolt
                                   host, one process each, into DIR/jolt.json
  compare DIR                      the verdict table and verdict.json; exit 0
                                   only when metal, chrome, vulkan, jolt and warp
                                   are present and every cell passes its class
  selftest [DIR]                   the comparator's mutation checks, then gate
                                   G1's Sobel M1-M9 suite on synthetic frames
"""

import argparse
import base64
import ctypes as ffi
import hashlib
import itertools
import json
import math
import os
import platform
import struct
import subprocess
import sys
import time
from pathlib import Path

FACT_HEADER = struct.Struct("<HHQII")
READBACK = struct.Struct("<BIIIIQI")
STRICT = "strict"
FORMAT = 2
DEFAULT_TIERS = {"tight": {"mean": 1, "p99": 2, "outlier-percent": 0.5, "tile-mean": 4},
                 "loose": {"mean": 2, "p95": 4, "p99": 8, "outlier-percent": 2, "tile-mean": 8}}
OTHER_TIER = {"tight": "loose", "loose": "tight"}
ROOT = Path(__file__).resolve().parents[1]
JOLT_DRIVER = "src/dev/dao/postgraphics/p3_jolt.clj"
# Lane name and the backend tag its native `ready` fact must carry.
NATIVE_LANES = (("metal", 2), ("vulkan", 1), ("jolt", 2), ("warp", 3))
# The WARP lane is scoped to correctness against the CPU reference.
API_LANES = ("metal", "chrome", "vulkan")
REQUIRED = API_LANES + ("jolt", "warp")
BACKENDS = dict(NATIVE_LANES)
QUEUE_SEVERITIES = ("corruption", "error", "warning", "info", "message")


def require(condition, message):
    if not condition:
        raise ValueError(message)


def workloads_of(directory):
    manifest = json.loads((directory / "manifest.json").read_text())
    require(manifest.get("format") == FORMAT, f"Unsupported manifest format {manifest.get('format')}")
    return manifest, manifest["workloads"]


def host():
    """The machine this process captures on."""
    return {"node": platform.node(), "machine": platform.machine(), "system": platform.platform()}


def host_text(fingerprint):
    return f"{fingerprint['node']} ({fingerprint['machine']}, {fingerprint['system']})"


def same_hardware(left, right):
    return all(left[key] == right[key] for key in ("node", "machine"))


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
            "host": host(), "sha256": hashlib.sha256(batch).hexdigest(),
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
        rows.append(dict(json.loads(target.read_text()), host=host()))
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


def judge(m, bounds, outlier):
    """Judge one comparison under a class: STRICT, or a tier keyed by bound as
    the manifest pins it (mean, p95, p99, outlier-percent, tile-mean). A bound
    the tier does not name is unbounded. Returns the failed bounds."""
    if bounds == STRICT:
        return [] if m["max"] <= outlier else [f"max {m['max']} > {outlier}"]
    limits = {"outliers": bounds["outlier-percent"], "tile": bounds["tile-mean"],
              "tile-outliers": 4 * bounds["outlier-percent"]}
    limits.update({name: bounds[name] for name in ("mean", "p95", "p99") if name in bounds})
    return [f"{name} {m[name]:.6g} > {limit}"
            for name, limit in limits.items() if m[name] > limit]


def opaque(pixels, what):
    require(all(pixels[i] == 255 for i in range(3, len(pixels), 4)),
            f"{what}: alpha is not uniformly opaque; alpha conventions differ")


def load_capture(lane, workload, row, directory):
    """Check one lane's evidence and return its pixels and adapter."""
    adapter = row["adapter"]
    if lane == "chrome":
        # Dawn's Metal backend on an Apple adapter, not the software fallback.
        require(adapter.get("vendor") == "apple"
                and str(adapter.get("architecture", "")).startswith("metal")
                and adapter.get("fallback?") is False,
                f"chrome/{workload['id']}: not the hardware Metal adapter: {adapter}")
    else:
        require(adapter.get("backend") == BACKENDS[lane],
                f"{lane}/{workload['id']}: unexpected backend: {adapter}")
    require(isinstance(row.get("host"), dict) and row["host"].get("node"),
            f"{lane}/{workload['id']}: the capture names no host")
    digest = hashlib.sha256((directory / f"{workload['id']}.dwgb").read_bytes()).hexdigest()
    require(digest == workload["sha256"] == row["sha256"] and row["extent"] == workload["extent"],
            f"{lane}/{workload['id']}: the stream digest or extent differs from the manifest")
    pixels = base64.b64decode(row["pixels"], validate=True)
    require(len(pixels) == 4 * workload["extent"][0] * workload["extent"][1],
            f"{lane}/{workload['id']}: readback size differs from the extent")
    opaque(pixels, f"{lane}/{workload['id']}")
    return pixels, adapter


def warp_queue(workload, row):
    """Validate evidence from the D3D12 device that executed this batch."""
    what = f"warp/{workload['id']}"
    require(row["adapter"]["name"].startswith("Microsoft Basic Render Driver / Dx12 / "),
            f"{what}: unexpected WARP adapter: {row['adapter']}")
    queue = row.get("info-queue", {})
    require(queue.get("state") in ("ACTIVE", "DISABLED"), f"{what}: no InfoQueue state")
    if queue["state"] == "ACTIVE":
        require(all(type(queue.get(key)) is int and queue[key] >= 0
                    for key in ("stored", "discarded", *QUEUE_SEVERITIES))
                and queue["stored"] == sum(queue[key] for key in QUEUE_SEVERITIES),
                f"{what}: inconsistent D3D12 InfoQueue counts")
    return queue


def adapter_text(lane, adapter):
    if lane == "chrome":
        fields = " / ".join(str(adapter.get(key, ""))
                            for key in ("vendor", "architecture", "device", "description"))
        return f"{fields} / fallback {adapter.get('fallback?')}"
    return f"{adapter['name']} (backend {adapter['backend']})"


def label(workload):
    """A workload's §9 letter; a probe has none and keeps its name."""
    return workload.get("v525") or workload["id"]


def compare(directory):
    manifest, workloads = workloads_of(directory)
    outlier, tile, tiers = manifest["outlier-delta"], manifest["tile"], manifest["tiers"]
    parity_tiers = manifest.get("parity-tiers", {})
    for workload in workloads:
        if workload.get("v525"):
            # The contract: a workload is judged under its letter's tier, no other.
            require(parity_tiers.get(workload["v525"]) == workload["tier"]
                    and workload["tier"] in tiers,
                    f"Workload {label(workload)} is not keyed to the manifest's tier table")
    captures, lanes, warp_queues = {}, [], {}
    for lane in REQUIRED:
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
            captures[lane][workload["id"]] = (pixels, adapter, row["host"])
            if lane == "warp":
                warp_queues[workload["id"]] = warp_queue(workload, row)
        require(len({(c[2]["node"], c[2]["machine"]) for c in captures[lane].values()}) == 1,
                f"{lane}: the captures come from more than one host")
    missing = [lane for lane in REQUIRED if lane not in captures]

    print("## Lanes\n")
    print("| Lane | Host | Adapter | Workload | Stream digest (first 16) |")
    print("|---|---|---|---|---|")
    verdict = {"parity-tiers": parity_tiers, "tiers": tiers, "lanes": {}, "rows": []}
    for lane in lanes:
        captures_of = lambda: captures[lane].values()
        verdict["lanes"][lane] = {
            "hosts": sorted({host_text(c[2]) for c in captures_of()}),
            "adapters": sorted({adapter_text(lane, c[1]) for c in captures_of()})}
        for workload in workloads:
            _, adapter, fingerprint = captures[lane][workload["id"]]
            print(f"| {lane} | {host_text(fingerprint)} | {adapter_text(lane, adapter)} | "
                  f"{label(workload)} | {workload['sha256'][:16]} |")
    if warp_queues:
        verdict["lanes"]["warp"]["info-queues"] = warp_queues
        print("\n## WARP D3D12 InfoQueue\n")
        print("| Workload | State | Stored | Discarded | Corruption | Error | Warning | Info | Message |")
        print("|---|---|---:|---:|---:|---:|---:|---:|---:|")
        for workload in workloads:
            queue = warp_queues[workload["id"]]
            counts = (str(queue.get(key, "—")) for key in ("stored", "discarded", *QUEUE_SEVERITIES))
            print(f"| {label(workload)} | {queue['state']} | {' | '.join(counts)} |")

    print("\n## Verdicts\n")
    print("| Workload | Pair | Class | Pixels | Max | Mean | p95 | p99 | Outliers % | "
          "Tile mean | Tile outliers % | Verdict | Other tier |")
    print("|---|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---|---|")
    passed = not missing

    def row(workload, pair, name, cls, left, right, mask=None, alt=None, admissible=True):
        nonlocal passed
        cell = {"workload": label(workload), "pair": pair, "class": name,
                "stream-sha256": workload["sha256"]}
        if not admissible:
            left = right = None
        if left is None or right is None:
            verdict["rows"].append(dict(cell, verdict="BLOCKED"))
            print(f"| {label(workload)} | {pair} | {name} | — | — | — | — | — | — | — | — | BLOCKED | — |")
            passed = False
            return
        m = metrics(left, right, workload["extent"], outlier, tile, mask)
        failed = judge(m, cls, outlier)
        other = "" if alt is None else ("PASS" if not judge(m, alt, outlier) else "FAIL")
        passed = passed and not failed
        verdict["rows"].append({**cell, "metrics": m, "verdict": "FAIL" if failed else "PASS",
                                "failed": failed, "other-tier": other or None})
        print(f"| {label(workload)} | {pair} | {name} | {m['pixels']} | {m['max']} | {m['mean']:.6f} | "
              f"{m['p95']} | {m['p99']} | {m['outliers']:.6f} | {m['tile']:.6f} | "
              f"{m['tile-outliers']:.6f} | {'FAIL ' + '; '.join(failed) if failed else 'PASS'} | {other} |")

    for workload in workloads:
        id_, tier = workload["id"], workload["tier"]
        strict_probe = tier == STRICT
        tier_cls = STRICT if strict_probe else tiers[tier]
        other_cls = None if strict_probe else tiers[OTHER_TIER[tier]]
        images = {lane: None if captures.get(lane, {}).get(id_) is None
                  else captures[lane][id_][0] for lane in lanes}
        oracle = base64.b64decode(workload["oracle"], validate=True)
        opaque(oracle, f"cpu/{id_}")
        mask = (base64.b64decode(workload["oracle-mask"], validate=True)
                if workload["oracle-mask"] else None)

        def one_gpu(left, right):
            """Whether both lanes captured this workload on one machine."""
            a, b = captures.get(left, {}).get(id_), captures.get(right, {}).get(id_)
            return None if a is None or b is None else same_hardware(a[2], b[2])

        def reference(lane, prefix="", admissible=True):
            """A lane against the CPU reference, under the workload's class."""
            pair = f"{lane} ↔ CPU"
            if strict_probe:
                row(workload, pair, prefix + "Strict probe against CPU reference", STRICT,
                    images.get(lane), oracle, admissible=admissible)
                return
            row(workload, pair, prefix + f"Tier {tier} against CPU reference", tier_cls,
                images.get(lane), oracle, alt=other_cls, admissible=admissible)
            if mask is not None:
                # The deterministic interior samples the CPU rasterizer and
                # every GPU agree on: triangle edges and texel ties excluded.
                row(workload, pair, prefix + "Strict deterministic samples", STRICT,
                    images.get(lane), oracle, mask, admissible=admissible)

        for left, right in itertools.combinations(API_LANES, 2):
            pair = f"{left} ↔ {right}"
            if {left, right} == {"metal", "chrome"}:
                # One GPU, two API layers: Dawn against wgpu on the same silicon.
                row(workload, pair, "Strict same-hardware cross-API", STRICT,
                    images[left], images[right], admissible=one_gpu(left, right))
            elif strict_probe:
                row(workload, pair, "Strict probe", STRICT, images[left], images[right])
            else:
                row(workload, pair, f"Tier {tier} cross-hardware", tier_cls,
                    images[left], images[right], alt=other_cls)
        for lane in API_LANES:
            reference(lane)
        # The host seam over the library the ctypes lane drove: one adapter,
        # one decoder and executor, so no difference is admissible.
        row(workload, "jolt ↔ metal", "Strict Jolt host seam over one library", STRICT,
            images["jolt"], images["metal"], admissible=one_gpu("jolt", "metal"))
        reference("jolt", "Jolt host ")
        queue = warp_queues.get(id_, {})
        validated = (queue.get("state") == "ACTIVE"
                     and not any(queue[key] for key in ("discarded", "corruption", "error")))
        reference("warp", "WARP-scoped ", admissible=validated)

    verdict["matrix"] = "PASS" if passed else "FAIL"
    (directory / "verdict.json").write_text(json.dumps(verdict, indent=1))
    if missing:
        print(f"\nMissing lanes: {', '.join(missing)}")
    if passed:
        print("\nEvery replayed cell passes its class. The §9.5 gate closes with conditions only"
              " beside the OPEN declarations the findings record; nothing here judges them.")
        return 0
    print("\n§9.5 gate remains open: failing or blocked cells above.")
    return 1


# Sobel edge masking is not adopted. Gate G1-G5 (architect disposition of
# 1797723000002, collab/dao-postgraphics) fixes its shape and leaves its
# constants to the adoption calibration, so these are the selftest's scaffold
# for that calibration and nothing else reads them. A 3x3 Sobel step answers
# four times its height: t-edge 64 sees a 16/255 step, sixteen times the
# gradient the M7 ramp produces. The edge tier is the loose tier's mean and
# tile bounds four to eight times over, its area a fifth of the frame, lax on
# purpose: a mutant it kills stays killed under any tighter calibration. The
# suite prints what each mutant measures against it.
SOBEL_SCAFFOLD = {"t-edge": 64, "edge tier": {"mean": 16, "outlier-percent": 8,
                                              "tile-mean": 32, "area-percent": 20}}


def sobel(planes, extent):
    """The 3x3 Sobel gradient |Gx| + |Gy| of every pixel, the greatest over
    the planes: one row-major bytes plane per channel, in its own units. A
    frame-border pixel has no full neighbourhood and answers 0."""
    width, height = extent
    gradient = [0] * (width * height)
    for plane in planes:
        rows = [plane[at:at + width] for at in range(0, len(plane), width)]
        across = [[0] + [row[x + 1] - row[x - 1] for x in range(1, width - 1)] + [0] for row in rows]
        for y in range(1, height - 1):
            above, here, below = across[y - 1], across[y], across[y + 1]
            down = [rows[y + 1][x] - rows[y - 1][x] for x in range(width)]
            side = [0] + [down[x - 1] + 2 * down[x] + down[x + 1] for x in range(1, width - 1)] + [0]
            at = y * width
            gradient[at:at + width] = [max(gradient[at + x], abs(above[x] + 2 * here[x] + below[x])
                                           + abs(side[x])) for x in range(width)]
    return gradient


def dilate(flags, extent, radius=1):
    """flags widened by radius pixels in every direction, a square element
    clipped at the frame."""
    width, height = extent
    span, wide = 2 * radius + 1, width + 2 * radius
    grown = bytearray((height + 2 * radius) * wide)
    for pixel, flag in enumerate(flags):
        if flag:
            x, y = pixel % width + radius, pixel // width + radius
            for row in range(y - radius, y + radius + 1):
                grown[row * wide + x - radius:row * wide + x + radius + 1] = b"\x01" * span
    return [bool(grown[(y + radius) * wide + x + radius])
            for y in range(height) for x in range(width)]


def edge_population(planes, extent, t_edge, radius=1):
    """The edge population M of gate G2 from one frame's planes:
    M = dilate(G >= T_edge, radius), True where a pixel is edge."""
    return dilate([g >= t_edge for g in sobel(planes, extent)], extent, radius)


def sobel_mutations(outlier, tile, tiers):
    """Gate G1's M1-M9 suite: nine synthetic defect classes, each required to
    fail for the reason its row names under the two-population model. The
    interior population keeps the pinned classes verbatim and the edge
    population answers to its own tier; a flat or NV12 frame is judged whole
    (G4), NV12 per plane. A mutant must also land in the population its row
    names and be swallowed by the derivation that row forbids, so no kill is
    vacuous. Returns the number of failed checks."""
    t_edge, edge_tier = SOBEL_SCAFFOLD["t-edge"], SOBEL_SCAFFOLD["edge tier"]
    classes = {"strict": STRICT, **tiers}
    side = 128
    size = (side, side)
    black, white, red, green, pale = ((0, 0, 0), (255, 255, 255), (255, 0, 0), (0, 255, 0),
                                      (200, 200, 200))

    def frame(extent, pixel):
        """An opaque frame; pixel(x, y) answers an RGB triple."""
        return bytes(channel for y in range(extent[1]) for x in range(extent[0])
                     for channel in (*pixel(x, y), 255))

    def channels_of(image):
        return [image[k::4] for k in range(3)]

    def edges(image, extent, threshold=t_edge, radius=1):
        return edge_population(channels_of(image), extent, threshold, radius)

    def gray_frame(plane):
        """One 8-bit plane as an opaque frame, for the comparator's metrics."""
        return bytes(value for sample in plane for value in (sample, sample, sample, 255))

    def nv12_decode(y_plane, u_plane, v_plane, extent):
        """NV12 to RGB, BT.601 limited range, each chroma sample filling its
        2x2 luma block."""
        width, half = extent[0], extent[0] // 2
        out = bytearray()
        for y in range(extent[1]):
            for x in range(width):
                at = (y // 2) * half + x // 2
                luma = 1.164383 * (y_plane[y * width + x] - 16)
                u, v = u_plane[at] - 128, v_plane[at] - 128
                out.extend(min(255, max(0, round(c))) for c in (
                    luma + 1.596027 * v, luma - 0.391762 * u - 0.812968 * v, luma + 2.017232 * u))
                out.append(255)
        return bytes(out)

    def case(name, reference, candidate, extent, lands=None, fails=None, passes=(), clean=None,
             hidden=(), planes=(), whole=False, facts=(), edge=None, note=""):
        """One mutant against its reference. lands names the population every
        changed pixel must be in (edge, interior or both) and turns the
        two-population model on. fails and clean name bounds per (image,
        population, class): the mutant is killed when a class fails on at
        least one of its named bounds, and must not fail on a clean one."""
        return {"name": name, "reference": reference, "candidate": candidate, "extent": extent,
                "masked": lands is not None, "lands": lands, "fails": fails or {}, "passes": set(passes),
                "clean": clean or {}, "hidden": list(hidden), "planes": list(planes), "whole": whole,
                "facts": list(facts), "edge": edge, "note": note}

    # A 200/255 bar from the frame's top to its bottom on black, pale so a
    # delta has room either way. Its vertical edges answer at columns 29-30
    # and 93-94, so the reference population is columns 28-31 and 92-95 and
    # every tile column between is flat interior. M3 moves the bar one and
    # two pixels right: either way every changed pixel stays inside that
    # population, so the interior cannot see the shift and the edge tier
    # must. M6 lifts a 3x32 patch of it by 3 and 4, three to five pixels from
    # the left edge column and inside tile (1, 1), which holds no edge pixel;
    # M8 noises tile (1, 2).
    bar = lambda x, y: pale if 30 <= x <= 93 else black
    bar_frame = frame(size, bar)
    bar_edge = edges(bar_frame, size)
    shifted = [frame(size, lambda x, y, d=d: pale if 30 + d <= x <= 93 + d else black) for d in (1, 2)]
    leaks = [frame(size, lambda x, y, d=d: (200 + d,) * 3 if 33 <= x <= 35 and 32 <= y <= 63
                   else bar(x, y)) for d in (3, 4)]

    def noisy(x, y):
        # +-30/255 impulses of one sign on sixteen 2x2 clumps: 6.25% of tile
        # (1, 2). Clumped because at t-edge 64 an isolated impulse answers 60
        # and would swell no candidate mask at all.
        cell = ((x - 32) // 2, (y - 64) // 2)
        if 32 <= x <= 63 and 64 <= y <= 95 and (5 * cell[0] + 13 * cell[1]) % 16 == 0:
            return (230 if sum(cell) % 2 else 170,) * 3
        return bar(x, y)

    noisy_frame = frame(size, noisy)
    noisy_edge = edges(noisy_frame, size)

    # M1 recolours red to green on every reference Sobel edge pixel of a
    # square's boundary, one pixel outside it and one inside. M2 erases a
    # one-pixel stem.
    square = lambda x, y: red if 32 <= x <= 95 and 32 <= y <= 95 else black
    square_frame = frame(size, square)
    ring = sobel(channels_of(square_frame), size)
    recoloured = frame(size, lambda x, y: green if ring[y * side + x] >= t_edge else square(x, y))
    stem = lambda x, y: white if x == 64 and 16 <= y <= 111 else black
    stem_frame = frame(size, stem)
    dropped = frame(size, lambda x, y: black)

    # The M7 ramp: 64 to 96 over 256 px, quantized into 4/255 and 8/255 bands.
    # A threshold at the ramp's own gradient, 4, is what M7 forbids.
    ramp_size = (256, 64)
    ramp_frame = frame(ramp_size, lambda x, y: (64 + round(x / 8),) * 3)
    banded = [frame(ramp_size, lambda x, y, step=step: (64 + step * (x // (8 * step)),) * 3)
              for step in (4, 8)]
    ramp_gradient = sobel(channels_of(ramp_frame), ramp_size)
    ramp_count = ramp_size[0] * ramp_size[1]
    low_edge = dilate([g >= 4 for g in ramp_gradient], ramp_size)

    # The M9 frame at 1080p: black left of column 960, white right of it, and
    # a 16px red square either in the flat interior or across that edge. The
    # rows are built once; a frame this size is spliced, not painted per pixel.
    wide = (1920, 1080)
    split_row = bytes(black + (255,)) * 960 + bytes(white + (255,)) * 960
    wide_frame = split_row * wide[1]
    wide_edge = edges(wide_frame, wide)

    def stray(x0):
        """The split frame with a 16px red square at column x0, rows 520-535."""
        out = bytearray(wide_frame)
        for y in range(520, 536):
            at = 4 * (y * wide[0] + x0)
            out[at:at + 64] = bytes(red + (255,)) * 16
        return bytes(out)

    strays = [stray(400), stray(952)]

    # NV12 frames: Y full resolution, U and V at half. M4 is isoluminant, its
    # chroma alternating red and cyan per sample; the mutant trades U for V on
    # a 2x2 block of samples, a 4x4 luma block. M5 is a sharp black-to-white
    # luma edge on neutral chroma; the mutant bleeds 40/255 of U and V for one
    # sample column, two luma pixels, either side of the luma edge.
    half = side // 2
    chroma_size = (half, half)
    y_flat = bytes([128]) * (side * side)
    uv = [((16, 240), (240, 16))[(i + j) % 2] for j in range(half) for i in range(half)]
    traded = list(uv)
    for j in (8, 9):
        for i in (8, 9):
            traded[j * half + i] = uv[j * half + i][::-1]

    def planes_of(samples):
        return bytes(u for u, _ in samples), bytes(v for _, v in samples)

    y_edge = bytes(16 if x < 64 else 235 for y in range(side) for x in range(side))
    neutral = bytes([128]) * (half * half)
    bleed = [(88, 168) if i in (31, 32) else (128, 128) for j in range(half) for i in range(half)]
    nv12 = [(y_flat, planes_of(uv), planes_of(traded)), (y_edge, (neutral, neutral), planes_of(bleed))]
    nv12_rgb = [[nv12_decode(y_plane, u, v, size) for u, v in pairs]
                for y_plane, *pairs in nv12]

    def plane_pairs(index):
        """One never-masked comparison per NV12 plane (G4), Y at full size."""
        y_plane, reference, candidate = nv12[index]
        return [("Y", gray_frame(y_plane), gray_frame(y_plane), size, "unmasked", None)] + [
            (name, gray_frame(reference[k]), gray_frame(candidate[k]),
             chroma_size, "unmasked", None) for name, k in (("U", 0), ("V", 1))]

    clean_interior = {("RGB", "interior", cls) for cls in classes}
    # M1-M3: the defect lies wholly in the edge population, so the interior is
    # clean and binary exclusion, which drops that population, would hide it.
    exclusion_hides = {"passes": clean_interior, "note": "binary exclusion would hide it"}
    # M6-M8: a flat frame, judged whole (G4) and, should a mask ever be laid
    # on it, by the strict cap its interior keeps.
    strict_leak = {("RGB", "interior", "strict"): {"max"}, ("RGB", "unmasked", "strict"): {"max"}}
    edge_clean = {"passes": {("RGB", "edge", "edge tier")}, "whole": True}
    chroma_strict = {(name, "unmasked", "strict"): {"max"} for name in ("U", "V", "RGB")}
    # M1-M3 and M9: the bound or bounds each row names as the kill, in the
    # edge tier's own vocabulary. M9's tile caps fail under every pinned tier
    # while each frame-wide bound the tier names still holds.
    edge_mean_or_tile = {("RGB", "edge", "edge tier"): {"mean", "tile"}}
    tiles = {("RGB", "interior", tier): {"tile", "tile-outliers"} for tier in tiers}
    frame_wide = {("RGB", "interior", tier): {name for name in bound if name != "tile-mean"}
                  - {"outlier-percent"} | {"outliers"} for tier, bound in tiers.items()}
    wide_dilation = edges(bar_frame, size, radius=5)
    ramp_edge = edges(ramp_frame, ramp_size)
    ramp_facts = [(f"t-edge {t_edge} masks none of the ramp", not any(ramp_edge)),
                  (f"a t-edge at the ramp's own gradient of 4 would mask {sum(low_edge)}"
                   f" of {ramp_count} pixels", sum(low_edge) * 2 == ramp_count)]
    mutations = [
        case("M1 edge_interior_color_swap", square_frame, recoloured, size, "edge",
             fails=edge_mean_or_tile, edge=edges(square_frame, size), **exclusion_hides),
        case("M2 thin_stroke_drop", stem_frame, dropped, size, "edge",
             fails={("RGB", "edge", "edge tier"): {"tile"}},
             edge=edges(stem_frame, size), **exclusion_hides),
        case("M3 geom_shift_1px", bar_frame, shifted[0], size, "edge",
             fails=edge_mean_or_tile, edge=bar_edge, **exclusion_hides),
        case("M3 geom_shift_2px", bar_frame, shifted[1], size, "edge",
             fails=edge_mean_or_tile, edge=bar_edge, **exclusion_hides),
        case("M4 nv12_chroma_only_edge", *nv12_rgb[0], size, whole=True, fails=chroma_strict,
             passes={("Y", "unmasked", "strict")} | {("RGB", "unmasked", tier) for tier in tiers},
             planes=plane_pairs(0),
             hidden=[("Sobel mask on the decoded frame", edges(nv12_rgb[0][0], size))],
             facts=[("luma Sobel is blind: the Y plane answers no gradient",
                     not any(sobel([y_flat], size)))],
             note="every pinned tier would pass the decoded frame: the strict cap is its only kill"),
        case("M5 nv12_chroma_bleed_at_luma_edge", *nv12_rgb[1], size, whole=True, fails=chroma_strict,
             passes={("Y", "unmasked", "strict")}, planes=plane_pairs(1),
             hidden=[("luma-edge mask", edge_population([y_edge], size, t_edge))]),
        case("M6 flat_interior_leakage +3/255", bar_frame, leaks[0], size, "interior",
             fails=strict_leak, edge=bar_edge, hidden=[("dilation radius of 5", wide_dilation)],
             **edge_clean),
        case("M6 flat_interior_leakage +4/255", bar_frame, leaks[1], size, "interior",
             fails=strict_leak, edge=bar_edge, hidden=[("dilation radius of 5", wide_dilation)],
             **edge_clean),
        case("M7 low_contrast_gradient_banding 4/255", ramp_frame, banded[0], ramp_size, "interior",
             fails=strict_leak, edge=ramp_edge, facts=ramp_facts, **edge_clean),
        case("M7 low_contrast_gradient_banding 8/255", ramp_frame, banded[1], ramp_size, "interior",
             fails=strict_leak, edge=ramp_edge, facts=ramp_facts, **edge_clean),
        case("M8 mask_coverage_runaway_noise", bar_frame, noisy_frame, size, "interior",
             fails=strict_leak, edge=bar_edge,
             passes={("RGB", "edge", "edge tier"), ("RGB", "unmasked", "loose")}, whole=True,
             hidden=[("candidate-only mask", noisy_edge),
                     ("ungated union mask", [a or b for a, b in zip(bar_edge, noisy_edge)])],
             facts=[(f"the noise grows the candidate's own edge population to "
                     f"{sum(noisy_edge) / sum(bar_edge):.1f} times the reference's", True)],
             note="the loose tier would pass it: the strict cap is what keeps it visible"),
        case("M9 single_tile_defect_dilution, interior square", wide_frame, strays[0], wide,
             "interior", fails=tiles, clean=frame_wide, edge=wide_edge,
             note="frame-wide mean and outlier share pass: only the tile caps see it"),
        case("M9 single_tile_defect_dilution, square across the edge", wide_frame, strays[1], wide,
             "both", fails={**tiles, ("RGB", "edge", "edge tier"): {"tile"}}, clean=frame_wide,
             edge=wide_edge, note="the tile caps see it in both populations"),
    ]

    # The model stands on its gradient: on a probe with no pattern to it, the
    # separable pass must answer the kernels written out.
    probe_size = (9, 7)
    probe = frame(probe_size, lambda x, y: ((x * 71 + y * 13) % 256, (3 * x * y + y) % 256,
                                            (x + 2 * y) ** 2 % 256))
    kernels = (((-1, 0, 1), (-2, 0, 2), (-1, 0, 1)), ((-1, -2, -1), (0, 0, 0), (1, 2, 1)))

    def convolved(plane, kernel):
        return [0 if x in (0, probe_size[0] - 1) or y in (0, probe_size[1] - 1) else sum(
            kernel[j][i] * plane[(y + j - 1) * probe_size[0] + x + i - 1] for j in range(3) for i in range(3))
            for y in range(probe_size[1]) for x in range(probe_size[0])]

    answers = [[convolved(plane, kernel) for kernel in kernels] for plane in channels_of(probe)]
    expected = [max(sum(abs(answer[at]) for answer in plane) for plane in answers)
                for at in range(probe_size[0] * probe_size[1])]
    gradient_holds = sobel(channels_of(probe), probe_size) == expected
    print(f"{'PASS' if gradient_holds else 'FAIL'} Sobel gradient answers the 3x3 kernels on a 9x7 probe")

    killed = 0
    for mutant in mutations:
        reference, candidate, extent = mutant["reference"], mutant["candidate"], mutant["extent"]
        changed = [p for p in range(extent[0] * extent[1])
                   if reference[4 * p:4 * p + 3] != candidate[4 * p:4 * p + 3]]
        edge = None
        if mutant["masked"]:
            edge = mutant["edge"] if mutant["edge"] is not None else edges(reference, extent)
        judged, measured = {}, {}
        pairs = [("RGB", reference, candidate, extent, "unmasked", None)] if mutant["whole"] else []
        if edge is not None:
            pairs.append(("RGB", reference, candidate, extent, "interior", [not e for e in edge]))
            if any(edge):
                pairs.append(("RGB", reference, candidate, extent, "edge", edge))
            else:
                # An empty population holds no pixel to measure and fails nothing.
                judged["RGB", "edge", "edge tier"] = []
        pairs += mutant["planes"]
        for name, left, right, extent_of, population, mask in pairs:
            m = metrics(left, right, extent_of, outlier, tile, mask)
            measured[name, population] = m
            if population == "edge":
                coverage = 100 * sum(mask) / len(mask)
                judged[name, population, "edge tier"] = judge(m, edge_tier, outlier) + (
                    [] if coverage <= edge_tier["area-percent"]
                    else [f"area {coverage:.6g} > {edge_tier['area-percent']}"])
            else:
                judged.update({(name, population, cls): judge(m, bound, outlier)
                               for cls, bound in classes.items()})

        # The mutant's row, check by check; it is killed when every one holds.
        checks = []

        def expect(good, text):
            checks.append((good, text))

        def names_of(key):
            return {failed.split()[0] for failed in judged.get(key, [])}

        def measured_of(bounds, key):
            m = measured.get(key[:2], {})
            return ", ".join(f"{name} {m[name]:.6g}" if name in m else name for name in sorted(bounds))

        expect(changed, f"{len(changed)} px changed")
        if edge is not None:
            on_edge = sum(1 for p in changed if edge[p])
            area = f"the edge population is {100 * sum(edge) / len(edge):.4g}% of the frame"
            if mutant["lands"] == "edge":
                expect(on_edge == len(changed), f"every changed pixel in the edge population ({area})")
            elif mutant["lands"] == "interior":
                expect(on_edge == 0, f"no changed pixel in the edge population ({area})")
            else:
                expect(0 < on_edge < len(changed), f"{on_edge} changed pixels in the edge population and "
                                                  f"{len(changed) - on_edge} outside it ({area})")
        for key, bounds in mutant["fails"].items():
            killed_by = bounds & names_of(key)
            if killed_by:
                held = f" (holds {measured_of(bounds - killed_by, key)})" if bounds - killed_by else ""
                expect(True, f"{'/'.join(key)} fails {measured_of(killed_by, key)}{held}")
            else:
                expect(False, f"{'/'.join(key)} fails none of {measured_of(bounds, key)}")
        if mutant["passes"]:
            expect(all(not judged.get(key) for key in mutant["passes"]),
                   ", ".join("/".join(key) for key in sorted(mutant["passes"])) + " pass")
        for key, bounds in mutant["clean"].items():
            expect(not bounds & names_of(key),
                   f"{'/'.join(key)} keeps {measured_of(bounds, key)} within its bounds")
        for label, population in mutant["hidden"]:
            article = "an" if label[0] in "aeiou" else "a"
            expect(all(population[p] for p in changed),
                   f"{article} {label} would swallow every changed pixel")
        for text, good in mutant["facts"]:
            expect(good, text)
        ok = all(good for good, _ in checks)
        killed += ok
        print(f"{'PASS' if ok else 'FAIL'} {mutant['name']}, {'' if ok else 'NOT '}killed as required: "
              + "; ".join(text if good else "UNMET " + text for good, text in checks
                          + ([(True, mutant["note"])] if ok and mutant["note"] else [])))
    print(f"M1-M9 mutation suite: {killed} of {len(mutations)} mutants in "
          f"{len({mutant['name'].split()[0] for mutant in mutations})} classes fail as the table requires "
          f"(t-edge {t_edge}, edge tier {edge_tier})")
    return len(mutations) - killed + (not gradient_holds)


def selftest(manifest_path):
    """Mutation checks of the comparator on synthetic frames: the axis-aligned
    checkerboard plus the amendment's gamma-drift and chroma-siting falsifiers,
    then gate G1's Sobel M1-M9 suite."""
    if manifest_path and manifest_path.exists():
        manifest = json.loads(manifest_path.read_text())
        outlier, tile, tiers = manifest["outlier-delta"], manifest["tile"], manifest["tiers"]
    else:
        outlier, tile, tiers = 2, 32, DEFAULT_TIERS
    side = tile * 4
    extent = (side, side)
    base = bytes(channel for y in range(side) for x in range(side)
                 for channel in ((0, 0, 0, 255) if (x // tile + y // tile) % 2 else (200, 160, 100, 255)))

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
        at = 4 * (2 * tile * side + tile)     # a black pixel where four rectangles meet
        data[at:at + 3] = b"\xff\xff\xff"

    def drift(data):
        for at in range(0, len(data), 4):
            for k in range(3):
                data[at + k] = min(255, data[at + k] + 3)

    def srgb_linear(value):
        c = value / 255
        return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4

    def linear_srgb(c):
        c = min(1.0, max(0.0, c))
        s = 12.92 * c if c <= 0.0031308 else 1.055 * c ** (1 / 2.4) - 0.055
        return round(s * 255)

    def gamma(data):
        # A monotone gamma-curve drift, not the uniform offset above: v^1.05
        # in linear light, re-encoded to sRGB.
        for at in range(0, len(data), 4):
            for k in range(3):
                data[at + k] = linear_srgb(srgb_linear(data[at + k]) ** 1.05)

    def nv12_rgb(siting):
        """Decode a synthetic 16x16 NV12 frame (BT.601 limited range, bilinear
        chroma upsampling). "left" co-sites each chroma sample with the even
        luma column; "center" places it between the two columns. Both sitings
        center chroma vertically between the two rows."""
        width = 16
        cw = width // 2
        y_plane = bytes([128]) * (width * width)
        chroma = [(48 + 24 * i, 64 + 16 * j) for j in range(cw) for i in range(cw)]

        def bilinear(channel, cx, cy):
            x0, y0 = math.floor(cx), math.floor(cy)
            fx, fy = cx - x0, cy - y0

            def at(i, j):
                return chroma[min(cw - 1, max(0, j)) * cw + min(cw - 1, max(0, i))][channel]

            return (at(x0, y0) * (1 - fx) * (1 - fy) + at(x0 + 1, y0) * fx * (1 - fy)
                    + at(x0, y0 + 1) * (1 - fx) * fy + at(x0 + 1, y0 + 1) * fx * fy)

        out = bytearray()
        for y in range(width):
            for x in range(width):
                cx = x / 2 if siting == "left" else (x - 0.5) / 2
                cy = (y - 0.5) / 2
                u, v = bilinear(0, cx, cy), bilinear(1, cx, cy)
                luma = 1.164383 * (y_plane[y * width + x] - 16)
                r = luma + 1.596027 * (v - 128)
                g = luma - 0.391762 * (u - 128) - 0.812968 * (v - 128)
                b = luma + 2.017232 * (u - 128)
                out.extend(min(255, max(0, round(c))) for c in (r, g, b))
                out.append(255)
        return bytes(out)

    # Frame pair and extent, the classes that must fail it, and for a class
    # the bounds that must be among its failures.
    cases = [
        ("identical frames", base, base, extent, set(), {}),
        ("one 255/255 edge pixel", base, mutate(flip_edge), extent, {"strict"}, {}),
        ("one blank tile, a missing draw", base, mutate(blank), extent, {"strict", "tight", "loose"},
         {"tight": {"tile"}, "loose": {"tile"}}),
        ("frame shifted by one pixel", base, mutate(shift), extent, {"strict", "tight", "loose"}, {}),
        ("uniform +3/255 drift", base, mutate(drift), extent, {"strict", "tight", "loose"},
         {"tight": {"mean", "p99"}, "loose": {"mean"}}),
        ("gamma-curve drift, v^1.05 in linear light", base, mutate(gamma), extent,
         {"strict", "tight", "loose"}, {"tight": {"mean", "p99"}, "loose": {"mean"}}),
        ("NV12 mismatched chroma siting, left vs center", nv12_rgb("left"), nv12_rgb("center"),
         (16, 16), {"strict", "tight", "loose"}, {"strict": {"max"}}),
    ]
    failed = 0
    for name, left, right, frame_extent, fails, bounds in cases:
        m = metrics(left, right, frame_extent, outlier, tile)
        judged = {"strict": judge(m, STRICT, outlier)}
        judged.update({tier: judge(m, cls, outlier) for tier, cls in tiers.items()})
        ok = {key for key, failed_bounds in judged.items() if failed_bounds} == fails
        for tier, names in bounds.items():
            ok = ok and names <= {failed_bound.split()[0] for failed_bound in judged[tier]}
        failed += not ok
        print(f"{'PASS' if ok else 'FAIL'} {name}: max {m['max']}, mean {m['mean']:.4f}, p99 {m['p99']}, "
              f"outliers {m['outliers']:.4f}%, tile {m['tile']:.4f}; fails "
              + "; ".join(f"{tier}: {', '.join(b.split()[0] for b in failed) or '-'}"
                          for tier, failed in sorted(judged.items())))
    failed += sobel_mutations(outlier, tile, tiers)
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
