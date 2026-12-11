@echo off
rem ============================================================
rem  AVTT publish — run me from Explorer or a cmd window.
rem  1) pushes the commits (force-with-lease)
rem  2) uploads the SLIM APK to the GitHub release (v0.1.0)
rem  SLIM-ONLY (user 2026-12-10: "we wont upload the baked in one!" — the
rem  complet APK exceeds GitHub's 2 GiB asset cap; it stays LOCAL, rebuilt
rem  locally every time). Filenames carry NO "debug".
rem  Needs: git + gh logged in as suedenglehem. No tokens here.
rem  Build the APK first (from H:\vscode\alleverte):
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

echo == [2/2] upload the slim APK to release v0.1.0 (create it if missing) ==
gh release upload v0.1.0 builds\AVTT-slim.apk --clobber
if errorlevel 1 (
    echo Release v0.1.0 missing - creating it.
    gh release create v0.1.0 --target phase1-capture-and-planning --title "AVTT 0.1-phase0" --notes "AVTT - premiere release. slim = telecharge le modele (Ministral-3-3B-Reasoning) au 1er lancement." builds\AVTT-slim.apk
    if errorlevel 1 (
        echo RELEASE UPLOAD FAILED - re-run this file after the push succeeded.
        exit /b 1
    )
)

echo == DONE: https://github.com/suedenglehem/alleeverte/releases ==
exit /b 0
