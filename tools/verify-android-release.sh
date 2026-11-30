#!/usr/bin/env bash
# Read-only admission, never signs or installs. Certificate and version are independently owner-approved.
set -euo pipefail
[[ $# == 4 ]] || { echo 'Usage: verify-android-release.sh apk expected-sha256 expected-signer-sha256 previous-version-code' >&2; exit 2; }
apk=$1
expected=$2
signer=$3
previous=$4
[[ "$expected" =~ ^[a-f0-9]{64}$ && "$signer" =~ ^[a-f0-9]{64}$ && "$previous" =~ ^(0|[1-9][0-9]{0,8})$ ]] || exit 2
[[ -f "$apk" && ! -L "$apk" ]] || exit 2
: "${ANDROID_HOME:?Verified Android SDK required}"
sdk="$ANDROID_HOME/build-tools/36.0.0"
actual=$(sha256sum "$apk" | awk '{print $1}')
[[ "$actual" == "$expected" ]] || { echo 'APK digest mismatch'; exit 3; }
verify=$("$sdk/apksigner" verify --min-sdk-version 26 --verbose --print-certs "$apk")
cert=$(printf '%s\n' "$verify" | awk '/^Signer #[0-9]+ certificate SHA-256 digest: /{print $NF}')
[[ "$cert" == "$signer" ]] || { echo 'Signer mismatch'; exit 4; }
printf '%s\n' "$verify" | grep -Eq '^Verified using v(2|3) scheme .*: true$'
badging=$("$sdk/aapt" dump badging "$apk")
package=$(printf '%s\n' "$badging" | sed -n "s/^package: name='\([^']*\)'.*/\1/p")
code=$(printf '%s\n' "$badging" | sed -n "s/^package: .*versionCode='\([0-9]*\)'.*/\1/p")
[[ "$package" == com.goreecloud.notify && "$code" =~ ^[1-9][0-9]{0,8}$ && "$code" -gt "$previous" ]] || { echo 'Unexpected release package or non-increasing version'; exit 5; }
! printf '%s\n' "$badging" | grep -q '^application-debuggable' || exit 6
printf '%s\n' "$badging" | grep -qx "sdkVersion:'26'"
printf '%s\n' "$badging" | grep -qx "targetSdkVersion:'36'"
xml=$("$sdk/aapt" dump xmltree "$apk" AndroidManifest.xml)
! printf '%s\n' "$xml" | grep -q 'E: instrumentation' || exit 6
printf '%s\n' "$xml" | grep -Eq 'android:allowBackup.*=\(type 0x12\)0x0$'
printf '%s\n' "$xml" | grep -Eq 'android:usesCleartextTraffic.*=\(type 0x12\)0x0$'
! printf '%s\n' "$xml" | grep -Eq 'android:debuggable.*=\(type 0x12\)0xffffffff$' || exit 6
permissions=$("$sdk/aapt" dump permissions "$apk" | sed -n "s/^uses-permission: name='\([^']*\)'.*/\1/p" | sort)
# AndroidX may declare an app-private dynamic receiver permission; no additional OS privileges.
expected_permissions=$(printf '%s\n' android.permission.INTERNET android.permission.POST_NOTIFICATIONS android.permission.FOREGROUND_SERVICE android.permission.FOREGROUND_SERVICE_SPECIAL_USE com.goreecloud.notify.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION | sort)
[[ "$permissions" == "$expected_permissions" ]] || { echo 'Unexpected permission set'; exit 7; }
echo "PASS release APK identity, signature, version, manifest and permission admission (not runtime or release approval)"
