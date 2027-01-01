$ErrorActionPreference='Stop'
$root=(Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$out=Join-Path $root 'target/desktop'
if($env:SKIP_BUILD -ne '1'){
  & mvn -f (Join-Path $root 'pom.xml') package
  if($LASTEXITCODE -ne 0){exit $LASTEXITCODE}
}
$jar=Join-Path $root 'target/FrameEditor.jar'
if(!(Test-Path -LiteralPath $jar -PathType Leaf)){throw 'Build FrameEditor.jar first'}
New-Item -ItemType Directory -Path $out -Force|Out-Null
$stage=Join-Path $env:TEMP ('frame-desktop-'+[guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path "$stage/input","$stage/image" -Force|Out-Null
try{
  Copy-Item -LiteralPath $jar -Destination "$stage/input/FrameEditor.jar"
  $jdk=if($env:JAVA_HOME){$env:JAVA_HOME}else{Split-Path (Split-Path (Get-Command java.exe).Source)}
  $jpackage=Join-Path $jdk 'bin/jpackage.exe'
  if(!(Test-Path -LiteralPath $jpackage)){throw 'Use a full JDK with jpackage'}
  $packArgs=@('--type','app-image','--name','FrameEditor','--vendor','FrameDev','--app-version','1.0.0',
    '--input',"$stage/input",'--main-jar','FrameEditor.jar','--main-class','ch.framedev.FrameLauncher','--dest',"$stage/image",
    '--java-options','--enable-native-access=ALL-UNNAMED')
  if($env:FRAME_PACKAGE_RUNTIME){
    $runtime=(Resolve-Path -LiteralPath $env:FRAME_PACKAGE_RUNTIME).Path
    if(!(Test-Path -LiteralPath "$runtime/bin/java.exe") -or !(Test-Path -LiteralPath "$runtime/bin/javac.exe")){throw 'Runtime must include Java and javac'}
    $packArgs+=@('--runtime-image',$runtime)
  }else{
    $modules='java.se,jdk.unsupported,jdk.jdi,jdk.compiler,jdk.zipfs,jdk.crypto.ec,jdk.charsets,jdk.localedata,jdk.jartool,jdk.management,jdk.jdeps,jdk.httpserver,jdk.xml.dom,jdk.unsupported.desktop'
    if(Test-Path -LiteralPath (Join-Path $jdk 'jmods/jdk.jsobject.jmod')){$modules+=',jdk.jsobject'}
    $packArgs+=@('--add-modules',$modules,
       '--jlink-options','--strip-debug --no-man-pages --no-header-files')
  }
  & $jpackage @packArgs
  if($LASTEXITCODE -ne 0){throw 'jpackage failed'}
  $image=Join-Path $stage 'image/FrameEditor'
  if(!(Test-Path -LiteralPath "$image/FrameEditor.exe") -or !(Test-Path -LiteralPath "$image/runtime/bin/java.exe")){throw 'Incomplete portable EXE'}
  Copy-Item -LiteralPath (Join-Path $root 'THIRD-PARTY-NOTICES.txt') -Destination $image
  Copy-Item -LiteralPath (Join-Path $root 'LICENSE.txt') -Destination $image
  $memoryHome=Join-Path $stage 'memory-test-home'
  $memoryConfig=Join-Path $memoryHome '.framedev/editor'
  New-Item -ItemType Directory -Path $memoryConfig -Force|Out-Null
  Set-Content -LiteralPath (Join-Path $memoryConfig 'max-heap-mib.txt') -Encoding ascii -Value '512'
  & "$image/runtime/bin/java.exe" '-Djava.awt.headless=true' -jar "$image/app/FrameEditor.jar" --self-test
  if($LASTEXITCODE -ne 0){throw 'Packaged Java self-test failed'}
  $memoryOutput=& "$image/runtime/bin/java.exe" '-Djava.awt.headless=true' "-Duser.home=$memoryHome" -jar "$image/app/FrameEditor.jar" --memory-info
  if($LASTEXITCODE -ne 0 -or ($memoryOutput -join ' ') -notlike '*heap maximum MiB: 512; managed=true*'){throw "Packaged memory self-test failed: $memoryOutput"}
  Write-Host $memoryOutput
  $overrideOutput=& "$image/runtime/bin/java.exe" '-Djava.awt.headless=true' "-Duser.home=$memoryHome" '-Xmx384m' -jar "$image/app/FrameEditor.jar" --memory-info
  if($LASTEXITCODE -ne 0 -or ($overrideOutput -join ' ') -notlike '*heap maximum MiB: 384; managed=false*'){throw "Packaged manual heap self-test failed: $overrideOutput"}
  Write-Host $overrideOutput
  $arch=if($env:PROCESSOR_ARCHITECTURE -eq 'ARM64'){'arm64'}else{'x64'}
  $zip=Join-Path $out "FrameEditor-Windows-$arch.zip"
  $pending="$zip.partial.zip"
  Compress-Archive -LiteralPath $image -DestinationPath $pending -Force
  Move-Item -LiteralPath $pending -Destination $zip -Force
  Write-Host "Portable Windows bundle: $zip"
}finally{
  $resolved=(Resolve-Path -LiteralPath $stage -ErrorAction SilentlyContinue)
  $temp=[IO.Path]::GetFullPath($env:TEMP).TrimEnd([IO.Path]::DirectorySeparatorChar)+[IO.Path]::DirectorySeparatorChar
  if($resolved -and $resolved.Path.StartsWith($temp,[StringComparison]::OrdinalIgnoreCase) -and (Split-Path $resolved.Path -Leaf).StartsWith('frame-desktop-')){
    Remove-Item -LiteralPath $resolved.Path -Force -Recurse
  }
}
