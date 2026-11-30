@echo off
rem BillFlow launcher
rem   run.bat           menu
rem   run.bat --demo    run the four scenarios
rem   run.bat --init    rebuild schema + load demo data
rem Connection settings live in db.properties
setlocal
cd /d "%~dp0"
chcp 65001 >nul
set JAVA_TOOL_OPTIONS=-Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8
java -cp "out;lib\postgresql-42.7.4.jar" billflow.Main %*
endlocal
