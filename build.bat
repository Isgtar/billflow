@echo off
rem BillFlow build script - needs JDK 17+, no Maven/Gradle required
setlocal
cd /d "%~dp0"

set JDBC=lib\postgresql-42.7.4.jar

if not exist out mkdir out
if not exist "%JDBC%" (
  echo [x] Missing JDBC driver: %JDBC%
  echo     download from https://jdbc.postgresql.org/download/
  exit /b 1
)

echo compiling...
javac -encoding UTF-8 -cp "%JDBC%" -d out src\billflow\Db.java src\billflow\Scenarios.java src\billflow\Main.java
if errorlevel 1 (
  echo [x] build failed
  exit /b 1
)
echo [ok] classes written to out\
endlocal
