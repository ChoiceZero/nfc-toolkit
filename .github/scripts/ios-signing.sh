#!/usr/bin/env bash
# Prepares iOS code signing on a macOS CI runner and writes an xcconfig for xcodebuild.
#
# With IOS_CERTIFICATE_P12_BASE64, IOS_CERTIFICATE_PASSWORD and IOS_PROVISIONING_PROFILE_BASE64 set,
# the certificate goes into a temporary keychain and the profile is installed. Team, bundle ID and
# distribution type are read from the profile, so nothing else needs configuring.
# Without them, an unsigned build config is written instead.
#
# Writes to $GITHUB_OUTPUT: signed, method, xcconfig, keychain
set -euo pipefail

out="${RUNNER_TEMP:?}/signing.xcconfig"

if [[ -z "${IOS_CERTIFICATE_P12_BASE64:-}" || -z "${IOS_PROVISIONING_PROFILE_BASE64:-}" ]]; then
  printf 'CODE_SIGNING_ALLOWED = NO\nCODE_SIGNING_REQUIRED = NO\nCODE_SIGN_IDENTITY =\n' > "$out"
  echo "::warning::iOS signing secrets are not set: the IPA is unsigned and must be re-signed before installing."
  { echo "signed=false"; echo "method=unsigned"; echo "xcconfig=$out"; } >> "$GITHUB_OUTPUT"
  exit 0
fi

# --- certificate -> temporary keychain -----------------------------------------------------------
keychain="$RUNNER_TEMP/signing.keychain-db"
keychain_password="$(uuidgen)"
security create-keychain -p "$keychain_password" "$keychain"
security set-keychain-settings -lut 21600 "$keychain"
security unlock-keychain -p "$keychain_password" "$keychain"

base64 --decode <<<"$IOS_CERTIFICATE_P12_BASE64" > "$RUNNER_TEMP/certificate.p12"
security import "$RUNNER_TEMP/certificate.p12" -k "$keychain" -P "${IOS_CERTIFICATE_PASSWORD:-}" \
  -f pkcs12 -A -T /usr/bin/codesign -T /usr/bin/security
security set-key-partition-list -S apple-tool:,apple:,codesign: -s -k "$keychain_password" "$keychain" > /dev/null
# shellcheck disable=SC2046 # keychain paths are split on purpose
security list-keychains -d user -s "$keychain" $(security list-keychains -d user | tr -d '"')

identity="$(security find-identity -v -p codesigning "$keychain" | awk '$2 ~ /^[0-9A-F]{40}$/ { print $2; exit }')"
if [[ -z "$identity" ]]; then
  echo "::error::IOS_CERTIFICATE_P12_BASE64 contains no valid code signing identity (certificate + private key)."
  exit 1
fi

# --- provisioning profile ------------------------------------------------------------------------
profile="$RUNNER_TEMP/profile.mobileprovision"
plist="$RUNNER_TEMP/profile.plist"
base64 --decode <<<"$IOS_PROVISIONING_PROFILE_BASE64" > "$profile"
security cms -D -i "$profile" > "$plist"
field() { /usr/libexec/PlistBuddy -c "Print :$1" "$plist" 2>/dev/null; }

uuid="$(field UUID)"
team="$(field TeamIdentifier:0)"
app_id="$(field Entitlements:application-identifier)"
bundle_id="${app_id#*.}"

if field ProvisionsAllDevices > /dev/null; then
  method=enterprise
elif field ProvisionedDevices > /dev/null; then
  if [[ "$(field Entitlements:get-task-allow)" == true ]]; then method=development; else method=ad-hoc; fi
else
  method=app-store
fi

if ! field Entitlements:com.apple.developer.nfc.readersession.formats > /dev/null; then
  echo "::error::Provisioning profile $uuid ($bundle_id) does not include the NFC Tag Reading capability."
  exit 1
fi

for dir in "$HOME/Library/MobileDevice/Provisioning Profiles" "$HOME/Library/Developer/Xcode/UserData/Provisioning Profiles"; do
  mkdir -p "$dir"
  cp "$profile" "$dir/$uuid.mobileprovision"
done

cat > "$out" <<EOF
CODE_SIGN_STYLE = Manual
CODE_SIGN_IDENTITY = $identity
DEVELOPMENT_TEAM = $team
PROVISIONING_PROFILE_SPECIFIER = $uuid
PRODUCT_BUNDLE_IDENTIFIER = $bundle_id
OTHER_CODE_SIGN_FLAGS = --keychain $keychain
EOF

echo "Signing $bundle_id (team $team) with a $method profile ($uuid)."
{
  echo "signed=true"
  echo "method=$method"
  echo "xcconfig=$out"
  echo "keychain=$keychain"
} >> "$GITHUB_OUTPUT"
