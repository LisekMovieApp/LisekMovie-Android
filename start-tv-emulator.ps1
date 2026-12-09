# Starts the Android TV emulator (AVD Lisek_TV_API36) with the SDK in C:\Android\Sdk.
# Use start-tv-emulator.ps1 -Phone for the phone AVD (Lisek_Phone_API36).
param([switch]$Phone)
$env:ANDROID_HOME = 'C:\Android\Sdk'
$env:ANDROID_SDK_ROOT = 'C:\Android\Sdk'
$avd = if ($Phone) { 'Lisek_Phone_API36' } else { 'Lisek_TV_API36' }
& 'C:\Android\Sdk\emulator\emulator.exe' -avd $avd -no-snapshot -no-boot-anim
