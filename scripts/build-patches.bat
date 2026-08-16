@echo off
rem Builds the Morphe patch bundle (.mpp), refreshes patches-list.json,
rem and prints the output paths.
rem Usage: scripts\build-patches.bat
setlocal

cd /d "%~dp0.."

call gradlew.bat :patches:generatePatchesList
if errorlevel 1 (
    echo.
    echo Build failed.
    exit /b 1
)

rem The list generator writes "version": "v<version>", but the repo (and the
rem release flow's prepareCmd) commit the bare version. Normalize it to match.
powershell -NoProfile -Command "$q=[char]34; $gp=Get-Content gradle.properties | Where-Object { $_ -match '^version\s*=' } | Select-Object -First 1; $v=($gp -replace '^version\s*=\s*','').Trim(); if ($v) { $p='patches-list.json'; $t=[IO.File]::ReadAllText($p); $t=$t.Replace($q+'version'+$q+': '+$q+'v'+$v+$q,$q+'version'+$q+': '+$q+$v+$q); [IO.File]::WriteAllText($p,$t) }"

for /f "delims=" %%f in ('dir /b /s "patches\build\libs\patches-*.mpp" 2^>nul ^| findstr /v /i "javadoc sources"') do set "MPP_FILE=%%f"

if not defined MPP_FILE (
    echo.
    echo ERROR: No .mpp bundle found under patches\build\libs.
    exit /b 1
)

echo.
echo Patch bundle: %MPP_FILE%
echo Patch list:   %CD%\patches-list.json
endlocal & set "MPP_FILE=%MPP_FILE%"
