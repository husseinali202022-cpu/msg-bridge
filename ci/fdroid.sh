#!/bin/bash
# يبني مستودع F-Droid موقّعاً بمفتاح التطبيق نفسه. config.yml يبقى في مجلد مؤقت على خادم البناء ولا يُنشر.
set -eu
version="$1"; apk="$2"
work=$(mktemp -d); site="$PWD/site"
owner="${GITHUB_REPOSITORY%/*}"; repo="${GITHUB_REPOSITORY#*/}"
base="https://${owner}.github.io/${repo}"
export BASE="$base"
mkdir -p "$work/repo" "$work/metadata" "$site"
# الإصدارات السابقة تبقى في المستودع (آخر 5)
for tag in $(gh release list --limit 5 --json tagName --jq '.[].tagName' 2>/dev/null); do
  gh release download "$tag" --pattern '*.apk' --dir "$work/repo" --skip-existing || true
done
cp "$apk" "$work/repo/msg-bridge-$version.apk"
cat > "$work/metadata/io.github.husseinali202022.msgbridge.yml" <<META
Categories:
  - System
License: Proprietary
Name: جسر الرسائل
Summary: يرسل رسائل وإشعارات تختارها إلى خادمك
Description: |
  يلتقط رسائل SMS وإشعارات تطبيقات ومحادثة واتساب تختارها، ويرسلها إلى خادمك فقط.
META
( umask 077
python3 - "$work/config.yml" <<'PY'
import json, os, sys
c = {"repo_url": os.environ["BASE"] + "/repo", "repo_name": "جسر الرسائل", "repo_description": "مستودع تطبيق جسر الرسائل",
     "repo_keyalias": os.environ["KEY_ALIAS"], "keystore": os.environ["KEYSTORE_PATH"], "keystorepass": os.environ["KEYSTORE_PASSWORD"],
     "keypass": os.environ["KEYSTORE_PASSWORD"], "keydname": "CN=msg-bridge", "archive_older": 0}
open(sys.argv[1], "w").write(json.dumps(c, ensure_ascii=False))   # JSON صالح كـYAML
PY
)
(cd "$work" && fdroid update)
cp -r "$work/repo" "$site/"
fp=$(keytool -list -v -storetype pkcs12 -keystore "$KEYSTORE_PATH" -storepass:env KEYSTORE_PASSWORD -alias "$KEY_ALIAS" | awk -F': ' '/SHA256:/{gsub(":","",$2); print $2; exit}')
link="$base/repo?fingerprint=$fp"
python3 - "$site" "$link" "$version" <<'PY'
import sys, qrcode, qrcode.image.svg
site, link, ver = sys.argv[1:]
qrcode.make(link, image_factory=qrcode.image.svg.SvgPathImage, box_size=12).save(site + "/qr.svg")
open(site + "/index.html", "w").write(f"""<!doctype html><html lang="ar" dir="rtl"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>جسر الرسائل</title><body style="font-family:sans-serif;max-width:30em;margin:auto;padding:1em;line-height:1.8">
<h2>جسر الرسائل — النسخة {ver}</h2>
<ol><li>ثبّت <a href="https://f-droid.org/F-Droid.apk">F-Droid</a>.</li>
<li>على الهاتف نفسه اضغط: <a href="{link.replace('https://', 'fdroidrepos://')}">إضافة المستودع إلى F-Droid</a>، أو امسح الرمز.</li>
<li>حدّث المستودعات في F-Droid، ثم ثبّت «جسر الرسائل».</li></ol>
<img src="qr.svg" alt="QR" style="width:100%;max-width:20em">
<p dir="ltr" style="word-break:break-all">{link}</p></body></html>""")
PY
touch "$site/.nojekyll"
echo "$link" > "$site/link.txt"
