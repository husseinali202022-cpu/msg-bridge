#!/bin/bash
# يوقّع النسخة، وينشرها في Releases ومستودع F-Droid.
set -eu -o pipefail
version=$(cat app/version.txt)
[ -n "${SIGNING_KEY:-}" ] || { echo "ERROR: secret SIGNING_KEY is missing or empty"; exit 1; }
[ -n "${KEYSTORE_PASSWORD:-}" ] || { echo "ERROR: secret SIGNING_PASSWORD is missing or empty"; exit 1; }
export KEYSTORE_PATH="$RUNNER_TEMP/key.pfx"
printf '%s' "$SIGNING_KEY" | tr -d ' \r\n' | base64 -d > "$KEYSTORE_PATH" || { echo "ERROR: SIGNING_KEY is not valid base64"; exit 1; }
keytool -list -storetype pkcs12 -keystore "$KEYSTORE_PATH" -storepass:env KEYSTORE_PASSWORD > /dev/null 2>&1 \
  || { echo "ERROR: the key file does not open with SIGNING_PASSWORD"; exit 1; }
KEY_ALIAS=$(keytool -list -v -storetype pkcs12 -keystore "$KEYSTORE_PATH" -storepass:env KEYSTORE_PASSWORD | awk -F': ' '/^Alias name:/{a=$2} END{print a}')
export KEY_ALIAS
[ -n "$KEY_ALIAS" ] || { echo "ERROR: no key alias found"; exit 1; }
gradle --no-daemon --console=plain assembleRelease
apk=app/build/outputs/apk/release/app-release.apk
bt=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
"$bt/apksigner" verify --print-certs "$apk"
"$bt/aapt2" dump badging "$apk" | grep -E "^(package|uses-permission|sdkVersion|targetSdkVersion)"
pip install -q fdroidserver qrcode
ci/fdroid.sh "$version" "$apk"
git config --global user.name "ci"; git config --global user.email "ci@users.noreply.github.com"
(cd site && git init -q -b gh-pages && git add -A && git commit -qm "F-Droid $version" \
  && git push -qf "https://x-access-token:${GH_TOKEN}@github.com/${GITHUB_REPOSITORY}.git" gh-pages)
cp "$apk" "msg-bridge-$version.apk"
if gh release view "v$version" >/dev/null 2>&1; then
  gh release upload "v$version" "msg-bridge-$version.apk" --clobber
else
  gh release create "v$version" "msg-bridge-$version.apk" --title "جسر الرسائل $version" --notes "النسخة $version"
fi
gh api -X POST "repos/$GITHUB_REPOSITORY/pages" -f 'source[branch]=gh-pages' -f 'source[path]=/' || echo "pages: already enabled or needs the owner"
cp site/link.txt out/
