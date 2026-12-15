#!/bin/sh
# ----------------------------------------------------------------------------
# Licensed to the Apache Software Foundation (ASF) under one
# or more contributor license agreements.  See the NOTICE file
# distributed with this work for additional information
# regarding copyright ownership.  The ASF licenses this file
# to you under the Apache License, Version 2.0 (the
# "License"); you may not use this file except in compliance
# with the License.  You may obtain a copy of the License at
#
#    https://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing,
# software distributed under the License is distributed on an
# "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
# KIND, either express or implied.  See the License for the
# specific language governing permissions and limitations
# under the License.
# ----------------------------------------------------------------------------

set -euf

basedir=$(CDPATH='' cd -- "$(dirname -- "$0")" && pwd -P)
wrapper_props="$basedir/.mvn/wrapper/maven-wrapper.properties"

if [ ! -r "$wrapper_props" ]; then
  echo "Error: Cannot read $wrapper_props" >&2
  exit 1
fi

distributionUrl=""
while IFS='=' read -r key value || [ -n "$key" ]; do
  case "$key" in
    '#'*|'') continue ;;
    distributionUrl)
      distributionUrl=$(printf '%s' "$value" | tr -d '\r' | sed 's/\\:/:/g')
      ;;
  esac
done < "$wrapper_props"

if [ -z "$distributionUrl" ]; then
  echo "Error: distributionUrl is not defined in $wrapper_props" >&2
  exit 1
fi

dist_filename=${distributionUrl##*/}
dist_basename=${dist_filename%-bin.zip}
dist_basename=${dist_basename%.zip}

maven_user_home="${MAVEN_USER_HOME:-$HOME/.m2}"
install_root="$maven_user_home/wrapper/dists/$dist_basename"
mvn_bin="$install_root/$dist_basename/bin/mvn"

if [ ! -x "$mvn_bin" ]; then
  mkdir -p "$install_root"
  tmp_dir="$install_root/.tmp.$$"
  mkdir -p "$tmp_dir"
  zip_file="$tmp_dir/$dist_filename"

  if command -v curl >/dev/null 2>&1; then
    curl -fsSL -o "$zip_file" "$distributionUrl"
  elif command -v wget >/dev/null 2>&1; then
    wget -q -O "$zip_file" "$distributionUrl"
  else
    rm -rf "$tmp_dir"
    echo "Error: Neither curl nor wget found to download Maven distribution" >&2
    exit 1
  fi

  if command -v unzip >/dev/null 2>&1; then
    unzip -q -d "$tmp_dir" "$zip_file"
  elif [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/jar" ]; then
    (cd "$tmp_dir" && "$JAVA_HOME/bin/jar" xf "$zip_file")
  else
    (cd "$tmp_dir" && jar xf "$zip_file")
  fi

  rm -f "$zip_file"
  rm -rf "$install_root/$dist_basename"
  mv "$tmp_dir/$dist_basename" "$install_root/$dist_basename"
  rm -rf "$tmp_dir"
  chmod +x "$mvn_bin"
fi

export MAVEN_PROJECTBASEDIR="${MAVEN_BASEDIR:-$basedir}"
exec "$mvn_bin" "$@"
