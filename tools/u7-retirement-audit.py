#!/usr/bin/env python3
"""Read-only U7 inventory and LOC audit. Execution requires owner ratification."""

import argparse
from collections import Counter
import json
from pathlib import Path, PurePosixPath
import re
import subprocess

ROOT = Path(__file__).resolve().parent.parent
MANIFEST = ROOT / "tools/u7-retirement-manifest.json"
DELETE = {"delete", "owner-delete", "test-delete"}
KEEP = {"rewrite", "test-migrate", "test-keep"}
NATIVE = "native/jolt-wgpu/"


def git(*args):
    return subprocess.check_output(["git", "-C", ROOT, *args])


def revision(ref):
    return git("rev-parse", "--verify", "--end-of-options", ref + "^{commit}").decode().strip()


def tree(commit):
    return set(git("ls-tree", "-r", "--name-only", "-z", commit).decode().split("\0")[:-1])


def blob(commit, path):
    return git("cat-file", "blob", f"{commit}:{path}")


def loc(commit, path):
    data = blob(commit, path)
    if b"\0" in data:
        return None
    return data.count(b"\n") + int(bool(data) and not data.endswith(b"\n"))


def load_manifest():
    manifest = json.loads(MANIFEST.read_text())
    files = {}
    for action, path, evidence in manifest["files"]:
        parts = PurePosixPath(path)
        if (action not in DELETE | KEEP or path in files or parts.is_absolute()
                or ".." in parts.parts or str(parts) != path or not evidence):
            raise ValueError(f"invalid manifest row: {action} {path}")
        files[path] = action
    tests = {path for path, action in files.items() if action.startswith("test-")}
    historical = {path for path in tree(manifest["baseline_test_inventory"])
                  if path.startswith("test/dao/postgraphics/")}
    if tests != historical or len(tests) != 21:
        raise ValueError("manifest test rows differ from the historical 21-file inventory")
    return manifest, files


def verify_baseline(commit, paths, manifest, files):
    missing = files.keys() - paths
    if missing:
        raise ValueError(f"missing baseline paths: {', '.join(sorted(missing))}")
    baked = {path for path in paths if path.startswith(NATIVE) and path.endswith(".wgsl")}
    listed = {path for path in files if path.startswith(NATIVE) and path.endswith(".wgsl")
              and files[path] in DELETE}
    if baked != listed:
        raise ValueError(f"native WGSL inventory differs: {', '.join(sorted(baked ^ listed))}")

    for site in manifest["pow_sites"]:
        for entry in site["files"]:
            path, expected = entry
            if files.get(path) != "delete":
                raise ValueError(f"pow ledger path must be a deletion: {path}")
            lines = blob(commit, path).decode().splitlines()
            actual = [number for number, line in enumerate(lines, 1)
                      if re.search(r"\bpow\s*\(", line)]
            if actual != expected:
                raise ValueError(f"pow ledger drift for {path}: expected {expected}, found {actual}")
            # Check that the recorded sites still contain the same pow expressions.
            for number, expression in site["transfers"].get(path, []):
                if number not in actual or expression not in lines[number - 1]:
                    raise ValueError(f"sRGB pow expression drift for {path}:{number}")
        print(f"Pow ledger verified at baseline: {site['class']}")


def dry_run(commit, files):
    counts = Counter()
    totals = Counter()
    binaries = Counter()
    print(f"Would delete after cutover gates (baseline {commit}):")
    for path, action in files.items():
        count = loc(commit, path)
        counts[action] += 1
        if count is None:
            binaries[action] += 1
        else:
            totals[action] += count
        if action in DELETE:
            print(f"{action:12} {str(count) if count is not None else 'binary':>6}  {path}")
    for action in sorted(counts):
        print(f"{action}: {counts[action]} files, {totals[action]} LOC, {binaries[action]} binary")
    projected_files = sum(counts[action] for action in DELETE)
    projected_loc = sum(totals[action] for action in DELETE)
    print(f"Projected gross deletion: {projected_files} files, {projected_loc} LOC")
    print("Execution requires owner ratification. Dry run only. Zero files changed.")


def audit(before, after, after_paths, files):
    remaining = {path for path in after_paths if files.get(path) in DELETE
                 or (path.startswith(NATIVE) and path.endswith(".wgsl"))}
    missing = {path for path, action in files.items() if action in KEEP and path not in after_paths}
    if remaining or missing:
        problems = [f"retirement path still present: {path}" for path in sorted(remaining)]
        problems += [f"rewrite or coverage path missing: {path}" for path in sorted(missing)]
        raise ValueError("\n".join(problems))

    # Compare the isolated retirement range, including rewritten and newly added files.
    records = git("diff", "--no-ext-diff", "--no-textconv", "--no-renames",
                  "--numstat", "-z", before, after, "--").split(b"\0")[:-1]
    added = removed = before_loc = binary = 0
    before_paths = tree(before)
    for record in records:
        insertions, deletions, name = record.split(b"\t", 2)
        if insertions == b"-":
            binary += 1
        else:
            path = name.decode()
            if path in before_paths:
                before_loc += loc(before, path) or 0
            added += int(insertions)
            removed += int(deletions)
    gross = sum(loc(before, path) or 0 for path, action in files.items() if action in DELETE)
    print(f"Audited commits: {before} -> {after}")
    print(f"Manifest deletions: {sum(action in DELETE for action in files.values())} files, {gross} LOC")
    net = added - removed
    print(f"Changed-file LOC: {before_loc} before, {before_loc + net} after")
    print(f"Actual whole-range LOC: +{added} -{removed} = {net:+d} net ({binary} binary changes)")
    print("Pow ledger deletion paths absent. Native jolt-wgpu WGSL inventory empty.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    modes = parser.add_mutually_exclusive_group(required=True)
    modes.add_argument("--dry-run", nargs="?", const="HEAD", metavar="BASELINE")
    modes.add_argument("--audit", nargs=2, metavar=("BEFORE", "AFTER"))
    args = parser.parse_args()
    manifest, files = load_manifest()
    before = revision(args.dry_run if args.audit is None else args.audit[0])
    verify_baseline(before, tree(before), manifest, files)
    if args.audit is None:
        dry_run(before, files)
    else:
        after = revision(args.audit[1])
        audit(before, after, tree(after), files)


if __name__ == "__main__":
    try:
        main()
    except (ValueError, subprocess.CalledProcessError) as error:
        raise SystemExit(f"U7 audit failed: {error}") from None
