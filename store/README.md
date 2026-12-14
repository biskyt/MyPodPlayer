# Store listing assets

The graphics and screenshots for MyPodPlayer's Google Play listing. The app itself draws them
(`app/src/test/java/com/biskyt/mypodplayer/ui/StoreAssetsTest.kt`), so they always match the app. Every podcast,
episode, person and cover in them is made up: no real show or artwork appears.

To make them again after the app's look changes:

```
./gradlew :app:recordRoborazziDebug --tests '*StoreAssetsTest*' -PstoreAssets
```

## Graphics

| File | Play Console field | Size |
|---|---|---|
| `graphics/icon-512.png` | App icon | 512 × 512, 32-bit PNG |
| `graphics/feature-graphic-1024x500.png` | Feature graphic | 1024 × 500, 24-bit PNG |

## Screenshots

Upload each folder's files in the order of their numbers. Every screenshot is a 24-bit PNG.

| Folder | Play Console field | Size |
|---|---|---|
| `screenshots/phone/` | Phone screenshots (7) | 1440 × 2560 (9:16) |
| `screenshots/tablet-7/` | 7-inch tablet screenshots (5) | 1080 × 1920 (9:16) |
| `screenshots/tablet-10/` | 10-inch tablet screenshots (5) | 2560 × 1440 (16:9) |
| `screenshots/foldable/` | None: see below | 1588 × 1720 |

- **Foldable:** Play has no field for foldable screenshots, and it takes only 16:9 or 9:16 pictures. The tablet
  screenshots show the same two-pane layout as the open Fold. The `foldable/` pictures are the open Galaxy Z Fold
  held upright, at its own shape, for other uses (a web page, another store).
- **Android Auto:** Play asks for no Android Auto screenshots. Only Android Automotive OS (apps built into the car)
  needs car screenshots, and MyPodPlayer is not offered for it.
- Play needs at least 4 screenshots for each tablet size before it can feature the app on tablets.
