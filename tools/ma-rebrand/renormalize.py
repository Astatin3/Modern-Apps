#!/usr/bin/env python3
"""Renormalize the music/camera rebrand to dev.astatin3.ma.

Idempotent: applies the mechanical package move and text rewrite to the working
tree only (never runs git).  Run from anywhere; the repo root is resolved as the
script's ../.. .

    renormalize.py            # apply
    renormalize.py --check    # change nothing; exit 1 if anything would change
"""

import argparse
import os
import re
import sys

APPS = ("music", "camera")
OLD_PKG, NEW_PKG = "com.vayunmathur", "dev.astatin3.ma"
TEXT_SCOPES = ["music", "camera", "gallery", "auto", "docs/structure/exceptions.tsv"]
SKIP_DIR_NAMES = {"build", ".gradle", ".kotlin", ".cxx", "target", ".idea"}

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(SCRIPT_DIR))

DOT_RE = re.compile(r"com\.vayunmathur\.(music|camera)(?![A-Za-z0-9_])(?!\.permissions\.)")
SLASH_RE = re.compile(r"com/vayunmathur/(music|camera)(?![A-Za-z0-9_])")
JNI_RE = re.compile(r"Java_com_vayunmathur_(music|camera)_")
RESIDUE_RE = re.compile(r"vayunmathur[._/\\]+(music|camera)(?![A-Za-z0-9_])")
NAMESPACE_RE = re.compile(r"^\s*namespace\s*=")
ANDROID_OPEN_RE = re.compile(r"^android \{\s*$")
IMPORT_RE = re.compile(r"^import\s+([^\s]+)(?:\s+as\s+\S+)?\s*$")
PRESERVED_PERMISSION = "vayunmathur.music.permissions."


def rel(path):
    return os.path.relpath(path, ROOT)


def iter_files(path):
    """Yield every regular file under *path*, skipping build/vendor dirs."""
    if os.path.isfile(path):
        yield path
        return
    if not os.path.isdir(path):
        return
    for dirpath, dirnames, filenames in os.walk(path):
        dirnames[:] = [d for d in dirnames if d not in SKIP_DIR_NAMES]
        for name in filenames:
            fp = os.path.join(dirpath, name)
            if os.path.isfile(fp):
                yield fp


def same_bytes(a, b):
    try:
        with open(a, "rb") as fa, open(b, "rb") as fb:
            while True:
                ca = fa.read(65536)
                cb = fb.read(65536)
                if ca != cb:
                    return False
                if not ca:
                    return True
    except OSError:
        return False


def move_tree(src_dir, dest_dir, check, actions):
    """Move files under src_dir into dest_dir with file-level merge rules."""
    for dirpath, dirnames, filenames in os.walk(src_dir):
        dirnames[:] = [d for d in dirnames if d not in SKIP_DIR_NAMES]
        for name in filenames:
            src = os.path.join(dirpath, name)
            relative = os.path.relpath(src, src_dir)
            dest = os.path.join(dest_dir, relative)
            if os.path.exists(dest):
                if os.path.isdir(dest) or not same_bytes(src, dest):
                    sys.stderr.write(
                        "renormalize: refusing to overwrite a differing file:\n"
                        f"  source: {rel(src)}\n"
                        f"  dest:   {rel(dest)}\n"
                    )
                    sys.exit(2)
                actions.append(("MOVE", rel(src), rel(dest)))
                if not check:
                    os.remove(src)
            else:
                actions.append(("MOVE", rel(src), rel(dest)))
                if not check:
                    os.makedirs(os.path.dirname(dest), exist_ok=True)
                    os.replace(src, dest)


def prune_tree(path, check):
    if check:
        return
    for dirpath, _dirnames, _filenames in os.walk(path, topdown=False):
        try:
            os.rmdir(dirpath)
        except OSError:
            pass


