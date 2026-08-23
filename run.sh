#!/usr/bin/env bash
# ---------------------------------------------------------------
#  Builds and launches the Employee JDBC CRUD app on Linux or macOS.
#
#  Usage:
#    ./run.sh            interactive menu
#    ./run.sh --demo     scripted CRUD walkthrough
#    ./run.sh --dump     print the live schema and every row
#    ./run.sh --test     compile and run the test suite instead
# ---------------------------------------------------------------
set -euo pipefail

cd "$(dirname "$0")"

if ! command -v javac >/dev/null 2>&1; then
    echo "[ERROR] javac was not found on your PATH."
    echo "        Install a JDK 8 or newer and re-open this terminal."
    exit 1
fi

if [ ! -f "lib/sqlite-jdbc-3.46.1.3.jar" ]; then
    echo "[ERROR] lib/sqlite-jdbc-3.46.1.3.jar is missing."
    echo "        Download it from"
    echo "        https://repo1.maven.org/maven2/org/xerial/sqlite-jdbc/3.46.1.3/sqlite-jdbc-3.46.1.3.jar"
    exit 1
fi

CP="lib/*"

if [ "${1:-}" = "--test" ]; then
    mkdir -p out-test
    find src test -name '*.java' > out-test/sources.txt
    echo "Compiling tests..."
    javac -encoding UTF-8 -cp "$CP" -d out-test @out-test/sources.txt
    exec java -cp "out-test:$CP" com.emp.AppTests
fi

mkdir -p out
find src -name '*.java' > out/sources.txt
echo "Compiling sources..."
javac -encoding UTF-8 -cp "$CP" -d out @out/sources.txt
echo "[OK] Classes written to out/"
echo

exec java -cp "out:$CP" com.emp.Main "$@"
