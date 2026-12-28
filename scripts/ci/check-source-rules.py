#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""Source rules the other linters cannot enforce, for every shipped source file.

Usage: check-source-rules.py [repository root]
Exit status: 0 clean, 1 rule broken, 2 the check could not run.

No logging (message content must never reach a log), no Java files and, in Compose
files, no string literal as screen text.
"""

import os
import re
import subprocess
import sys

PRINT = re.compile(r"(?<![\w`])print(?:ln)?\s*\(|(?<![\w`)\]?])::\s*print(?:ln)?\b")
PRINT_REASON = "No print or println."
# What may stand before a print that is not the standard library's: another receiver, or `fun`.
OTHER_PRINT = re.compile(r"(?:(?<!\bkotlin\.io)\.|\bfun(?:\s*<[^<>()]*>)?)$")

LOGGING = [
    # An import can give either of these another name, which the other patterns would miss.
    (r"\bimport\s+kotlin\s*\.\s*io\s*\.\s*print(?:ln)?\b", PRINT_REASON),
    (r"\bimport\s+java\s*\.\s*lang\s*\.\s*System\s+as\b", "No renamed System import."),
    (r"\bprintStackTrace\b", "No printStackTrace."),
    (r"\bandroid\s*\.\s*util\s*\.\s*Log\b|\bimport\s+android\s*\.\s*util\s*\.\s*\*", "No android.util.Log."),
    (r"\bSystem\s*\.\s*(?:out|err)\b", "No System.out or System.err."),
    # On Android this reaches logcat.
    (r"\bjava\s*\.\s*util\s*\.\s*logging\b", "No java.util.logging."),
]

# Each ends at the opening quote of the literal.
SCREEN_TEXT = re.compile(r'(?:\b(?:Basic)?Text\s*\(|\b(?:text|contentDescription|onClickLabel)\s*=)\s*(?=")')
# The start of an argument whose value may choose between literals.
TEXT_ARGUMENT = re.compile(r"\b(?:Basic)?Text\s*\(|(?<=[(,])\s*(?:text|contentDescription|onClickLabel)\s*=(?!=)")
# What stands before a literal that is the result of an if, when or ?: expression.
RESULT = re.compile(r"(?:\)|\belse|->|\?:)\s*\{?$")
# A literal before an arrow, or in a list of them inside braces, is a condition of a when.
CONDITION = re.compile(r'"+\s*"+\s*->')
CONDITION_LIST = re.compile(r'"+\s*"+\s*,')
SCREEN_TEXT_REASON = "Screen text must come from a string resource."
# `val text = "abc"` declares a value; it is not an argument.
DECLARATION = re.compile(r"\b(?:val|var)$")


class ScanError(Exception):
    """A string literal that cannot be closed, so the rest of the file cannot be trusted."""


def scan(source):
    """Returns the code with comments and string contents blanked, and each literal's own text.

    The blanked code keeps every offset and line break. Literals are keyed by the offset of
    their opening quote and leave out templates, whose code stays visible.
    """
    code = list(source)
    literals = {}
    end = len(source)

    def blank(start, stop):
        for i in range(start, min(stop, end)):
            if code[i] != "\n":
                code[i] = " "

    def block_comment(i):
        depth = 0
        start = i
        while i < end:
            if source.startswith("/*", i):
                depth, i = depth + 1, i + 2
            elif source.startswith("*/", i):
                depth, i = depth - 1, i + 2
                if depth == 0:
                    break
            else:
                i += 1
        blank(start, i)
        return i

    def string(i):
        opening = i
        quote = '"""' if source.startswith('"""', i) else '"'
        raw = quote == '"""'
        i += len(quote)
        text = []
        while True:
            if i >= end or (not raw and (source[i] == "\n" or source.startswith("\\\n", i))):
                raise ScanError(source.count("\n", 0, opening) + 1)
            if source.startswith(quote, i):
                # A raw string may end in quotes: only the last three close it.
                if not (raw and source.startswith('"', i + 3)):
                    break
            if not raw and source[i] == "\\":
                # An escape such as \n is not a word; a \uXXXX one may be.
                if source.startswith("u", i + 1):
                    try:
                        text.append(chr(int(source[i + 2 : i + 6], 16)))
                    except ValueError:
                        pass
                    step = 6
                else:
                    step = 2
                blank(i, i + step)
                i += step
            elif source.startswith("${", i):
                i = block(i + 2)
            elif source[i] == "$" and i + 1 < end and (source[i + 1].isalpha() or source[i + 1] == "_"):
                i += 1
                while i < end and (source[i].isalnum() or source[i] == "_"):
                    i += 1
            else:
                text.append(source[i])
                blank(i, i + 1)
                i += 1
        literals[opening] = "".join(text)
        return i + len(quote)

    def block(i, top=False):
        """Reads code from i up to the end of the file, or of the current ${ } template."""
        depth = 0
        while i < end:
            if source.startswith("//", i):
                stop = source.find("\n", i)
                stop = end if stop < 0 else stop
                blank(i, stop)
                i = stop
            elif source.startswith("/*", i):
                i = block_comment(i)
            elif source[i] == '"':
                i = string(i)
            elif source[i] == "'":
                stop = i + (3 if source.startswith("\\", i + 1) else 2)
                stop = source.find("'", stop)
                stop = end if stop < 0 else stop
                blank(i + 1, stop)
                i = stop + 1
            elif source[i] == "`":
                stop = source.find("`", i + 1)
                stop = end if stop < 0 else stop
                blank(i + 1, stop)
                i = stop + 1
            elif source[i] == "{":
                depth, i = depth + 1, i + 1
            elif source[i] == "}":
                if depth == 0 and not top:
                    return i + 1
                depth, i = depth - 1, i + 1
            else:
                i += 1
        return i

    block(0, top=True)
    return "".join(code), literals


