@echo off
rem Start the bundled demo database (port 55432).
rem It is a separate instance and does NOT touch your 5432 service.
setlocal
cd /d "%~dp0"

if "%PG_BIN%"=="" set PG_BIN=C:\Program Files\PostgreSQL\17\bin

"%PG_BIN%\pg_ctl.exe" -D "%~dp0pgdata" -o "-p 55432 -c listen_addresses=127.0.0.1" -l "%~dp0pg.log" start
if errorlevel 1 (
  echo [x] start failed, check pg.log
  exit /b 1
)
echo [ok] demo database running on 127.0.0.1:55432
echo      first time: run.bat --init
endlocal
