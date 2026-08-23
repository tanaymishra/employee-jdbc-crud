@echo off
REM ---------------------------------------------------------------
REM  Builds (if needed) and launches the Employee JDBC CRUD app.
REM
REM  Usage:
REM    run.bat            interactive menu
REM    run.bat --demo     scripted CRUD walkthrough
REM    run.bat --dump     print the live schema and every row
REM    run.bat --help     all options
REM ---------------------------------------------------------------
setlocal
cd /d "%~dp0"

REM Called with an explicit path rather than a bare name: some environments set
REM NoDefaultCurrentDirectoryInExePath, and then cmd will not find "build.bat"
REM in the current directory.
call "%~dp0build.bat"
if errorlevel 1 exit /b 1

echo.
java -cp "out;lib\*" com.emp.Main %*
endlocal
