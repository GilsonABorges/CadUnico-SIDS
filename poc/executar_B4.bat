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
echo === Executando so os cenarios B4 (cerca de 3 minutos) ===
java -Xmx2g -cp out poc.Main desempenho --cenarios B4 --duracao 30 --familias 441000 --alteracoes 50 --repeticao 0.3
echo.
echo Fim. Resultado em resultados\desempenho_B4.csv
pause