def move_package_dirs(check, actions):
    for app in APPS:
        src_root = os.path.join(ROOT, app, "src")
        if not os.path.isdir(src_root):
            continue
        suffix = os.path.join("com", "vayunmathur", app)
        targets = []
        for dirpath, _dirnames, _filenames in os.walk(src_root):
            if dirpath.endswith(os.sep + suffix) or dirpath == suffix:
                targets.append(dirpath)
        for src_dir in targets:
            dest_dir = src_dir[: -len(suffix)] + os.path.join("dev", "astatin3", "ma", app)
            move_tree(src_dir, dest_dir, check, actions)
            if not check:
                prune_tree(src_dir, check)
                parent = os.path.dirname(src_dir)
                for _ in range(2):
                    try:
                        os.rmdir(parent)
                    except OSError:
                        break
                    parent = os.path.dirname(parent)


def move_schema_dirs(check, actions):
    for app in APPS:
        schemas = os.path.join(ROOT, app, "schemas")
        if not os.path.isdir(schemas):
            continue
        old_prefix = f"{OLD_PKG}.{app}"
        for name in sorted(os.listdir(schemas)):
            if name != old_prefix and not name.startswith(old_prefix + "."):
                continue
            src_dir = os.path.join(schemas, name)
            if not os.path.isdir(src_dir):
                continue
            new_name = NEW_PKG + "." + app + name[len(old_prefix):]
            dest_dir = os.path.join(schemas, new_name)
            move_tree(src_dir, dest_dir, check, actions)
            if not check:
                prune_tree(src_dir, check)


def rewrite_text(text):
    """Apply the three substitutions line by line.

    Returns (new_text, import_changed).
    """
    import_changed = False
    out = []
    for line in text.splitlines(keepends=True):
        new_line = DOT_RE.sub(r"dev.astatin3.ma.\1", line)
        new_line = SLASH_RE.sub(r"dev/astatin3/ma/\1", new_line)
        new_line = JNI_RE.sub(r"Java_dev_astatin3_ma_\1_", new_line)
        if new_line != line and (line.startswith("import ") or new_line.startswith("import ")):
            import_changed = True
        out.append(new_line)
    return "".join(out), import_changed


def import_key(line):
    match = IMPORT_RE.match(line)
    path = match.group(1) if match else line[len("import "):].strip()
    if " as " in line:
        group = 4
    elif path.startswith("java."):
        group = 1
    elif path.startswith("javax."):
        group = 2
    elif path.startswith("kotlin."):
        group = 3
    else:
        group = 0
    return (group, path)


def sort_imports(text):
    """Re-insert the renamed dev.astatin3.ma imports at their ktlint position.

    Only the dev.* import lines move; every other line keeps its relative order.
    """
    lines = text.splitlines(keepends=True)
    import_idx = [i for i, line in enumerate(lines) if line.startswith("import ")]
    if not import_idx:
        return text
    start, end = import_idx[0], import_idx[-1]
    block = lines[start : end + 1]
    dev_positions = [
        i for i, line in enumerate(block) if line.startswith("import dev.astatin3.ma.")
    ]
    if not dev_positions:
        return text
    dev_set = set(dev_positions)
    dev_lines = sorted((block[i] for i in dev_positions), key=import_key)
    rest = [line for i, line in enumerate(block) if i not in dev_set]
    result = list(rest)
    for dev_line in dev_lines:
        key = import_key(dev_line)
        insert_at = len(result)
        for j, line in enumerate(result):
            if line.startswith("import ") and import_key(line) > key:
                insert_at = j
                break
        result.insert(insert_at, dev_line)
    # The block must start with an import and hold no blank run: when the first
    # import moves elsewhere its former separator would double the blank line
    # before the block. Keep every remaining line in its original order.
    while result and not result[0].strip():
        result.pop(0)
    collapsed = []
    for line in result:
        if not line.strip() and collapsed and not collapsed[-1].strip():
            continue
        collapsed.append(line)
    lines[start : end + 1] = collapsed
    return "".join(lines)


def scan_residues(text, where, residues):
    for match in RESIDUE_RE.finditer(text):
        start = match.start()
        if text[start : start + len(PRESERVED_PERMISSION)] == PRESERVED_PERMISSION:
            continue
        line = text.count("\n", 0, start) + 1
        residues.append(f"{where}:{line}: {match.group(0)}")


