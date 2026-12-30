<div align="center">

<img width="160" height="160" src="./assets/zoukan.svg" alt="Zoukan logo"/>

<h1 align="center">Zoukan</h1>

*Requires Android 8.0 or higher.*

[![GitHub repository](https://img.shields.io/badge/GitHub-JasperNg%2Fzoukan--mobile-0D1117?labelColor=27303D&logo=github&logoColor=FFFFFF&style=flat)](https://github.com/JasperNg/zoukan-mobile)
[![License: Apache-2.0](https://img.shields.io/badge/License-Apache--2.0-0877d2?labelColor=27303D&style=flat)](./LICENSE)

</div>

**Zoukan** is a free, open-source, de-Googled **manga & anime** app for Android. Modeled after **Aniyomi**, it brings **Komikku**'s manga reader and **Anikku**'s anime player together in one app.

Built with Kotlin, Jetpack Compose and SQLDelight, Zoukan targets 12 GB RAM Android phones by default (with automatic scaling down on low-RAM devices).

## Features

### Zoukan's unique features

- `Six tabs` put your manga **Library** and **Anime** collection side by side. Both share **Updates**, **History**, **Browse** and **More**.
- **Split & unified backups** let you save both libraries together or just one.
  - `Unified` saves manga and anime together in Zoukan / Aniyomi format.
  - `Manga only` creates a Komikku-compatible backup.
  - `Anime only` creates an Anikku-compatible backup.
- **Restore without overwriting**. Zoukan adds missing entries, keeps your edits and bookmarks, and only moves progress forward.
  - Choose `Restore manga backup` or `Restore anime backup` to import just that library, even from a combined Aniyomi or Zoukan backup. The other library stays untouched.
- **100% de-Googled** with no Google Play Services, Firebase, Google Drive or Google Cast. Sync your library across devices with the open-source `SyncYomi` service.
- **Tuned for 12 GB RAM phones by default** with a tiered Coil memory cache capped at 96 MiB on 12 GB devices (32 MiB on low-RAM devices with `RGB_565` covers), `onTrimMemory` eviction, bounded mpv demuxer buffers (48 MiB / 24 MiB on 12 GB devices), and on-demand anime and torrent services. Non-minified release builds are the default.

<details>
  <summary>Manga features from Komikku / Mihon / TachiyomiSY</summary>

* Discover related manga with `Suggestions` from your sources.
* Use `Bulk-favorite` to add several titles at once and `Hidden categories` to keep them out of view.
* Identify each manga's source and language by its icon and flag.
* Match the theme to each manga's cover automatically or choose a custom color palette.
* Follow the latest titles and `Saved searches` from multiple sources in the `Feed` tab.
* Edit manga information and merge chapters from different sources into one library entry.
* See updates grouped by manga and use `2-way sync` with trackers for reading progress.
* Choose a reading direction, page layout or webtoon mode in the configurable reader.
* Add manga extension stores using `index.pb` or `index.min.json`, or read files on your device with the local manga source.

</details>

<details>
  <summary>Anime features from Anikku / Aniyomi / Animiru</summary>

* Watch in the built-in `libmpv` player with hardware decoding and picture-in-picture (PiP) on supported devices.
* Create custom player buttons with Lua scripts.
* Browse by season and use `Fillermark episode` to flag filler episodes.
* Find your next series with anime suggestions and recommendations.
* Hide categories, edit anime information and merge episodes from different sources into one library entry.
* Follow multiple anime sources and `Saved searches` in the anime `Feed` tab.
* See updates grouped by series and use `2-way sync` with trackers for watch progress.
* Download episodes from HLS, DASH and torrent sources. TorrServer starts on demand for torrents.
* Add anime extension stores using `index.pb` or `index.min.json`, or play files on your device with the local anime source.

</details>

## Building / Development

Install JDK 21 and the Android SDK with platform 37.2. From the repository root, run the Gradle wrapper to build the debug APK, run unit tests and check formatting.

```sh
./gradlew assembleDebug
./gradlew testDebugUnitTest
./gradlew spotlessCheck
```

On Linux or macOS, run `chmod +x gradlew` first if needed. On Windows, use `.\gradlew.bat` in place of `./gradlew`.

The application ID is `app.zoukan`. Debug builds use `app.zoukan.dev`.

<div align="center">

### Credits

Thank you to the contributors of [Aniyomi](https://github.com/aniyomiorg/aniyomi) for the combined manga and anime layout, [Komikku](https://github.com/komikku-app/komikku) for the manga reader and [Anikku](https://github.com/komikku-app/anikku) for the anime player.

Zoukan also builds on the work of the Mihon, TachiyomiSY and Animiru communities.

### Disclaimer

Zoukan hosts no manga or anime. Its developers are unaffiliated with the content providers available through extensions.

</div>

## License

    Copyright 2015 Javier Tomás
    Copyright 2024 The Mihon Open Source Project
    Copyright 2024 The Aniyomi Open Source Project

    Licensed under the Apache License, Version 2.0 (the "License");
    you may not use this file except in compliance with the License.
    You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

    Unless required by applicable law or agreed to in writing, software
    distributed under the License is distributed on an "AS IS" BASIS,
    WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
    See the License for the specific language governing permissions and
    limitations under the License.
