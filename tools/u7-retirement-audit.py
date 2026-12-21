#!/usr/bin/env python3
"""Read-only U7 inventory and LOC audit. Execution requires owner ratification."""

import argparse
from collections import Counter
import json
from pathlib import Path, PurePosixPath
import re
import subprocess

ROOT = Path(__file__).resolve().parent.parent
MANIFEST = "tools/u7-retirement-manifest.json"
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


def load_manifest(commit):
    manifest = json.loads(blob(commit, MANIFEST).decode())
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
    for source, target in manifest.get("test_replacements", {}).items():
        if (files.get(source) != "test-migrate" or not isinstance(target, str)
                or not target.startswith("test/") or target == source
                or files.get(target) in DELETE):
            raise ValueError(f"invalid test replacement: {source} -> {target}")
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
    projected_binary = sum(binaries[action] for action in DELETE)
    print(f"Projected gross deletion: {projected_files} files, {projected_loc} LOC, {projected_binary} binary")
    print("Execution requires owner ratification. Dry run only. Zero files changed.")


def audit(before, after, before_paths, after_paths, files, replacements):
    remaining = {path for path in after_paths if files.get(path) in DELETE
                 or (path.startswith(NATIVE) and path.endswith(".wgsl"))}
    required = {replacements.get(path, path) for path, action in files.items() if action in KEEP}
    missing = required - after_paths
    if remaining or missing:
        problems = [f"retirement path still present: {path}" for path in sorted(remaining)]
        problems += [f"rewrite or coverage path missing: {path}" for path in sorted(missing)]
        raise ValueError("\n".join(problems))

    # Compare the isolated retirement range, including rewritten and newly added files.
    changed = git("diff", "--no-ext-diff", "--no-textconv", "--no-renames",
                  "--name-only", "-z", before, after, "--").decode().split("\0")[:-1]
    before_loc = after_loc = binary = 0
    for path in changed:
        old = loc(before, path) if path in before_paths else 0
        new = loc(after, path) if path in after_paths else 0
        before_loc += old or 0
        after_loc += new or 0
        if old is None or new is None:
            binary += 1
    deleted = [loc(before, path) for path, action in files.items() if action in DELETE]
    gross = sum(count or 0 for count in deleted)
    print(f"Audited commits: {before} -> {after}")
    print(f"Manifest deletions: {len(deleted)} files, {gross} LOC, {deleted.count(None)} binary")
    print(f"Changed-file LOC: {before_loc} before, {after_loc} after")
    print(f"Actual whole-range LOC: {after_loc - before_loc:+d} net ({binary} binary changes)")
    print("Pow ledger deletion paths absent. Native jolt-wgpu WGSL inventory empty.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    modes = parser.add_mutually_exclusive_group(required=True)
    modes.add_argument("--dry-run", nargs="?", const="HEAD", metavar="BASELINE")
    modes.add_argument("--audit", nargs=2, metavar=("BEFORE", "AFTER"))
    args = parser.parse_args()
    before = revision(args.dry_run if args.audit is None else args.audit[0])
    after = revision(args.audit[1]) if args.audit else None
    if after:
        try:
            git("merge-base", "--is-ancestor", before, after)
        except subprocess.CalledProcessError as error:
            if error.returncode != 1:
                raise
            raise ValueError("BEFORE must be an ancestor of AFTER") from None
    manifest, files = load_manifest(after or before)
    before_paths = tree(before)
    verify_baseline(before, before_paths, manifest, files)
    if after:
        audit(before, after, before_paths, tree(after), files, manifest.get("test_replacements", {}))
    else:
        dry_run(before, files)



if __name__ == "__main__":
    try:
        main()
    except (UnicodeDecodeError, ValueError, subprocess.CalledProcessError) as error:
        raise SystemExit(f"U7 audit failed: {error}") from None