def rewrite_scope(check, actions, residues):
    for scope in TEXT_SCOPES:
        path = os.path.join(ROOT, scope)
        if not os.path.exists(path):
            continue
        for fp in iter_files(path):
            where = rel(fp)
            try:
                with open(fp, "rb") as fh:
                    raw = fh.read()
                text = raw.decode("utf-8")
            except (UnicodeDecodeError, OSError):
                continue
            new_text, import_changed = rewrite_text(text)
            if import_changed:
                new_text = sort_imports(new_text)
            scan_residues(new_text, where, residues)
            if new_text != text:
                actions.append(("CHANGE", where, None))
                if not check:
                    with open(fp, "wb") as fh:
                        fh.write(new_text.encode("utf-8"))


def scan_path_residues(residues):
    bad_path_re = re.compile(r"com/vayunmathur/(music|camera)(?![A-Za-z0-9_])")
    bad_schema_re = re.compile(r"schemas/com\.vayunmathur\.")
    for scope in TEXT_SCOPES:
        path = os.path.join(ROOT, scope)
        if not os.path.exists(path):
            continue
        for dirpath, dirnames, filenames in os.walk(path):
            dirnames[:] = [d for d in dirnames if d not in SKIP_DIR_NAMES]
            for name in list(dirnames) + filenames:
                candidate = rel(os.path.join(dirpath, name)).replace(os.sep, "/")
                if bad_path_re.search(candidate) or bad_schema_re.search(candidate):
                    residues.append(f"{candidate}: stale rename path")


def ensure_namespaces(check, actions):
    for app in APPS:
        fp = os.path.join(ROOT, app, "build.gradle.kts")
        if not os.path.isfile(fp):
            continue
        with open(fp, "rb") as fh:
            text = fh.read().decode("utf-8")
        lines = text.splitlines(keepends=True)
        want = f'    namespace = "dev.astatin3.ma.{app}"\n'
        ns_idx = next(
            (i for i, line in enumerate(lines) if NAMESPACE_RE.match(line.rstrip("\n"))),
            None,
        )
        if ns_idx is not None:
            if lines[ns_idx] != want:
                lines[ns_idx] = want
        else:
            android_idx = next(
                (i for i, line in enumerate(lines) if ANDROID_OPEN_RE.match(line.rstrip("\n"))),
                None,
            )
            if android_idx is None:
                sys.stderr.write(f"renormalize: no android {{ }} block in {rel(fp)}\n")
                sys.exit(2)
            lines.insert(android_idx + 1, want)
        new_text = "".join(lines)
        if new_text != text:
            actions.append(("CHANGE", rel(fp), None))
            if not check:
                with open(fp, "wb") as fh:
                    fh.write(new_text.encode("utf-8"))


def main():
    parser = argparse.ArgumentParser(
        description="Renormalize the music/camera rebrand to dev.astatin3.ma."
    )
    parser.add_argument(
        "--check",
        action="store_true",
        help="change nothing; exit 1 if a rename is needed or a residue remains",
    )
    args = parser.parse_args()
    check = args.check

    actions = []
    residues = []

    move_package_dirs(check, actions)
    move_schema_dirs(check, actions)
    rewrite_scope(check, actions, residues)
    ensure_namespaces(check, actions)
    scan_path_residues(residues)

    changed = [a for a in actions if a[0] == "CHANGE"]
    moved = [a for a in actions if a[0] == "MOVE"]

    if check:
        for kind, src, dest in actions:
            if kind == "MOVE":
                print(f"WOULD MOVE {src} -> {dest}")
            else:
                print(f"WOULD CHANGE {src}")
        for residue in residues:
            print(f"RESIDUE {residue}")
        if actions or residues:
            print(
                f"renormalize: not clean ({len(moved)} moves, {len(changed)} files, "
                f"{len(residues)} residues)"
            )
            return 1
        print("renormalize: clean")
        return 0

    print(
        f"renormalize: moved {len(moved)} files, rewrote {len(changed)} files, "
        f"{len(residues)} residues"
    )
    return 1 if residues else 0


if __name__ == "__main__":
    sys.exit(main())
