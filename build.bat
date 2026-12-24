@echo off
if not exist bin mkdir bin
powershell -NoProfile -Command "$f = Get-ChildItem -Path src -Filter *.java -Recurse | ForEach-Object { Resolve-Path -Relative $_.FullName }; javac -encoding UTF-8 -d bin $f; exit $LASTEXITCODE"
if %ERRORLEVEL% neq 0 (
    echo Build FAILED!
    exit /b %ERRORLEVEL%
)
echo Build OK -^> bin\
