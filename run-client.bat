@echo off
cd /d "%~dp0"
chcp 65001 >nul
if exist "%USERPROFILE%\.jdks\temurin-17\bin\java.exe" (
    set "JAVA_HOME=%USERPROFILE%\.jdks\temurin-17"
    set "PATH=%JAVA_HOME%\bin;%PATH%"
)
echo [ChemLab] 使用 JAVA_HOME=%JAVA_HOME% 启动 Minecraft 1.20.1 Forge 客户端...
call gradlew.bat runClient
pause
