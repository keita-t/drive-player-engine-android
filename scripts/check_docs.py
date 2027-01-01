#!/usr/bin/env python3
"""Checks the Markdown files: links lead somewhere, every document is reachable, and code blocks are closed."""

import pathlib
import re
import sys
import unicodedata

ROOT = pathlib.Path(__file__).resolve().parent.parent
IGNORED = {".git", ".gradle", ".local_build", "build", "target"}
LINK = re.compile(r"(?<!!)\[[^\]]*\]\(([^)\s]+)\)")


def documents():
    return sorted(path for path in ROOT.rglob("*.md") if not IGNORED & set(path.relative_to(ROOT).parts))


def without_code(text):
    """The text with fenced blocks, comments and inline code taken out, which hold examples and no links."""
    text = re.sub(r"^(```|~~~).*?^\1", "", text, flags=re.M | re.S)
    return re.sub(r"<!--.*?-->|`[^`\n]*`", "", text, flags=re.S)


def anchors(text):
    """The names GitHub gives to the headings."""
    found = {}
    for heading in re.findall(r"^#{1,6} +(.+?) *#*$", re.sub(r"^(```|~~~).*?^\1", "", text, flags=re.M | re.S), flags=re.M):
        heading = re.sub(r"\[([^\]]*)\]\([^)]*\)|`", r"\1", heading).lower()
        name = "".join(c for c in heading if c in " -_" or unicodedata.category(c)[0] in "LN").replace(" ", "-")
        count = found.get(name, 0)
        found[name] = count + 1
        if count:
            found[f"{name}-{count}"] = 1
    return set(found)


def main():
    problems, linked = [], set()
    texts = {path: path.read_text(encoding="utf-8") for path in documents()}
    for path, text in texts.items():
        name = path.relative_to(ROOT)
        if len(re.findall(r"^```", text, flags=re.M)) % 2:
            problems.append(f"{name}: a code block is not closed")
        for target in LINK.findall(without_code(text)):
            if re.match(r"[a-z]+:", target):
                continue
            file, _, anchor = target.partition("#")
            destination = (path.parent / file).resolve() if file else path
            if not destination.exists():
                problems.append(f"{name}: {target} does not exist")
                continue
            if destination.is_dir():
                destination /= "README.md"
            linked.add(destination)
            if anchor and destination in texts and anchor not in anchors(texts[destination]):
                problems.append(f"{name}: {target} has no such heading")
    for path in texts:
        if path not in linked and path.parent != ROOT:
            problems.append(f"{path.relative_to(ROOT)}: no document links to it")
    print("\n".join(problems) or f"{len(texts)} documents are in order")
    return bool(problems)


if __name__ == "__main__":
    sys.exit(main())
