@echo off
rem ============================================================
rem  AVTT publish — run me from Explorer or a cmd window.
rem  1) pushes the re-authored commits (force-with-lease)
rem  2) uploads BOTH APKs to a GitHub release
rem  Needs: git + gh logged in as suedenglehem. No tokens here.
rem ============================================================
cd /d %~dp0

echo == [1/2] push (force-with-lease: history re-authored) ==
git push --force-with-lease origin phase1-capture-and-planning
if errorlevel 1 (
    echo PUSH FAILED - fix it, then re-run this file.
    exit /b 1
)

echo == [2/2] upload both APKs to GitHub release (1.82 Go: patience) ==
gh release create avtt-c53ccff --target phase1-capture-and-planning --title "AVTT 0.1-phase0" --notes "AVTT - beta quasi terminee. slim (61 Mo) = telecharge le modele au 1er lancement; complet (1,82 Go) = modele Qwen3 integre." builds\AVTT-slim-debug.apk builds\AVTT-complet-debug.apk
if errorlevel 1 (
    echo RELEASE UPLOAD FAILED - re-run this file after the push succeeded.
    exit /b 1
)

echo == DONE: https://github.com/suedenglehem/alleeverte/releases ==
exit /b 0
