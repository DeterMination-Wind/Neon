#!/usr/bin/env python3
"""Deterministic repository rule checks converted from AGENTS.md & docs/conventions.md.

Checks enforced:
  R1: mod.json, mod.hjson, and build.gradle version/entry-point consistency.
  R2: Temporary dev identity (name="Neon-dev" or version="0.0.0") must never be committed.
  R3: tools/bektools-bundles/bundle.properties and bundle_zh_CN.properties key parity & merged presence.
  R4: No build/cache artifacts (dist/, build/, .gradle-user-home*) tracked in git.
  R5: Markdown prose no-soft-wrap check (one paragraph per line).
  R6: Commit message convention check (--commit-msg <file>): `Neon: <summary>`, no trailing period, no soft-wrapped paragraphs.
"""

from __future__ import annotations

import argparse
import json
import pathlib
import re
import subprocess
import sys

REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent

REQUIRED_MAIN = "bektools.BekToolsMod"
REQUIRED_MAIN_X = "bektools.BekToolsModX"


def load_bundle_keys(path: pathlib.Path) -> set[str]:
    keys: set[str] = set()
    for line in path.read_text(encoding="utf-8").splitlines():
        stripped = line.strip()
        if not stripped or stripped.startswith("#") or "=" not in stripped:
            continue
        keys.add(stripped.split("=", 1)[0].strip())
    return keys


def check_descriptors(errors: list[str]) -> None:
    mod_json_path = REPO_ROOT / "mod.json"
    mod_hjson_path = REPO_ROOT / "mod.hjson"
    build_gradle_path = REPO_ROOT / "build.gradle"

    mod_json = json.loads(mod_json_path.read_text(encoding="utf-8"))
    mod_hjson = mod_hjson_path.read_text(encoding="utf-8")
    build_gradle = build_gradle_path.read_text(encoding="utf-8")

    # Entry points
    if mod_json.get("main") != REQUIRED_MAIN:
        errors.append(f"[R1] mod.json main must be {REQUIRED_MAIN}, got {mod_json.get('main')!r}")
    if mod_json.get("mainX") != REQUIRED_MAIN_X:
        errors.append(f"[R1] mod.json mainX must be {REQUIRED_MAIN_X}, got {mod_json.get('mainX')!r}")

    m_hjson_main = re.search(r'main\s*:\s*"([^"]+)"', mod_hjson)
    m_hjson_main_x = re.search(r'mainX\s*:\s*"([^"]+)"', mod_hjson)
    if not m_hjson_main or m_hjson_main.group(1) != REQUIRED_MAIN:
        errors.append(f"[R1] mod.hjson main must be {REQUIRED_MAIN}")
    if not m_hjson_main_x or m_hjson_main_x.group(1) != REQUIRED_MAIN_X:
        errors.append(f"[R1] mod.hjson mainX must be {REQUIRED_MAIN_X}")

    # Version consistency & dev-identity guard
    v_json = str(mod_json.get("version", ""))
    m_hjson_ver = re.search(r'version\s*:\s*"([^"]+)"', mod_hjson)
    v_hjson = m_hjson_ver.group(1) if m_hjson_ver else ""
    m_gradle_ver = re.search(r'^version\s*=\s*"([^"]+)"', build_gradle, re.MULTILINE)
    v_gradle = m_gradle_ver.group(1) if m_gradle_ver else ""

    if not (v_json == v_hjson == v_gradle and v_json):
        errors.append(
            f"[R1] Version mismatch: mod.json={v_json!r}, mod.hjson={v_hjson!r}, build.gradle={v_gradle!r}"
        )

    name_json = str(mod_json.get("name", ""))
    m_hjson_name = re.search(r'name\s*:\s*"([^"]+)"', mod_hjson)
    name_hjson = m_hjson_name.group(1) if m_hjson_name else ""
    if name_json == "Neon-dev" or name_hjson == "Neon-dev" or v_json == "0.0.0" or v_hjson == "0.0.0":
        errors.append("[R2] Temporary dev identity (Neon-dev / 0.0.0) must not be committed.")


def check_bundle_parity(errors: list[str]) -> None:
    src_en = REPO_ROOT / "tools/bektools-bundles/bundle.properties"
    src_zh = REPO_ROOT / "tools/bektools-bundles/bundle_zh_CN.properties"
    merged_en = REPO_ROOT / "src/main/resources/bundles/bundle.properties"
    merged_zh = REPO_ROOT / "src/main/resources/bundles/bundle_zh_CN.properties"

    en_keys = load_bundle_keys(src_en)
    zh_keys = load_bundle_keys(src_zh)
    if en_keys != zh_keys:
        only_en = sorted(en_keys - zh_keys)
        only_zh = sorted(zh_keys - en_keys)
        if only_en:
            errors.append(f"[R3] Keys in tools/bektools-bundles/bundle.properties missing in bundle_zh_CN.properties: {only_en}")
        if only_zh:
            errors.append(f"[R3] Keys in tools/bektools-bundles/bundle_zh_CN.properties missing in bundle.properties: {only_zh}")

    merged_en_keys = load_bundle_keys(merged_en)
    merged_zh_keys = load_bundle_keys(merged_zh)
    missing_merged_en = sorted(en_keys - merged_en_keys)
    missing_merged_zh = sorted(zh_keys - merged_zh_keys)
    if missing_merged_en:
        errors.append(f"[R3] Keys missing in merged bundle.properties: {missing_merged_en}")
    if missing_merged_zh:
        errors.append(f"[R3] Keys missing in merged bundle_zh_CN.properties: {missing_merged_zh}")


