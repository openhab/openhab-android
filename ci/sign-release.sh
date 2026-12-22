#!/usr/bin/env bash
#
# Signs the release APK or app bundle in the given directory.
#
# Usage: sign-release.sh <release directory>
#
# Required environment variables:
#   SIGNING_KEY         Base64 encoded key store
#   KEY_STORE_PASSWORD  Password of the key store and the key
#   KEY_ALIAS           Alias of the key
#   ANDROID_HOME        Path to the Android SDK (APK only)
#   BUILD_TOOLS_VERSION Version of the Android build tools (APK only)
#
# The path of the signed file is written to the step output "signedReleaseFile".

set -euo pipefail

release_dir="${1:?Usage: $0 <release directory>}"
: "${SIGNING_KEY:?}" "${KEY_STORE_PASSWORD:?}" "${KEY_ALIAS:?}"

shopt -s nullglob
files=("$release_dir"/*.apk "$release_dir"/*.aab)
if [ "${#files[@]}" -ne 1 ]; then
    echo "Expected exactly one APK or app bundle in $release_dir, found ${#files[@]}" >&2
    exit 1
fi
release_file="${files[0]}"

# Keep the key store out of the workspace and remove it in any case
key_dir="$(mktemp -d)"
trap 'rm -rf "$key_dir"' EXIT
key_store="$key_dir/key-store"
base64 --decode --ignore-garbage <<< "$SIGNING_KEY" > "$key_store"

case "$release_file" in
    *.apk)
        build_tools="${ANDROID_HOME:?}/build-tools/${BUILD_TOOLS_VERSION:?}"
        signed_file="${release_file%.apk}-signed.apk"

        "$build_tools/zipalign" -c 4 "$release_file"
        "$build_tools/apksigner" sign \
            --ks "$key_store" \
            --ks-key-alias "$KEY_ALIAS" \
            --ks-pass env:KEY_STORE_PASSWORD \
            --out "$signed_file" \
            "$release_file"
        "$build_tools/apksigner" verify "$signed_file"
        ;;
    *.aab)
        # App bundles are signed in place
        signed_file="$release_file"

        jarsigner -keystore "$key_store" -storepass:env KEY_STORE_PASSWORD "$signed_file" "$KEY_ALIAS"
        # jarsigner also exits with 0 if the file isn't signed at all
        result="$(jarsigner -J-Duser.language=en -verify "$signed_file")"
        if [[ "$result" != *"jar verified."* ]]; then
            echo "$result" >&2
            exit 1
        fi
        ;;
esac

echo "Signed $signed_file"
echo "signedReleaseFile=$signed_file" >> "${GITHUB_OUTPUT:-/dev/null}"
