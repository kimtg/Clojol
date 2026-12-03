@echo off
setlocal
set "CLJL_HOME=%~dp0"
if "%CLJL_HOME:~-1%"=="\" set "CLJL_HOME=%CLJL_HOME:~0,-1%"
set "BUILD_DIR=%CLJL_HOME%\build"
set "CLASSES_DIR=%BUILD_DIR%\classes"
set "JAR=%BUILD_DIR%\cljl.jar"
set "AOT=%BUILD_DIR%\cljl.aot"
set "JSA=%BUILD_DIR%\cljl.jsa"

set "CMD=%~1"
if "%CMD%"=="" set "CMD=build"

if /i "%CMD%"=="clean" goto :clean
if /i "%CMD%"=="build" goto :build
if /i "%CMD%"=="rebuild" (
    call :do_clean
    goto :build
)
if /i "%CMD%"=="test" goto :test
if /i "%CMD%"=="bench" goto :bench
if /i "%CMD%"=="help" goto :help
if /i "%CMD%"=="-h" goto :help
if /i "%CMD%"=="--help" goto :help

echo Unknown target: %CMD%
goto :help_fail

:clean
call :do_clean
exit /b 0

:do_clean
if exist "%BUILD_DIR%" (
    echo [Clojol] Cleaning build directory...
    rmdir /s /q "%BUILD_DIR%"
)
goto :eof

:build
call :do_build
exit /b %ERRORLEVEL%

:do_build
echo [Clojol] Compiling Java sources...
if not exist "%CLASSES_DIR%" mkdir "%CLASSES_DIR%"
setlocal enabledelayedexpansion
(for /r "%CLJL_HOME%\src" %%f in (*.java) do @(
    set "SRC_FILE=%%f"
    echo "!SRC_FILE:\=/!"
)) > "%BUILD_DIR%\sources.txt"
endlocal
javac --release 21 -d "%CLASSES_DIR%" @"%BUILD_DIR%\sources.txt"
if errorlevel 1 exit /b 1
if exist "%CLJL_HOME%\src\resources" (
    xcopy /E /I /Y /Q "%CLJL_HOME%\src\resources\*" "%CLASSES_DIR%\" >nul
)

echo [Clojol] Packaging %JAR%...
jar --create --no-compress --file "%JAR%" --main-class cljl.Main -C "%CLASSES_DIR%" .
if errorlevel 1 exit /b 1

if exist "%AOT%" del /q "%AOT%"
if exist "%JSA%" del /q "%JSA%"
set "AOT_TRAIN=(do (+ 1 2) (defn _aot [x] (loop [i 0 s 0] (if (< i x) (recur (inc i) (+ s i)) s))) (_aot 10) (->> (range 20) (map inc) (filter even?) (reduce +)) (let [m {:a 1 :b [2 3]} s #{1 2}] (pr-str (assoc m :c (conj s 3)))) (require '[clojure.string :as _s] '[clojure.set :as _set] '[clojure.walk :as _w] '[clojure.edn :as _e] '[clojure.java.io :as _io]) (_s/upper-case (name :hi)) (_set/union #{1} #{2}) (_w/postwalk identity {:a [1 2]}) (_e/read-string (pr-str {:a 1})) (_io/as-file (name :x)))"
echo [Clojol] Generating AOT cache %AOT%...
java -XX:AOTCacheOutput="%AOT%" -jar "%JAR%" -Srepro -Sdeps "{}" -e "%AOT_TRAIN%" >nul 2>&1
if exist "%AOT%" (
    echo [Clojol] AOT cache generated.
) else (
    echo [Clojol] Generating AppCDS archive %JSA%...
    java -XX:ArchiveClassesAtExit="%JSA%" -jar "%JAR%" -Srepro -Sdeps "{}" -e "%AOT_TRAIN%" >nul 2>&1
)
echo [Clojol] Build complete.
exit /b 0

:do_build_if_needed
set "NEED_BUILD=0"
if not exist "%JAR%" (
    set "NEED_BUILD=1"
) else (
    echo F| xcopy /D /L /Y /S "%CLJL_HOME%\src\*.java" "%JAR%" 2>nul | findstr /i /e ".java" >nul && set "NEED_BUILD=1"
)
if "%NEED_BUILD%"=="1" (
    call :do_build
    exit /b %ERRORLEVEL%
)
exit /b 0

:test
call :do_build_if_needed
if errorlevel 1 exit /b 1
echo [Clojol] Running tests (strict JIT)...
set "CACHE_OPT="
if exist "%AOT%" (
    set CACHE_OPT=-XX:AOTCache="%AOT%"
) else if exist "%JSA%" (
    set CACHE_OPT=-XX:SharedArchiveFile="%JSA%"
)
java %CLJL_OPTS% -Dcljl.jit.strict=true %CACHE_OPT% -jar "%JAR%" "%CLJL_HOME%\test\core_test.clj"
if errorlevel 1 exit /b 1
java %CLJL_OPTS% -Dcljl.jit.strict=true %CACHE_OPT% -jar "%JAR%" "%CLJL_HOME%\test\cheatsheet_test.clj"
if errorlevel 1 exit /b 1
java %CLJL_OPTS% -Dcljl.jit.strict=true %CACHE_OPT% -jar "%JAR%" "%CLJL_HOME%\test\cli_test.clj"
exit /b %ERRORLEVEL%

:bench
call :do_build_if_needed
if errorlevel 1 exit /b 1
echo [Clojol] Running benchmarks...
set "CACHE_OPT="
if exist "%AOT%" (
    set CACHE_OPT=-XX:AOTCache="%AOT%"
) else if exist "%JSA%" (
    set CACHE_OPT=-XX:SharedArchiveFile="%JSA%"
)
java %CLJL_OPTS% %CACHE_OPT% -jar "%JAR%" "%CLJL_HOME%\test\bench.clj"
exit /b %ERRORLEVEL%

:help
echo Usage: make.bat [target]
echo.
echo Targets:
echo   build    Compile Java sources, package build\cljl.jar, generate AppCDS archive (default)
echo   rebuild  Clean and build from scratch
echo   clean    Remove build\ directory
echo   test     Build and run test\core_test.clj
echo   bench    Build and run test\bench.clj
echo   help     Show this help message
exit /b 0

:help_fail
call :help
exit /b 1
