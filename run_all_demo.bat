@echo off
chcp 65001 > nul
title Khoi chay Demo He thong Flashcard AI (Web + Mobile)
color 0B

echo =====================================================================
echo           KHOI CHAY DEMO HE THONG FLASHCARD AI (WEB & MOBILE)
echo =====================================================================
echo.
echo [1] Kiem tra dia chi IPv4 hien tai cua may tinh (de ket noi Mobile):
for /f "tokens=2 delims=:" %%a in ('ipconfig ^| findstr /R /C:"IPv4 Address"') do echo     -^> IPv4:%%a
echo     (Luu y: Kiem tra BASE_API_URL trong flashcardAI_Mobile\src\constants\config.js)
echo.

echo [2] Dang khoi dong may chu Spring Boot Web (Port 8080)...
start "FlashcardAI - Web Backend (Port 8080)" cmd /k "cd /d "%~dp0flashcardAI_Web" && mvn spring-boot:run"

timeout /t 4 /nobreak > nul

echo [3] Dang khoi dong Metro Bundler cho Mobile App (Expo SDK 58 - Tunnel Ngrok)...
start "FlashcardAI - Mobile App (Expo)" cmd /k "cd /d "%~dp0flashcardAI_Mobile" && npx expo start --tunnel ngrok -c"

echo.
echo =====================================================================
echo  HOAN TAT! Hai cua so Server Web va Mobile da duoc mo.
echo  - Trinh duyet Web: http://localhost:8080
echo  - Dien thoai Android/iOS: Mo app Expo Go va quet ma QR tren cua so Mobile.
echo =====================================================================
pause