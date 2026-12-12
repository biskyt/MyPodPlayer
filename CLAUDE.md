# CLAUDE.md: working on MyPodPlayer

MyPodPlayer is a podcast player for Android phones and tablets. It keeps a fair queue of episodes from many shows, and it finds adverts, sponsor messages, intros and outros so that the player can skip them. It is written in Kotlin with Jetpack Compose (Material 3), Media3, Room and WorkManager.
- minSdk 26, targetSdk 36. Kotlin 2.3.21 with AGP 8.13.2 and Gradle 8.14.3, as the sister apps.
- Modules: `app` (Android) and `core` (pure Kotlin: feeds, search, the queue rules, the schedule and the ad finders).
- The repo is `biskyt/MyPodPlayer` on GitHub.
- The sister apps are MyTVLauncher, MyTVPlayer, MyPlexPlayer and MyBackgammon. The build set-up and process are copies of MyBackgammon's.

See also:
- `ROADMAP.md`: what is planned.
- `CHANGELOG.md`: what changed in each version.

## Standing instructions from the owner
- **Write in plain English.** Use the `plain-english` skill (`.claude/skills/plain-english/SKILL.md`) for all text: documentation, code comments that explain behaviour, commit messages, PR descriptions, release notes and the app's own text (the owner, 2026-12-12).
- **Run `/simplify` and `/code-review` before every commit** (the owner, 2026-12-12). Apply their findings, or note why one is skipped. Never commit first and review afterwards.
- **Everything in one release** (the owner, 2026-12-12): the first version has every feature. Work in progress adds to the unreleased version's CHANGELOG section, with no new number.
- **Keep overhead and risk low.** Prefer small, well-tested changes.
- **Flaky tests must be root-caused and fixed.** Do not re-run CI to get a pass. Never skip, disable or quarantine a test.
- **Long waits (CI, test loops, agents) go in the background.**
- **Answer the owner's questions straight away**, then carry on.

## Process for each change
1. Make the change with tests. Check that a new test fails without the fix.
2. Run the CI checks locally:
   - `./gradlew ktlintCheck detekt lintDebug`
   - `./gradlew :core:test :app:testDebugUnitTest`
   - `./gradlew ktlintFormat` fixes most style issues. Run `ktlintCheck` again after it.
3. Run `/simplify`, then `/code-review`, then apply their fixes.
4. Add the change to the top section of `CHANGELOG.md`, written for the people who use the app.
5. Commit, push to the working branch and open a PR to `main` when the owner asks for one. CI runs on pull requests only.

## Product decisions from the owner (2026-12-12)
- **Media controls:** the player is a Media3 `MediaSessionService` with its media notification. Samsung's Now Bar and the lock screen read these (the owner asked for the Now Bar, 2026-12-12). The session must have a session activity (`openApp`): without it, the Fold 6 showed the controls in the notification panel but no Now Bar card. The owner confirmed the Now Bar with it (build 5, 2026-12-12).
- **Phone first:** the owner listens on a Galaxy Z Fold 6. The cover screen uses tabs at the bottom. The open screen uses a side rail, and from 700 dp it has two panes (see **The Fold 6 layout**).
- **A fair queue** (`core/queue/QueuePlanner.kt`). The owner needs one to two weeks to play one episode of each show. So new episodes of one show must never fill the top of the queue.
  - An episode's round is the number of episodes of its own show before it in the queue. A new episode goes into the round after its show's last queued episode, and never before an episode of an earlier round.
  - Each show has a mode: Next (start of its round), Early (a set place, such as 3rd) or Rotation (end of its round).
  - **One list** (the owner, 2026-12-12): "There shouldn't be separate queues for playback and download." Up next is the app's one list, and the Downloads tab is gone. Each episode shows its state (download, scan). Filters show the episodes that download or wait for a scan (`QueueFilter`). The storage total and "Scan all" are on Up next.
  - Every download is in the queue, from its start (`AppContainer.download` calls `QueueRepository.addDownloads`; `IN_QUEUE`). "Remove from the queue" also deletes the episode's download (REMOVED). When the app opens (`MainActivity`, not each time WorkManager starts the process), it adds any download that is not in the queue (`queueAllDownloads`, a repair for older data). There is no most-in-queue limit and no "Off" (the owner, 2026-12-12: "I didn't ask for that"; database version 4 deletes the columns and makes Off into Rotation). To keep a show's episodes off the phone, turn off its automatic downloads.
  - Two episodes of one show are never put next to each other when the round has another place.
  - A check reads every show first, then adds all new episodes together, oldest first. So the order does not depend on which feed answered first.
  - A new subscription queues only its first episode in the show's order.
  - **The episode that plays stays in Up next**, in its place, marked as playing (the owner, 2026-12-12: it disappeared when it started). It leaves when it is played to its end, and then the episode after it plays (`QueueRepository.startPlaying`, `nextAfter`). An episode played from its podcast's page goes to the top. "Remove from the queue" is not offered for it.
  - A download goes in by its show's rule, and before the later episodes of its show in the show's order (`QueuePlanner.insertInOrder`). Nothing in the queue moves, so the user's own order stays.
  - **Play order** (`core/queue/CatchUp.kt`): newest first, or oldest first to catch up. An oldest-first show keeps at least its oldest unplayed episode in the queue, and its downloads (the oldest unplayed ones). When it is played, the next one goes in. Its new episodes wait their turn.
