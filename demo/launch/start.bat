@echo off
setlocal
cd /d "%~dp0"
where java >nul 2>&1
if errorlevel 1 (
  echo Please install Java 17 or 21 and add java to PATH.
  pause
  exit /b 1
)
echo FinFlow - keep this window open. Use Ctrl+C to stop.
java -Dfile.encoding=UTF-8 -cp "demo/finflow-demo.jar;demo/lib/*" vip.eladmin.demo.LocalDemo --open
pause