def chosen_literals(code, literals, start):
    """Yields the literals an argument starting at start may result in, not those passed to a call in it."""
    parens = braces = 0
    for i in range(start, len(code)):
        char = code[i]
        if char == "(":
            parens += 1
        elif char == ")":
            parens -= 1
        elif char == "{":
            braces += 1
        elif char == "}":
            braces -= 1
        if parens < 0 or braces < 0 or (char == "," and parens == braces == 0):
            return
        if i in literals and parens == 0 and RESULT.search(code[start:i].rstrip()):
            if not (CONDITION.match(code, i) or (braces and CONDITION_LIST.match(code, i))):
                yield i


def violations(source):
    code, literals = scan(source)
    found = set()

    def add(offset, reason):
        found.add((code.count("\n", 0, offset) + 1, reason))

    for match in PRINT.finditer(code):
        before = code[: match.start()].rstrip()
        if not (match.group().startswith("print") and OTHER_PRINT.search(before)):
            add(match.start(), PRINT_REASON)

    for pattern, reason in LOGGING:
        for match in re.finditer(pattern, code):
            add(match.start(), reason)

    if re.search(r"\bandroidx\s*\.\s*compose\b|@Composable\b", code):
        for match in SCREEN_TEXT.finditer(code):
            if match.group().startswith(("text", "contentDescription")) and DECLARATION.search(
                code[: match.start()].rstrip()
            ):
                continue
            if any(c.isalpha() for c in literals.get(match.end(), "")):
                add(match.end(), SCREEN_TEXT_REASON)
        for match in TEXT_ARGUMENT.finditer(code):
            for offset in chosen_literals(code, literals, match.end()):
                if any(c.isalpha() for c in literals[offset]):
                    add(offset, SCREEN_TEXT_REASON)

    return sorted(found)


def shipped(path):
    """True for a file under src/<set>/ where the set is not a test set."""
    match = re.search(r"(?:^|/)src/([^/]+)/", path)
    return bool(match) and not match.group(1).startswith(("test", "androidTest"))


def main(argv):
    root = argv[1] if len(argv) > 1 else "."
    listing = subprocess.run(["git", "-C", root, "ls-files", "-z", "--", "*.kt", "*.java"], stdout=subprocess.PIPE)
    if listing.returncode != 0:
        print("Source rule check could not list the files.", file=sys.stderr)
        return 2

    failed = False
    for path in filter(shipped, os.fsdecode(listing.stdout).split("\0")):
        full = os.path.join(root, path)
        if not os.path.lexists(full):
            continue  # Deleted but not yet staged.
        if path.endswith(".java"):
            # No other check here reads Java, so none is let through.
            print("::error file=%s,line=1::%s:1: The app is Kotlin only." % (path, path))
            failed = True
            continue
        try:
            with open(full, encoding="utf-8") as file:
                source = file.read()
        except (OSError, UnicodeError) as error:
            print("Source rule check could not read %s: %s" % (path, type(error).__name__), file=sys.stderr)
            return 2
        try:
            found = violations(source)
        except ScanError as error:
            print("Source rule check could not read %s: unclosed string on line %d." % (path, error.args[0]), file=sys.stderr)
            return 2
        for line, reason in found:
            print("::error file=%s,line=%d::%s:%d: %s" % (path, line, path, line, reason))
            failed = True

    if failed:
        print("Source rule check failed.")
        return 1
    print("Source rule check passed.")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
