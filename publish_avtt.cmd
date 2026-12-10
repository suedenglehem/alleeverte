@echo off
rem ============================================================
rem  AVTT publish — run me from Explorer or a cmd window.
rem  1) pushes the re-authored commits (force-with-lease)
rem  2) uploads BOTH APKs to a GitHub release
rem  Filenames carry NO "debug" (user 2026-12-10: release uploads must be
rem  AVTT-slim.apk / AVTT-complet.apk).
rem  Needs: git + gh logged in as suedenglehem. No tokens here.
rem  Build the APKs first (from H:\vscode\alleverte):
rem    AVTT-complet: set AVTT_BAKED_MODEL=1 && gradlew.bat assembleDebug
rem                  -> copy app\build\outputs\apk\debug\app-debug.apk builds\AVTT-complet.apk
rem    AVTT-slim:    (no AVTT_BAKED_MODEL) gradlew.bat assembleDebug
rem                  -> copy app\build\outputs\apk\debug\app-debug.apk builds\AVTT-slim.apk
rem ============================================================
cd /d %~dp0

echo == [1/2] push (force-with-lease: history re-authored) ==
git push --force-with-lease origin phase1-capture-and-planning
if errorlevel 1 (
    echo PUSH FAILED - fix it, then re-run this file.
    exit /b 1
)

echo == [2/2] upload both APKs to GitHub release (2,4 Go: patience) ==
gh release create v0.1.0 --target phase1-capture-and-planning --title "AVTT 0.1-phase0" --notes "AVTT - premiere release. slim (61 Mo) = telecharge le modele (Ministral-3-3B-Reasoning) au 1er lancement; complet (2,4 Go) = modele Ministral-3-3B-Reasoning integre a l'APK, installe tout seul au premier lancement." builds\AVTT-slim.apk builds\AVTT-complet.apk
if errorlevel 1 (
    echo RELEASE UPLOAD FAILED - re-run this file after the push succeeded.
    exit /b 1
)

echo == DONE: https://github.com/suedenglehem/alleeverte/releases ==
exit /b 0
