"""Static sanity check for the migration parts (no PostgreSQL available here).

Checks per file:
  * line comments, quoted strings and quoted identifiers are skipped correctly
    (unbalanced quotes = error);
  * parentheses are balanced in the code around dollar-quoted bodies and inside them;
  * dollar-quote tags ($fn$, $do$, ...) are paired in order;
  * BEGIN/COMMIT are balanced for migration parts.

Nothing is executed; this only catches typos and cut-off fragments.
"""
import re
import sys
from pathlib import Path

DIR = Path(__file__).resolve().parent.parent / "migrations"
TAG = re.compile(r"\$([A-Za-z_]*)\$")


def scan(text, src, where):
    errors, depth, i, n = [], 0, 0, len(text)
    while i < n:
        ch = text[i]
        if text.startswith("--", i):
            j = text.find("\n", i)
            i = n if j < 0 else j + 1
            continue
        if text.startswith("/*", i):
            j = text.find("*/", i + 2)
            if j < 0:
                errors.append(f"{src}: незакрытый комментарий /* в {where}")
                return errors, depth
            i = j + 2
            continue
        if ch == "'":
            j = i + 1
            while True:
                k = text.find("'", j)
                if k < 0:
                    errors.append(f"{src}: незакрытая строка в {where}")
                    return errors, depth
                if text.startswith("''", k):
                    j = k + 2
                    continue
                i = k + 1
                break
            continue
        if ch == '"':
            k = text.find('"', i + 1)
            if k < 0:
                errors.append(f"{src}: незакрытый идентификатор в {where}")
                return errors, depth
            i = k + 1
            continue
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
            if depth < 0:
                errors.append(f"{src}: лишняя ')' в {where}")
                return errors, depth
        i += 1
    return errors, depth


def split_segments(text):
    """Yield ('code'|'body', chunk) pairs, splitting on paired dollar tags."""
    segments, pos, open_tag = [], 0, None
    for m in TAG.finditer(text):
        tag = m.group(0)
        if open_tag is None:
            segments.append(("code", text[pos:m.start()]))
            open_tag, pos = tag, m.end()
        elif tag == open_tag:
            segments.append(("body", text[pos:m.start()]))
            open_tag, pos = None, m.end()
        # одиночный тег другого вида внутри тела игнорируется: это часть текста функции
    segments.append(("code" if open_tag is None else "body", text[pos:]))
    return segments, open_tag


def check(path):
    text = path.read_text(encoding="utf-8")
    errors = []
    segments, leftover = split_segments(text)
    if leftover:
        errors.append(f"{path.name}: непарная dollar-кавычка {leftover}")
    for kind, chunk in segments:
        e, depth = scan(chunk, path.name, "теле функции" if kind == "body" else "коде")
        errors += e
        if depth != 0:
            errors.append(f"{path.name}: скобки не сбалансированы ({kind}, depth={depth})")
    beg = len(re.findall(r"(?m)^BEGIN;", text))
    com = len(re.findall(r"(?m)^COMMIT;", text))
    if beg != com:
        errors.append(f"{path.name}: BEGIN={beg}, COMMIT={com}")
    return errors


def main():
    files = sorted(DIR.glob("*.sql"))
    total = 0
    for path in files:
        errors = check(path)
        if errors:
            total += len(errors)
            print(f"FAIL {path.name}")
            for e in errors:
                print("   ", e)
        else:
            print(f"ok   {path.name}")
    print(f"\nфайлов: {len(files)}, проблем: {total}")
    return 1 if total else 0


if __name__ == "__main__":
    sys.exit(main())
