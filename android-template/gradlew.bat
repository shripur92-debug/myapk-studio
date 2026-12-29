@echo off
setlocal
set "APP_HOME=%~dp0"
set "WRAPPER_JAR=%APP_HOME%gradle\wrapper\gradle-wrapper.jar"

if exist "%WRAPPER_JAR%" (
    if defined JAVA_HOME (
        "%JAVA_HOME%\bin\java.exe" -classpath "%WRAPPER_JAR%" org.gradle.wrapper.GradleWrapperMain %*
    ) else (
        java -classpath "%WRAPPER_JAR%" org.gradle.wrapper.GradleWrapperMain %*
    )
    exit /b %ERRORLEVEL%
)

where gradle >nul 2>nul
if %ERRORLEVEL% equ 0 (
    gradle %*
    exit /b %ERRORLEVEL%
)

echo ERROR: Neither gradle-wrapper.jar nor gradle CLI was found.
echo Run via GitHub Actions (.github/workflows/build-apk.yml) or install Gradle 8.9+.
exit /b 1
