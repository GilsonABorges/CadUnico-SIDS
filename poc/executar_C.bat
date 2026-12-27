@echo off
chcp 65001 >nul
cd /d "%~dp0"
echo === Compilando a POC ===
if exist out rmdir /s /q out
javac -encoding UTF-8 -d out src\poc\*.java
if errorlevel 1 (
  echo Erro na compilacao.
  pause
  exit /b 1
)
echo === Executando o Experimento C (cerca de 2 minutos) ===
java -Xmx3g -cp out poc.Main reconciliacao --rodadas 30
echo.
echo Fim. Resultado em resultados\reconciliacao.csv
pause
