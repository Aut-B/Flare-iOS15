#!/usr/bin/env python3
"""Fill missing keys in compiled Apple .lproj localization tables from a source language.

Apple's Bundle localization lookup stops at the first matching <lang>.lproj/<Table>.strings
file and falls back to the key (or caller-supplied defaultValue) rather than checking
en.lproj/<Table>.strings when a key is absent. Because Flare uses identifier-style keys
(e.g. `appearance_post_line_spacing`), untranslated entries in non-English locales would
otherwise render raw keys at runtime.

This build-phase script patches the compiled .lproj tables inside the built app bundle,
keeping Localizable.xcstrings untouched as the source of truth for translation status.
"""

import argparse
import os
import plistlib
import stat
import subprocess
import sys
import tempfile
from pathlib import Path
from typing import AbstractSet, Any, Dict, List, Optional, Tuple
from xml.parsers.expat import ExpatError

DEFAULT_FILE_MODE = 0o644


def load_strings_plist(path: Path) -> Dict[str, Any]:
    """Load an Apple .strings / .stringsdict file (binary plist, XML plist, or OpenStep text)."""
    raw = path.read_bytes()
    try:
        data = plistlib.loads(raw)
    except (plistlib.InvalidFileException, ExpatError, UnicodeDecodeError):
        # Fallback for OpenStep text .strings files and Xcode's UTF-16LE XML plists
        # that declare encoding="UTF-8": let plutil normalize to binary plist on stdout.
        proc = subprocess.run(
            ["/usr/bin/plutil", "-convert", "binary1", "-o", "-", str(path)],
            capture_output=True,
            check=False,
        )
        if proc.returncode != 0:
            stderr = proc.stderr.decode("utf-8", errors="replace").strip()
            raise ValueError(f"Failed to parse plist/strings file {path}: {stderr}")
        data = plistlib.loads(proc.stdout)

    if not isinstance(data, dict):
        raise ValueError(f"Expected dictionary plist in {path}, got {type(data).__name__}")
    return data


def write_binary_plist_atomic(path: Path, data: Dict[str, Any]) -> None:
    """Atomically write a dictionary as an Apple binary property list, preserving permissions."""
    mode = stat.S_IMODE(path.stat().st_mode) if path.exists() else DEFAULT_FILE_MODE
    fd, tmp_name = tempfile.mkstemp(prefix=f".{path.name}.", dir=str(path.parent))
    tmp_path = Path(tmp_name)
    try:
        with os.fdopen(fd, "wb") as handle:
            plistlib.dump(data, handle, fmt=plistlib.FMT_BINARY)
        os.chmod(tmp_path, mode)
        os.replace(tmp_path, path)
    except Exception:
        try:
            tmp_path.unlink()
        except OSError:
            pass
        raise


def merge_missing_entries(
    target: Dict[str, Any],
    source: Dict[str, Any],
    excluded_keys: AbstractSet[str] = frozenset(),
) -> int:
    """Copy keys from source into target unless already in target or excluded_keys."""
    added = 0
    for key, value in source.items():
        if key not in target and key not in excluded_keys:
            target[key] = value
            added += 1
    return added


def fill_missing_localizations(
    resources_dir: Path,
    source_lang: str = "en",
    table: str = "Localizable",
) -> Tuple[int, int]:
    """Fill missing keys in every non-source <lang>.lproj table from <source_lang>.lproj.

    Returns (updated_language_count, total_filled_entries).
    """
    source_lproj = resources_dir / f"{source_lang}.lproj"
    source_strings_path = source_lproj / f"{table}.strings"
    source_stringsdict_path = source_lproj / f"{table}.stringsdict"

    if not source_strings_path.is_file():
        raise FileNotFoundError(
            f"Source localization table not found: {source_strings_path}"
        )

    source_strings = load_strings_plist(source_strings_path)
    source_stringsdict: Optional[Dict[str, Any]] = (
        load_strings_plist(source_stringsdict_path)
        if source_stringsdict_path.is_file()
        else None
    )

    updated_langs = 0
    total_filled = 0

    for lproj in sorted(resources_dir.glob("*.lproj")):
        if not lproj.is_dir():
            continue
        lang = lproj.stem
        if lang == source_lang or lang == "Base":
            continue

        lang_modified = False
        target_strings_path = lproj / f"{table}.strings"
        target_strings: Dict[str, Any] = {}
        existing_target_strings_keys = frozenset()

        if target_strings_path.is_file():
            target_strings = load_strings_plist(target_strings_path)
            existing_target_strings_keys = frozenset(target_strings.keys())
            added = merge_missing_entries(target_strings, source_strings)
            if added > 0:
                write_binary_plist_atomic(target_strings_path, target_strings)
                total_filled += added
                lang_modified = True

        target_stringsdict_path = lproj / f"{table}.stringsdict"
        if source_stringsdict is not None and (
            target_stringsdict_path.is_file() or target_strings_path.is_file()
        ):
            target_stringsdict = (
                load_strings_plist(target_stringsdict_path)
                if target_stringsdict_path.is_file()
                else {}
            )
            added_dict = merge_missing_entries(
                target_stringsdict,
                source_stringsdict,
                excluded_keys=existing_target_strings_keys,
            )
            if added_dict > 0:
                write_binary_plist_atomic(target_stringsdict_path, target_stringsdict)
                total_filled += added_dict
                lang_modified = True

        if lang_modified:
            updated_langs += 1

    return updated_langs, total_filled


def main(argv: Optional[List[str]] = None) -> int:
    parser = argparse.ArgumentParser(
        description="Fill missing compiled Apple localization entries from the default language."
    )
    parser.add_argument(
        "resources_dir",
        type=Path,
        help="Path to the built bundle's resources directory containing *.lproj folders.",
    )
    parser.add_argument(
        "--source-lang",
        default="en",
        help="Fallback language lproj name (default: en).",
    )
    parser.add_argument(
        "--table",
        default="Localizable",
        help="Strings table name without extension (default: Localizable).",
    )
    args = parser.parse_args(argv)

    updated_langs, total_filled = fill_missing_localizations(
        resources_dir=args.resources_dir,
        source_lang=args.source_lang,
        table=args.table,
    )
    if total_filled > 0:
        print(
            f"Filled {total_filled} missing {args.table} localization entries "
            f"across {updated_langs} languages from {args.source_lang}.lproj."
        )
    else:
        print(f"No missing {args.table} localization entries to fill from {args.source_lang}.lproj.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
