# Creates a Gradle project shaped like a Unity 6 Android export, from the
# templates in <Unity>\Editor\Data\PlaybackEngines\AndroidPlayer\Tools\GradleTemplates.
# Building it fills the Gradle cache with everything a Unity Android build downloads.
param(
    [Parameter(Mandatory)] [string] $Templates,  # ...\AndroidPlayer\Tools\GradleTemplates
    [Parameter(Mandatory)] [string] $Out,        # project folder to create
    [Parameter(Mandatory)] [string] $SdkDir,
    [Parameter(Mandatory)] [string] $NdkDir,
    [string] $NdkVersion = '27.2.12479018',
    [string] $Api = '36',
    [string] $BuildTools = '36.0.0',
    [string[]] $Deps = @(),                      # unityLibrary dependencies (group:name:version)
    [string[]] $Extras = @()                     # more coordinates for the fetchExtras task
)
$ErrorActionPreference = 'Stop'
$fwd = { param($p) $p.Replace('\', '/') }

$values = @{
    NAMESPACE            = 'com.example.unityoffline'
    APPLICATIONID        = 'com.example.unityoffline'
    NDKPATH              = (& $fwd $NdkDir)
    NDKVERSION           = $NdkVersion
    APIVERSION           = $Api
    TARGETSDK            = $Api
    LIBSDKTARGET         = $Api
    MINSDK               = '25'
    BUILDTOOLS           = $BuildTools
    ABIFILTERS           = "'arm64-v8a', 'armeabi-v7a', 'x86_64'"
    DEBUGSYMBOLLEVEL     = "'symbol_table'"
    VERSIONCODE          = '1'
    VERSIONNAME          = '1.0'
    BUILTIN_NOCOMPRESS   = "['.unity3d', '.ress', '.resource', '.obb', '.bundle', '.unityexp']"
    MINIFY_DEBUG         = 'false'
    MINIFY_RELEASE       = 'true'
    JVM_HEAP_SIZE        = '4096'
    STREAMING_ASSETS     = ''
    ADDITIONAL_PROPERTIES = "android.useAndroidX=true`nunity.androidSdkPath=$(& $fwd $SdkDir)`nunity.androidNdkPath=$(& $fwd $NdkDir)`nunity.androidNdkVersion=$NdkVersion"
    DEPS                 = ($Deps | ForEach-Object { "    implementation '$_'`n" }) -join ''
}

function Expand-Template([string] $src, [string] $dst) {
    $text = Get-Content $src -Raw
    foreach ($k in $values.Keys) { $text = $text.Replace("**$k**", $values[$k]) }
    $text = [regex]::Replace($text, '\*\*[A-Z_]+\*\*', '')   # unused placeholders
    New-Item -ItemType Directory -Force (Split-Path $dst) | Out-Null
    Set-Content $dst $text -Encoding utf8
}

if (Test-Path $Out) { Remove-Item $Out -Recurse -Force }
Expand-Template "$Templates\settingsTemplate.gradle"     "$Out\settings.gradle"
Expand-Template "$Templates\baseProjectTemplate.gradle"  "$Out\build.gradle"
Expand-Template "$Templates\gradleTemplate.properties"   "$Out\gradle.properties"
Expand-Template "$Templates\launcherTemplate.gradle"     "$Out\launcher\build.gradle"
Expand-Template "$Templates\launcher\setupSymbols.gradle" "$Out\launcher\setupSymbols.gradle"
Expand-Template "$Templates\mainTemplate.gradle"         "$Out\unityLibrary\build.gradle"
Expand-Template "$Templates\shared\common.gradle"        "$Out\shared\common.gradle"
Expand-Template "$Templates\shared\keepUnitySymbols.gradle" "$Out\shared\keepUnitySymbols.gradle"

Set-Content "$Out\extras.txt" ($Extras -join "`n") -Encoding utf8
# Only sdk.dir: the NDK comes from ndkPath in the templates, as in Unity's exports.
Set-Content "$Out\local.properties" "sdk.dir=$((& $fwd $SdkDir))" -Encoding utf8

# unityLibrary: manifest, one Java class, proguard file.
New-Item -ItemType Directory -Force "$Out\unityLibrary\libs", "$Out\unityLibrary\src\main\java\com\unity3d\player" | Out-Null
Set-Content "$Out\unityLibrary\proguard-unity.txt" '-keep class com.unity3d.player.** { *; }' -Encoding utf8
Set-Content "$Out\unityLibrary\src\main\AndroidManifest.xml" @'
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
  <application>
    <activity android:name="com.unity3d.player.UnityPlayerActivity" android:exported="true">
      <intent-filter>
        <action android:name="android.intent.action.MAIN" />
        <category android:name="android.intent.category.LAUNCHER" />
      </intent-filter>
    </activity>
  </application>
</manifest>
'@ -Encoding utf8
Set-Content "$Out\unityLibrary\src\main\java\com\unity3d\player\UnityPlayerActivity.java" @'
package com.unity3d.player;
import android.app.Activity;
public class UnityPlayerActivity extends Activity {}
'@ -Encoding utf8

# GameActivity (Unity 6's default entry point) is built with CMake + prefab packages
# from games-activity / games-frame-pacing, so compile a small native library the same way.
New-Item -ItemType Directory -Force "$Out\unityLibrary\src\main\cpp" | Out-Null
Set-Content "$Out\unityLibrary\src\main\cpp\CMakeLists.txt" @'
cmake_minimum_required(VERSION 3.22.1)
project(game)
find_package(game-activity REQUIRED CONFIG)
find_package(games-frame-pacing REQUIRED CONFIG)
add_library(game SHARED game.cpp)
target_link_libraries(game android log)
'@ -Encoding utf8
Set-Content "$Out\unityLibrary\src\main\cpp\game.cpp" 'extern "C" int unity_offline_probe() { return 1; }' -Encoding utf8
Add-Content "$Out\unityLibrary\build.gradle" @'

android {
    buildFeatures { prefab true }
    defaultConfig { externalNativeBuild { cmake { arguments '-DANDROID_STL=c++_shared' } } }
    externalNativeBuild { cmake { path 'src/main/cpp/CMakeLists.txt'; version '3.22.1' } }
}

// Downloads every coordinate listed in <root>/extras.txt (one per line) in its own
// configuration, with the same attributes as releaseRuntimeClasspath.
tasks.register('fetchExtras') {
    doLast {
        def list = rootProject.file('extras.txt')
        def coords = list.exists() ? list.readLines().collect { it.trim() }.findAll { it && !it.startsWith('#') } : []
        def src = configurations.getByName('releaseRuntimeClasspath')
        def failed = []
        coords.each { c ->
            def conf = configurations.detachedConfiguration(dependencies.create(c))
            conf.attributes { a -> src.attributes.keySet().each { k -> a.attribute(k, src.attributes.getAttribute(k)) } }
            try {
                def view = conf.incoming.artifactView { lenient(true) }
                view.files.files
                view.artifacts.failures.each { failed << "${c}: ${it.message?.readLines()?.first()}" }
                conf.incoming.resolutionResult.allDependencies
                    .findAll { it instanceof org.gradle.api.artifacts.result.UnresolvedDependencyResult }
                    .each { failed << "${c}: unresolved ${it.attempted}" }
            } catch (Exception e) {
                failed << "${c}: ${e.message?.readLines()?.first()}"
            }
        }
        println "fetchExtras: ${coords.size()} requested, ${failed.size()} failed"
        failed.each { println "  FAILED ${it}" }
    }
}
'@ -Encoding utf8

# The launcher has its own manifest in src/main.
New-Item -ItemType Directory -Force "$Out\launcher\src\main" | Out-Null
Set-Content "$Out\launcher\src\main\AndroidManifest.xml" @'
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
  <application android:label="UnityOffline" />
</manifest>
'@ -Encoding utf8
Write-Output "Unity-style project written to $Out"
