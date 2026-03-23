$ErrorActionPreference = "Stop"

$workDir = "c:\Users\Admin\Desktop\wifi-con\build_tools"
$jdkUrl = "https://download.java.net/java/GA/jdk17.0.2/dfd4a8d0985749f896bed50d7138ee7f/8/GPL/openjdk-17.0.2_windows-x64_bin.zip"
$cmdlineUrl = "https://dl.google.com/android/repository/commandlinetools-win-10406996_latest.zip"

New-Item -ItemType Directory -Force -Path $workDir | Out-Null

# 1. Setup Java
Write-Host "Downloading JDK 17..."
$jdkZip = "$workDir\jdk.zip"
if (-not (Test-Path "$workDir\jdk-17.0.2")) {
    Invoke-WebRequest -Uri $jdkUrl -OutFile $jdkZip
    Write-Host "Extracting JDK..."
    Expand-Archive -Path $jdkZip -DestinationPath $workDir -Force
    Remove-Item $jdkZip
}
$env:JAVA_HOME = "$workDir\jdk-17.0.2"
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
Write-Host "Java Setup Complete: $($env:JAVA_HOME)"

# 2. Setup Android SDK
Write-Host "Downloading Android Command Line Tools..."
$sdkDir = "$workDir\android-sdk"
$cmdlineDir = "$sdkDir\cmdline-tools"
$latestDir = "$cmdlineDir\latest"
New-Item -ItemType Directory -Force -Path $latestDir | Out-Null

$cmdlineZip = "$workDir\cmdline.zip"
if (-not (Test-Path "$latestDir\bin")) {
    Invoke-WebRequest -Uri $cmdlineUrl -OutFile $cmdlineZip
    Write-Host "Extracting Command Line Tools..."
    # Extract to temp then move to correct structure: cmdline-tools/latest/bin
    Expand-Archive -Path $cmdlineZip -DestinationPath "$workDir\temp_cmd" -Force
    Move-Item -Path "$workDir\temp_cmd\cmdline-tools\*" -Destination "$latestDir"
    Remove-Item -Recurse "$workDir\temp_cmd"
    Remove-Item $cmdlineZip
}

$env:ANDROID_HOME = $sdkDir
$env:PATH = "$latestDir\bin;$env:PATH"

# 3. Install SDK Packages
Write-Host "Installing SDK Components (accepting licenses)..."
$sdkmanager = "$latestDir\bin\sdkmanager.bat"
echo y | & $sdkmanager "platform-tools" "platforms;android-34" "build-tools;34.0.0"

# 4. Create local.properties
$localProps = "sdk.dir=$($sdkDir.Replace('\', '\\'))"
Set-Content -Path "c:\Users\Admin\Desktop\wifi-con\android\local.properties" -Value $localProps

Write-Host "Environment Ready. Starting Build..."

# 5. Build
Set-Location "c:\Users\Admin\Desktop\wifi-con\android"
.\gradlew.bat assembleDebug
