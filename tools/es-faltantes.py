#!/usr/bin/env python3
"""Lista los textos de la app que todavía no están en español.

Uso (desde la carpeta del repo):  python3 tools/es-faltantes.py > faltantes.txt
Mándale faltantes.txt a Claude para que los traduzca y los añada a app/src/main/assets/i18n/es.tsv.
"""
import glob, os, re, sys

root = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
tsv = os.path.join(root, "app/src/main/assets/i18n/es.tsv")
keys = set()
for l in open(tsv, encoding="utf-8").read().split("\n"):
    if "\t" in l:
        keys.add(l.split("\t", 1)[0])

lit = re.compile(r'"((?:[^"\\\n]|\\.)*)"')
skip_files = ("Brain", "Persona", "Memory.kt", "ToolCallFix", "BugReport", "PhoneBridge", "Skills.kt", "I18n")
found = {}
for f in sorted(glob.glob(os.path.join(root, "app/src/main/java/**/*.kt"), recursive=True)):
    p = f.replace("\\", "/")
    if "/runtime/" in p or "/api/" in p or any(x in p.split("/")[-1] for x in skip_files):
        continue
    for n, line in enumerate(open(f, encoding="utf-8").read().split("\n"), 1):
        if line.strip().startswith(("//", "*", "/*", "import ")):
            continue
        for m in lit.finditer(line):
            t = m.group(1).replace('\\"', '"')
            if t in keys or "$" in t or len(t) < 3 or not re.search(r"[A-Za-z]{3,}", t):
                continue
            if " " not in t and not re.match(r"^[A-Z][a-z]+$", t):
                continue
            if re.search(r"[\[\]\\=<>|^]|https?:|\.kt|\.json|\(\?", t):
                continue
            found.setdefault(t, (os.path.basename(f), n))
for t, (f, n) in found.items():
    print(f"{f}:{n}\t{t}")
print(f"# {len(found)} textos sin traducir", file=sys.stderr)