- **Downloads** keep each show's next unplayed episodes on the phone, up to "Episodes to keep" (`CatchUp.ready`): the queued ones first, then the show's order. No download is deleted to keep to that number: only played downloads go. A download that the user deletes is REMOVED, and the top-up leaves it. The app tops them up after each check, import, play and settings change. It does not wait for new episodes (the owner found that nothing downloaded after an import).
- **"Request without ad insertion"** (on by default, the owner, 2026-12-12): with no test of the host first, a download asks with OkHttp's own user agent. On 2026-12-12, Acast and SmartLess's host then gave the same bytes each time, with no advert breaks. Megaphone, Podscribe and Spotify for Creators did not change. If a host refuses that request (4xx), the app asks again with its own user agent. Such a download may not count as a listen for the show. "Test ad insertion" in Podcast Settings asks for the newest episode's size twice each way (`AdInsertionCheck`, `AdCheck`), only when the user presses it.
- **Default Podcast Settings** in Settings (`ShowDefaults`): new shows and imports start with them, and one button gives them to every show.
- **The Fold 6 layout:** the cover screen is about 377 dp wide, and the open screen about 794 dp upright. From 700 dp (`TWO_PANES_DP`), Up next has the player beside it, and Podcasts has the open podcast beside the grid. `FoldScreensTest` records both sizes with `./gradlew :app:recordRoborazziDebug --tests '*FoldScreensTest*'`.
- **A check that Android stops** (the charger or Wi-Fi goes, or its 10-minute limit passes) is set back to waiting, and starts again when the app opens (`AppContainer.resumeUnfinished`).
- **Reliable downloads and scans** (the owner, 2026-12-12: a download stuck with a red mark):
  - Both run as WorkManager foreground work (`work/Foreground.kt`, type `dataSync`, a quiet notification with progress). Android 12 and later can refuse that from the background: the work then runs as plain work.
  - A download keeps its part and the file's size (`.size`). The next try asks for the rest (`Range`), and joins it only when the host answers 206 for a file of the same size. Otherwise it starts again: two different files (other adverts) must never be joined.
  - The HTTP read time-out (60 s) stops a download that receives nothing. Downloads try 5 times, with growing gaps (30 s at first). Then FAILED keeps the reason (`downloadError`), and the top-up tries again after 6 hours (`RETRY_FAILED_MS`).
  - A delete by the user during a download stays: the worker writes its state only while the download is RUNNING (`requeue`, `setDownloadProgress`), and the delete removes the part and size files. A host that refuses a range (4xx, such as 416) gets a request for the whole file. Whisper's model downloads resume in the same way.
  - Notification numbers come from `Foreground` (`downloadNote`, `scanNote`, `MODEL_NOTE`). They must never be 1001: Media3's player notification uses it.
  - The notification permission is asked for once (Android 13 and later). Settings has a button to the app's page in Android's settings (Battery › Unrestricted).
