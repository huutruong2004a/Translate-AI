@echo off
REM Simple launcher: runs helper.exe if present in the same folder
if exist "%~dp0\helper.exe" (
  start "helper" "%~dp0\helper.exe"
) else (
  echo helper.exe not found in %~dp0
)