def check_tracked_artifacts(errors: list[str], staged_only: bool) -> None:
    cmd = ["git", "diff", "--cached", "--name-only"] if staged_only else ["git", "ls-files"]
    try:
        res = subprocess.run(cmd, cwd=REPO_ROOT, capture_output=True, text=True, check=True)
    except Exception:
        return
    forbidden_prefixes = ("dist/", "build/", ".gradle-user-home")
    for rel in res.stdout.splitlines():
        if rel.startswith(forbidden_prefixes):
            errors.append(f"[R4] Forbidden build/cache artifact in git: {rel}")


def is_prose_line(line: str) -> bool:
    s = line.strip()
    if not s:
        return False
    if s.startswith(("#", "-", "*", ">", "|", "```", "~~~", "<")):
        return False
    if re.match(r"^\d+\.\s+", s):
        return False
    return True


def check_markdown_soft_wraps(errors: list[str], files: list[pathlib.Path]) -> None:
    for path in files:
        if not path.is_file():
            continue
        lines = path.read_text(encoding="utf-8").splitlines()
        in_fence = False
        for i, line in enumerate(lines):
            if line.strip().startswith(("```", "~~~")):
                in_fence = not in_fence
                continue
            if in_fence or i == 0:
                continue
            prev = lines[i - 1]
            if prev.strip().startswith(("```", "~~~")):
                continue
            if is_prose_line(prev) and is_prose_line(line):
                rel = path.relative_to(REPO_ROOT).as_posix()
                errors.append(f"[R5] Soft line-wrap in Markdown prose at {rel}:{i + 1}")
                break


def check_commit_message(msg_path: pathlib.Path, errors: list[str]) -> None:
    raw_lines = msg_path.read_text(encoding="utf-8").splitlines()
    lines = [l for l in raw_lines if not l.startswith("#")]
    while lines and not lines[0].strip():
        lines.pop(0)
    if not lines:
        errors.append("[R6] Commit message must not be empty.")
        return
    subject = lines[0]
    if subject.startswith(("Merge ", "Revert ")):
        return
    if not subject.startswith("Neon: ") or len(subject) <= len("Neon: "):
        errors.append(f"[R6] Commit subject must start with 'Neon: <summary>', got: {subject!r}")
    if subject.endswith((".", "。")):
        errors.append(f"[R6] Commit subject must not end with a period: {subject!r}")
    if len(lines) > 1 and lines[1].strip():
        errors.append("[R6] Commit message must have a blank line between subject and body.")
    for i in range(2, len(lines)):
        if is_prose_line(lines[i - 1]) and is_prose_line(lines[i]):
            errors.append(f"[R6] Soft line-wrap detected in commit message body at line {i + 1}.")
            break


def collect_markdown_files(staged_only: bool) -> list[pathlib.Path]:
    if staged_only:
        res = subprocess.run(
            ["git", "diff", "--cached", "--name-only", "--diff-filter=ACM"],
            cwd=REPO_ROOT,
            capture_output=True,
            text=True,
            check=False,
        )
        return [
            REPO_ROOT / p
            for p in res.stdout.splitlines()
            if p.endswith(".md") and not p.startswith(".mimocode/")
        ]

    candidates = [
        REPO_ROOT / "AGENTS.md",
        REPO_ROOT / "README.md",
        REPO_ROOT / "RELEASE_NOTES.md",
        REPO_ROOT / "tools/AGENTS.md",
        REPO_ROOT / "src/main/java/bektools/AGENTS.md",
        REPO_ROOT / "src/main/java/mdtxcompat/AGENTS.md",
    ]
    docs_dir = REPO_ROOT / "docs"
    if docs_dir.is_dir():
        candidates.extend(sorted(docs_dir.rglob("*.md")))
    return [p for p in candidates if p.is_file()]


def main() -> int:
    parser = argparse.ArgumentParser(description="Verify Neon deterministic repository rules.")
    parser.add_argument("--staged", action="store_true", help="Check staged files (for pre-commit hook).")
    parser.add_argument("--commit-msg", type=pathlib.Path, help="Validate a commit message file.")
    args = parser.parse_args()

    errors: list[str] = []
    if args.commit_msg is not None:
        check_commit_message(args.commit_msg, errors)
    else:
        check_descriptors(errors)
        check_bundle_parity(errors)
        check_tracked_artifacts(errors, staged_only=args.staged)
        check_markdown_soft_wraps(errors, collect_markdown_files(staged_only=args.staged))

    if errors:
        print(f"Found {len(errors)} repository rule violation(s):", file=sys.stderr)
        for err in errors:
            print(f"  - {err}", file=sys.stderr)
        return 1

    label = "commit-msg" if args.commit_msg else ("staged" if args.staged else "full")
    print(f"check_repo_rules.py passed ({label})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
