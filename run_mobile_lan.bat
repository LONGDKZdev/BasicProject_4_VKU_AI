@echo off
chcp 65001 > nul
title FlashcardAI - Mobile App (Wi-Fi LAN)
color 0A

cd /d "%~dp0flashcardAI_Mobile"
echo Dang khoi dong Expo Metro Bundler (Che do Wi-Fi LAN)...
npx expo start -c
pause