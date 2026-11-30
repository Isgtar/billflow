@echo off
rem Stop the bundled demo database (port 55432)
setlocal
cd /d "%~dp0"
if "%PG_BIN%"=="" set PG_BIN=C:\Program Files\PostgreSQL\17\bin
"%PG_BIN%\pg_ctl.exe" -D "%~dp0pgdata" stop
endlocal
