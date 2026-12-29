# Penguin Browser, WebKit version

The same app as on the `celerity` branch, on [WPE WebKit for Android](https://github.com/Igalia/wpe-android) in place of Android WebView.

`engine/build.sh` fetches the engine, applies `engine/wpe-android.patch` and makes `engine/PenguinBrowser.apk`. Run it from a PenguinOS tree with this repository in `packages/apps/PenguinBrowser`. A plain `m PenguinBrowser` needs `external/wpeview`, which the script makes, and gives an app without the engine's libraries.

The app is under Apache-2.0. The engine and `engine/wpe-android.patch` are under LGPL-2.1, as wpe-android is.
