@REM ----------------------------------------------------------------------------
@REM Licensed to the Apache Software Foundation (ASF) under one
@REM or more contributor license agreements.  See the NOTICE file
@REM distributed with this work for additional information
@REM regarding copyright ownership.  The ASF licenses this file
@REM to you under the Apache License, Version 2.0 (the
@REM "License"); you may not use this file except in compliance
@REM with the License.  You may obtain a copy of the License at
@REM
@REM    https://www.apache.org/licenses/LICENSE-2.0
@REM
@REM Unless required by applicable law or agreed to in writing,
@REM software distributed under the License is distributed on an
@REM "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
@REM KIND, either express or implied.  See the License for the
@REM specific language governing permissions and limitations
@REM under the License.
@REM ----------------------------------------------------------------------------
@echo off
setlocal EnableDelayedExpansion

set "BASE_DIR=%~dp0"
if "%BASE_DIR:~-1%"=="\" set "BASE_DIR=%BASE_DIR:~0,-1%"
set "WRAPPER_PROPS=%BASE_DIR%\.mvn\wrapper\maven-wrapper.properties"

if not exist "%WRAPPER_PROPS%" (
  echo Error: Cannot find "%WRAPPER_PROPS%" 1>&2
  exit /b 1
)

set "DISTRIBUTION_URL="
for /f "usebackq tokens=1,* delims==" %%A in ("%WRAPPER_PROPS%") do (
  if "%%A"=="distributionUrl" set "DISTRIBUTION_URL=%%B"
)

if not defined DISTRIBUTION_URL (
  echo Error: distributionUrl not set in "%WRAPPER_PROPS%" 1>&2
  exit /b 1
)

set "DISTRIBUTION_URL=%DISTRIBUTION_URL:\:=:%"
for %%F in ("%DISTRIBUTION_URL%") do set "DIST_FILENAME=%%~nxF"
set "DIST_BASENAME=%DIST_FILENAME:-bin.zip=%"
set "DIST_BASENAME=%DIST_BASENAME:.zip=%"

if defined MAVEN_USER_HOME (
  set "M2_WRAPPER_HOME=%MAVEN_USER_HOME%\wrapper\dists\%DIST_BASENAME%"
) else (
  set "M2_WRAPPER_HOME=%USERPROFILE%\.m2\wrapper\dists\%DIST_BASENAME%"
)

set "MVN_CMD=%M2_WRAPPER_HOME%\%DIST_BASENAME%\bin\mvn.cmd"

if not exist "%MVN_CMD%" (
  powershell -NoProfile -ExecutionPolicy Bypass -Command ^
    "$ErrorActionPreference = 'Stop';" ^
    "$url = '%DISTRIBUTION_URL%';" ^
    "$destRoot = '%M2_WRAPPER_HOME%';" ^
    "$tmpDir = Join-Path $destRoot ('tmp-' + [guid]::NewGuid().ToString('N'));" ^
    "New-Item -ItemType Directory -Force -Path $tmpDir | Out-Null;" ^
    "$zipPath = Join-Path $tmpDir '%DIST_FILENAME%';" ^
    "[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12;" ^
    "Invoke-WebRequest -Uri $url -OutFile $zipPath -UseBasicParsing;" ^
    "Expand-Archive -Path $zipPath -DestinationPath $tmpDir -Force;" ^
    "Remove-Item -Force $zipPath;" ^
    "$targetDir = Join-Path $destRoot '%DIST_BASENAME%';" ^
    "if (Test-Path $targetDir) { Remove-Item -Recurse -Force $targetDir };" ^
    "Move-Item -Path (Join-Path $tmpDir '%DIST_BASENAME%') -Destination $targetDir;" ^
    "Remove-Item -Recurse -Force $tmpDir;"
  if errorlevel 1 exit /b 1
)

set "MAVEN_PROJECTBASEDIR=%BASE_DIR%"
call "%MVN_CMD%" %*
exit /b %ERRORLEVEL%
