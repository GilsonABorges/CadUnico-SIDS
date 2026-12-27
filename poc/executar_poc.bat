@echo off
chcp 65001 >nul
cd /d "%~dp0"
echo === Compilando a POC ===
if exist out rmdir /s /q out
javac -encoding UTF-8 -d out src\poc\*.java
if errorlevel 1 (
  echo Erro na compilacao. Confira se o JDK 21 esta instalado: javac -version
  pause
  exit /b 1
)
echo === Executando os experimentos A e B (cerca de 10 minutos) ===
java -Xmx2g -cp out poc.Main tudo --rodadas 30 --duracao 30 --familias 441000 --alteracoes 50 --repeticao 0.3
echo.
echo Fim. Os resultados estao na pasta "resultados".
pause