- **Stop scans** on Up next (the owner, 2026-12-12: "cancel all scans and run a single scan") shows while a scan waits or runs. It cancels the scan worker and every older scan job (by the worker's class tag), and sets those episodes back to NONE (`stopAllScans`). A stopped worker sets its scan to WAITING only while it is RUNNING (`scanWaitsAgain`), so the stop stays.
- **Scan all** on Up next (the owner, 2026-12-12) puts every download with no finished scan in the scan queue (`AppContainer.scanAllDownloads`). The scan that runs now goes on. With scans that wait, `resumeUnfinished` starts the scan worker each time the app's process starts, so no scan is left with no worker.
- **Keep transcripts** (Settings, on by default; the owner, 2026-12-12: for debugging and for subtitles): each scan's transcript is saved as WebVTT next to the episode (`transcriptFile`, `<id>.vtt`) and goes with its download (`episodeFiles`). The episode's page shows it, with Share. The scan's progress ring shows how far the current step is, with its name: the transcript takes most of a scan's time.
- **Scan log** (Settings › Scan log, `analysis/ScanLog.kt`, the last 256 KB in the app's files): each scan's steps, where Whisper ran, the NPU's error when it did not start, and the time of each 30 s window. The user shares it to find why a scan is slow.
- **Episode details:** a tap on an episode opens `EpisodeScreen` (`LocalOpenEpisode`). The ⋮ button keeps the menu. In two panes on Podcasts, the episode takes the open podcast's place. "Hide played" on a podcast's page is one setting (`hidePlayed`).
- **The daily check** runs at a set time, 02:00 by default (Settings). It is a WorkManager periodic job of 24 hours, with its first run at that time.
  - It has no flex window. With a flex window, WorkManager puts the first run a day late, and each run early. `DailyCheckTest` reads the real next run time.
- **Scan for adverts** is set for each podcast (on by default), with a search area: the whole episode, the start, the end, or both (minutes for each). The finders, cheapest first:
  - Chapters: the feed's Podcasting 2.0 chapters or the file's ID3 chapters, where a title says "ad" or "sponsor".
  - Compare: a second download of the searched parts, with another request. A server that puts adverts into a file gives different adverts each time. For MP3, the compare uses hashes of the encoded frames (no decoding). Other files are decoded and compared by audio fingerprint.
    - Real Acast downloads (2026-12-12) had the same five adverts at the start, in a different order each time. So a matched part of up to 90 s with a join on each side is an advert too. A short part at the very start or end of both files is the show.
    - From a cloud machine, Megaphone gave the same bytes twice. Test the compare on the phone.
  - Intro and outro: learnt once for each show from two downloads, as fingerprint clips. Each new episode then only needs a search for those clips.
  - Words ("Read transcript"): the feed's timed transcript, else a transcript that Whisper makes on the phone. `SponsorFinder` finds sponsor messages from their words.
- **Whisper on the phone** (the owner, 2026-12-12: all processing on the phone, the NPU when possible):
  - Core `whisper/`: `LogMel` (Whisper's features, checked against librosa), `TimestampRules`, `WhisperText` (byte-level word list), `Whisper` (30 s windows; each starts at the last whole segment) and `OrtWhisperModel` (ONNX Runtime; its Java API is the same on Android and the desktop JVM, so core has it as `compileOnly`).
  - The model is Hugging Face's `onnx-community/whisper-base.en` at a fixed revision: the 32-bit encoder (82 MB) and the 8-bit merged decoder (54 MB), with `vocab.json`. It downloads once, on Wi-Fi (`ModelWorker`, Settings › Make transcripts on the phone). Only the download uses the network.
  - The encoder runs on the NPU through Qualcomm's QNN provider (`onnxruntime-android-qnn`, which brings `com.qualcomm.qti:qnn-runtime`). The app keeps only the HTP libraries of V73, V75 (Snapdragon 8 Gen 3, the Fold 6), V79 and V81, compressed. The compiled encoder is kept in the cache. The NPU needs fixed sizes: the encoder's input is fixed at 1 x 80 x 3000 (`setSymbolicDimensionValue`), so that ONNX Runtime folds its Shape, Gather and Concat steps. Without this, the owner's Fold 6 said: "graph nodes that are assigned to the default CPU EP" (scan log, 2026-12-12). The app tries all of the encoder on the NPU first (`session.disable_cpu_ep_fallback`), then the parts that the NPU can run with the rest on the CPU ("NPU and CPU"), then the CPU. The scan's note and the scan log say which ran. The decoder runs on the CPU.
  - One scan runs at a time: one WorkManager worker (`AnalysisWorker`, unique work `scans`, KEEP; a second worker, such as a build 4 scan job that WorkManager still had, ends at once: `running`) scans the WAITING downloads one after another, in the queue's order (`nextScan`), until none waits. Two transcripts at once shared the NPU and the processor, and both were very slow on the owner's Fold. A scan that waits holds no WorkManager slot and has no notification. When Android stops the worker, its scan waits again (`restartRunningScans`). A scan that fails is FAILED with its reason, and the worker goes on: "Scan all" tries it again. A deleted download takes its waiting scan with it (`cancelScan`).
  - QNN's "skel" library runs on the NPU itself, and the NPU's driver finds it only in the folders of `ADSP_LIBRARY_PATH`. The app puts its own library folder first (`WhisperTranscriber.npuLibraries`), once, before the first transcript. With it, QNN loaded on the owner's Fold (scan log, 2026-12-12).
  - Even on the NPU, this model's decoder runs on the CPU, one word piece at a time: a 1-hour episode takes minutes.
  - On the owner's Fold 6 (build 7), the encoder still did not go on the NPU ("The NPU took no part of the encoder"). Build 8 copies the system log's QNN lines into the scan log (`npuSystemLog`, the app's own `logcat` lines), with ONNX Runtime at INFO.
  - **Settings › Speech model** (the owner, 2026-12-12: "Switch to the Qualcomm base, then I can test both"): Whisper base.en, or Qualcomm's Whisper-Base (`QnnWhisperModel`), all of it on the NPU. Qualcomm's files are AI Hub's release v0.55.0 for the Snapdragon 8 Gen 3 (`precompiled_qnn_onnx`, built with QNN 2.42, as the app's QNN runtime; v0.64.0 and later need QNN 2.50 and ONNX Runtime 1.30, which the Android package does not have yet). Apache-2.0 (Qualcomm's model pages); the word list is OpenAI's whisper-base (multilingual: `Tokens.MULTILINGUAL`, with English and "transcribe" in the prompt). The zip (181 MB) is unpacked, and only its four model files stay.
    - Its sizes are fixed: the encoder gives each layer's cross-attention cache, and the decoder takes one token at a time with a self-attention cache of 199 places and a mask of 200 that opens one place from the right at each step (Qualcomm's own app). Values are 16-bit floats (`Half`). Qualcomm measured about 32 ms for the encoder and 3.4 ms for each decoder step on the Snapdragon 8 Gen 3.
  - **The NPU on the Fold 6** (speech test, build 8, Android 17): QNN loads, then fails to make its device: "Failed to create device. Error: QNN_DEVICE_ERROR_INVALID_CONFIG". Build 9 gives QNN the chip's numbers (`QnnChip`: `soc_model` 57 and `htp_arch` 75 for the SM8650, from Qualcomm's metadata.json), and the test runs each NPU model with and without them.
  - **Five models to compare** (the owner, 2026-12-12: test every alternative suggested; the ones not needed go later): Whisper base.en and tiny.en (`onnx-community`, Apache-2.0), Qualcomm Whisper-Base and Whisper-Tiny (AI Hub v0.55.0), and Wav2Vec2 base 960h (`CtcModel`: a CTC model, all the words in one pass, 8-bit, Apache-2.0). On a server CPU, Wav2Vec2 took 5.4 s for 30 s, with poor words on podcast talk (no language model). Moonshine was not offered: it decodes word by word, as Whisper does. The model sizes (layers, heads) are read from each ONNX file.
  - **Later speech experiments** go in a spike app (`spikes/`), not the main app (the owner, 2026-12-12): no `/simplify` or `/code-review` for throw-away code.
  - **Settings › Test speech models** (`SpeechTestWorker`; the owner: "I only want to press go, then get a file"): one button downloads each model that is missing and the first minute of one fixed episode (The Gadget Show Podcast, from its public feed when the test runs: the audio is not in the app or the repository), runs each model on it, and writes `files/reports/speech-test.txt`. The app shares it through its FileProvider (`res/xml/shared_files.xml`).
  - A scan transcribes 10-minute pieces (`pieces`), so that a long episode fits in memory. A stop from WorkManager ends Whisper's loop at its next progress report.
  - The compiled NPU encoder is loaded from the cache. ONNX Runtime refuses to write over it, so a compiled file that does not load is deleted and made again.
  - On a desktop CPU, 2 minutes of the owner's Off Menu episode took 15 s, with good text.
- **Fewer adverts:** the user's own paid ad-free feed can replace a podcast's public feed (Podcast Settings › Your ad-free feed). A feed address can hold a user name and password. See also "Request without ad insertion" below. The app never gets past a paywall.
- **Skips:** "Scan for adverts" is on by default (the owner, 2026-12-12). The player skips the kinds that the podcast turns on (adverts by default), with a short, soft tone (`core/audio/SkipTone`, Settings › Bleep when an advert is skipped, on by default). A message offers "Go back" after each skip. A part that the user goes back into is not skipped again in that play.
- **Import from Podcast Addict:** the `.backup` file is a zip with `podcastAddict.db` (SQLite). Subscribed shows have `subscribed_status` above 0. Played episodes have `seen_status` 1. The place is `position_to_resume`. The playlist is `ordered_list` with `type` 1, in `rank` order. Episodes match by guid, then audio address, then title.

## Gotchas
- **No user data in the repository.** The owner's Podcast Addict backup and OPML are private. Tests use made-up data with the same tables.
- **Robolectric tests** use `TestApp` (in-memory database, WorkManager's test version), set in `app/src/test/resources/robolectric.properties`.
- **`core` is checked against minSdk by Animal Sniffer**, not by lint. `:core:test` runs the check.
- **Android regex is ICU, not Java.** Escape braces in every `Regex(...)`.
- **Never run `pkill -f <pattern>`** where the pattern is also in your own command line.
