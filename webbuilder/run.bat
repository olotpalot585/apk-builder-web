@echo off
rem APK Builder Web — চালানোর স্ক্রিপ্ট (JDK 17+ লাগবে)
cd /d %~dp0

where java >nul 2>nul
if errorlevel 1 (
    rem Android Studio-র bundled JDK খোঁজা
    if exist "C:\Program Files\Android\Android Studio\jbr\bin\java.exe" (
        set "JAVA_HOME=C:\Program Files\Android\Android Studio\jbr"
        set "PATH=%PATH%;%JAVA_HOME%\bin"
    ) else (
        echo [❌] Java পাওয়া যায়নি! JDK 17 বা তার নতুন ভার্সন install করুন।
        echo       https://adoptium.net থেকে নামান, বা Android Studio থাকলে সেটার JDK কাজ করবে।
        pause
        exit /b 1
    )
)

if not exist classes mkdir classes
dir /s /b src\com\apkbuilder\web\*.java > sources.txt
echo [⏳] Compile হচ্ছে...
javac -encoding UTF-8 -d classes @sources.txt
if errorlevel 1 (
    echo [❌] Compile ব্যর্থ — উপরের error দেখুন।
    del sources.txt
    pause
    exit /b 1
)
del sources.txt

echo [🚀] Server চালু হচ্ছে...
java -Dfile.encoding=UTF-8 -cp classes com.apkbuilder.web.Main
pause
