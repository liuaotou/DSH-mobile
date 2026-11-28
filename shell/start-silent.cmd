@echo off
rem GujiDSH launcher / diagnostic. ASCII only: cmd.exe mangles UTF-8 Chinese.
cd /d "%~dp0"

rem DSH host runs Electron-as-node; children inherit it and electron.exe would act as node.
set ELECTRON_RUN_AS_NODE=

echo [%date% %time%] start> "%~dp0launch.log"
"node_modules\electron\dist\electron.exe" --version>> "%~dp0launch.log" 2>&1
"node_modules\electron\dist\electron.exe" .>> "%~dp0launch.log" 2>&1
echo [%date% %time%] exited with %ERRORLEVEL%>> "%~dp0launch.log"
echo.
echo If no window appeared, send launch.log back to the assistant.
pause
