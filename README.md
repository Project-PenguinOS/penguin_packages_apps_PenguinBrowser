# Penguin Browser, WebKit version

The same app as on the `celerity` branch, on [WPE WebKit for Android](https://github.com/Igalia/wpe-android) in place of Android WebView.

## Screenshots

| Start page | Page | Tabs | Page tools |
| :---: | :---: | :---: | :---: |
| <img src="screenshots/start.png" width="200" alt="Start page"> | <img src="screenshots/page.png" width="200" alt="Page"> | <img src="screenshots/tabs.png" width="200" alt="Tabs"> | <img src="screenshots/menu.png" width="200" alt="Page tools"> |

| Reader | Text selection | Private tabs |
| :---: | :---: | :---: |
| <img src="screenshots/reader.png" width="200" alt="Reader"> | <img src="screenshots/select.png" width="200" alt="Text selection"> | <img src="screenshots/private.png" width="200" alt="Private tabs"> |

Pages shown are from Wikipedia, [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/). Emperor penguins by Ian Duffy, [CC BY 2.0](https://creativecommons.org/licenses/by/2.0/).

## Building

`engine/build.sh` fetches the engine, applies `engine/wpe-android.patch` and makes `engine/PenguinBrowser.apk`. Run it from a PenguinOS tree with this repository in `packages/apps/PenguinBrowser`. A plain `m PenguinBrowser` needs `external/wpeview`, which the script makes, and gives an app without the engine's libraries.

## Licence

The app is under Apache-2.0. The engine and `engine/wpe-android.patch` are under LGPL-2.1, as wpe-android is.
