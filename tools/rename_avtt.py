# One-off: rename RallyPulse -> AVTT in app strings (user 2026-12-08).
import io, re, sys

path = r"H:\vscode\alleverte\app\src\main\res\values\strings.xml"
s = io.open(path, encoding="utf-8").read()

# App name first
s = s.replace('<string name="app_name">RallyPulse</string>', '<string name="app_name">AVTT</string>')
# Everything else: plain replace, with the French elision fix "de RallyPulse" stays fine.
s = s.replace("RallyPulse", "AVTT")
# Fix elision: "d’AVTT" reads better than "de AVTT" in the two places that had it.
s = s.replace("au démarrage de AVTT", "au démarrage d’AVTT")

io.open(path, "w", encoding="utf-8", newline="\n").write(s)
n = len(re.findall("AVTT", s))
print("AVTT occurrences:", n)
print("RallyPulse left:", s.count("RallyPulse"))
