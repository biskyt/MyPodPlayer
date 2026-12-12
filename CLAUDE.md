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
- **Media controls:** the player is a Media3 `MediaSessionService` with its media notification. Samsung's Now Bar and the lock screen read these (the owner asked for the Now Bar, 2026-12-12; not tested on the phone yet).
- **Phone first:** the owner listens on a Galaxy Z Fold 6. The cover screen uses tabs at the bottom. The open screen uses a side rail, and from 700 dp it has two panes (see **The Fold 6 layout**).
- **A fair queue** (`core/queue/QueuePlanner.kt`). The owner needs one to two weeks to play one episode of each show. So new episodes of one show must never fill the top of the queue.
  - An episode's round is the number of episodes of its own show before it in the queue. A new episode goes into the round after its show's last queued episode, and never before an episode of an earlier round.
  - Each show has a mode: Next (start of its round), Early (a set place, such as 3rd), Rotation (end of its round) or Off.
  - Each show can have a most-in-queue limit. With "Newest replaces oldest", a new episode takes the place of the oldest one (for news).
  - Two episodes of one show are never put next to each other when the round has another place.
  - A check reads every show first, then adds all new episodes together, oldest first. So the order does not depend on which feed answered first.
  - A new subscription queues only its first episode in the show's order.
  - **Play order** (`core/queue/CatchUp.kt`): newest first, or oldest first to catch up. An oldest-first show keeps its oldest unplayed episode in the queue (or its most-in-queue number). When it is played, the next one goes in. Its new episodes wait their turn.
- **Downloads** keep each show's next unplayed episodes on the phone, up to "Episodes to keep" (`CatchUp.ready`): the queued ones first, then the show's order. No download is deleted to keep to that number: only played downloads go. A download that the user deletes is REMOVED, and the top-up leaves it. The app tops them up after each check, import, play and settings change. It does not wait for new episodes (the owner found that nothing downloaded after an import).
- **"Request without ad insertion"** (on by default, the owner, 2026-12-12): with no test of the host first, a download asks with OkHttp's own user agent. On 2026-12-12, Acast and SmartLess's host then gave the same bytes each time, with no advert breaks. Megaphone, Podscribe and Spotify for Creators did not change. If a host refuses that request (4xx), the app asks again with its own user agent. Such a download may not count as a listen for the show. "Test ad insertion" in Podcast Settings asks for the newest episode's size twice each way (`AdInsertionCheck`, `AdCheck`), only when the user presses it.
- **Default Podcast Settings** in Settings (`ShowDefaults`): new shows and imports start with them, and one button gives them to every show.
- **The Fold 6 layout:** the cover screen is about 377 dp wide, and the open screen about 794 dp upright. From 700 dp (`TWO_PANES_DP`), Up next and Downloads have the player beside them, and Podcasts has the open podcast beside the grid. `FoldScreensTest` records both sizes with `./gradlew :app:recordRoborazziDebug --tests '*FoldScreensTest*'`.
- **A check that Android stops** (the charger or Wi-Fi goes, or its 10-minute limit passes) is set back to waiting, and starts again when the app opens (`AppContainer.resumeUnfinished`).
- **The daily check** runs at a set time, 02:00 by default (Settings). It is a WorkManager periodic job of 24 hours, with its first run at that time.
  - It has no flex window. With a flex window, WorkManager puts the first run a day late, and each run early. `DailyCheckTest` reads the real next run time.
- **Scan for adverts** is set for each podcast (on by default), with a search area: the whole episode, the start, the end, or both (minutes for each). The finders, cheapest first:
  - Chapters: the feed's Podcasting 2.0 chapters or the file's ID3 chapters, where a title says "ad" or "sponsor".
  - Compare: a second download of the searched parts, with another request. A server that puts adverts into a file gives different adverts each time. For MP3, the compare uses hashes of the encoded frames (no decoding). Other files are decoded and compared by audio fingerprint.
    - Real Acast downloads (2026-12-12) had the same five adverts at the start, in a different order each time. So a matched part of up to 90 s with a join on each side is an advert too. A short part at the very start or end of both files is the show.
    - From a cloud machine, Megaphone gave the same bytes twice. Test the compare on the phone.
  - Intro and outro: learnt once for each show from two downloads, as fingerprint clips. Each new episode then only needs a search for those clips.
  - Words: the feed's timed transcript, else the phone's on-device speech engine (Android 13 and later). `SponsorFinder` finds sponsor messages from their words.
- **The NPU:** the app does not ship its own speech model. The phone's own on-device speech engine runs on the NPU where the phone has one (Snapdragon on the Fold 6, Tensor on a Pixel). This needs the microphone permission, which the app asks for only when the user turns the setting on. The app records nothing.
- **Fewer adverts:** the user's own paid ad-free feed can replace a podcast's public feed (Podcast Settings › Your ad-free feed). A feed address can hold a user name and password. See also "Request without ad insertion" below. The app never gets past a paywall.
- **Skips:** "Scan for adverts" is on by default (the owner, 2026-12-12). The player skips the kinds that the podcast turns on (adverts by default), with a short, soft tone (`core/audio/SkipTone`, Settings › Bleep when an advert is skipped, on by default). A message offers "Go back" after each skip. A part that the user goes back into is not skipped again in that play.
- **Import from Podcast Addict:** the `.backup` file is a zip with `podcastAddict.db` (SQLite). Subscribed shows have `subscribed_status` above 0. Played episodes have `seen_status` 1. The place is `position_to_resume`. The playlist is `ordered_list` with `type` 1, in `rank` order. Episodes match by guid, then audio address, then title.

## Gotchas
- **No user data in the repository.** The owner's Podcast Addict backup and OPML are private. Tests use made-up data with the same tables.
- **Robolectric tests** use `TestApp` (in-memory database, WorkManager's test version), set in `app/src/test/resources/robolectric.properties`.
- **`core` is checked against minSdk by Animal Sniffer**, not by lint. `:core:test` runs the check.
- **Android regex is ICU, not Java.** Escape braces in every `Regex(...)`.
- **Never run `pkill -f <pattern>`** where the pattern is also in your own command line.
