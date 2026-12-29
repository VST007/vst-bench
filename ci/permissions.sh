#!/usr/bin/env bash
# The only permissions the app may have, depending on inAppUpdate in gradle.properties.
echo android.permission.INTERNET
if grep -qx "inAppUpdate=true" "$(dirname "$0")/../gradle.properties"; then printf 'android.permission.%s\n' REQUEST_INSTALL_PACKAGES UPDATE_PACKAGES_WITHOUT_USER_ACTION; fi
