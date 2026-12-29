# Changelog

## 1.2.0
- Android Auto has a Downloaded tab: only the podcasts with downloads, each with only its downloaded episodes.
- In the car, a podcast's episodes are in the same order as on the phone.
- Pictures show faster in Android Auto: they come from the phone.

## 1.1.10
- The setting "Go back 3 seconds after a pause" has no text under it.

## 1.1.9
- Playback goes back 3 seconds only after a pause, not after a navigation instruction, a notification or a call.

## 1.1.8
- Light and full scans are faster and use less battery: the search for music now does half the work.
- A light scan reads a little more of an episode round its music, so it finds some adverts that it missed before.

## 1.1.7
- Advert scans are much faster and use less battery: the app now reads an MP3 file's sound about 12 times as fast.
- Transcripts on the phone take a little less time for each word.

## 1.1.6
- The app uses less battery while an episode plays, downloads or scans: the lists no longer read the database again each few seconds.
- The screens do no work while the app is not on the screen.
- A check for new episodes downloads a feed only when it changed. It reads each feed in full one time each week.

## 1.1.5
- Up next, Podcasts and a podcast's page stay quick with thousands of episodes, also while an episode plays, downloads or scans.
- The app opens with less work.
- A check for new episodes uses less memory.
- Transcripts on the phone take less time.

## 1.1.4
- Delete on the episode that plays now stops it and plays the next one in Up next.
- Every episode in Up next has one Delete, also a failed download, which then stays out.

## 1.1.3
- Discover no longer shows a false error while you type a search.
- The keyboard closes when you subscribe, so the message shows.
- Advert scans run as media processing on Android 15 and later.

## 1.1.2
- The mini player now shows the episode that plays after the last one ended while you were away.

## 1.1.1
- The progress lines in Up next and the mini player show adverts and other found parts in colour.

## 1.1.0
- New play order, Hybrid: new releases first, then the back catalogue from its start.
- A Hybrid podcast downloads new releases even when it already has its Episodes to keep.
- Set how many extra episodes in Settings › Downloads › Extra episodes for Hybrid.
- The order buttons in Podcast Settings are all the same width.

## 1.0.15
- Up next no longer puts two episodes of one podcast together while other podcasts wait.

## 1.0.14
- Each podcast's poster shows how many of its episodes are downloaded.
- A podcast's page shows its downloaded count, with a Downloaded filter.

## 1.0.13
- The advert finder learnt from 10 more episodes and finds more adverts.

## 1.0.12
- The episode that plays counts as its podcast's turn: other podcasts play before it comes back.
- A newer episode never goes above the episode that you started.
- Episodes that you move in Up next stay where you put them.
- A new feed address for a podcast no longer puts its whole back catalogue in Up next.
- Scans no longer lose 30 seconds of a transcript now and then.

## 1.0.11
- A new episode takes its podcast's next place in Up next, before the podcast's older episodes.
- "Test ad insertion" now finds podcasts whose host inserts adverts, such as Megaphone's.

## 1.0.10
- An episode's page has a podcast button at the top that opens its podcast.
- A tap on the podcast's name or art there also opens the podcast.
- The import from Podcast Addict is gone. Import an OPML file instead.

## 1.0.9
- Settings › About lists the open-source parts of the app, with their licences.

## 1.0.8
- A swipe no longer takes an episode out of Up next.
- To delete an episode, use Delete in its menu.
- On the open Fold, no mini player shows under the full player.
- The player's Details button is no longer cut off on the open Fold.

## 1.0.7
- The app is now signed with its own release key.
- Back up first, uninstall the old app once, then install this one and restore.
- A new download of a scanned episode keeps its found parts when the file is the same.
- On "Detect", a new download only compares, and the parts move with its adverts.
- Backups keep each scanned file's size, so a restore rescans only where needed.

## 1.0.6
- A podcast's skip choices say "App default" in place of "As in Settings".

## 1.0.5
- The player skips every found advert, also after a podcast's settings change.
- Each podcast can turn each kind of skip on or off for itself.
- Set these in Podcast Settings › Skip.
- Podcasts set to play their adverts keep playing them.

## 1.0.4
- Settings ends with an About section that shows the installed version.

## 1.0.3
- No podcast plays twice in a row while others have episodes in Up next.
- Going back 3 seconds after a pause is on by default.

## 1.0.2
- Playback can go back 3 seconds after each pause.
- Turn it on in Settings › Playback.

## 1.0.1
- Everything in Up next is downloaded: Play next downloads the episode first.
- A play from a podcast's episode list is a preview, outside Up next.
- The player skips an Up next episode that still downloads.
- An episode's menu names its scans "Scan for ads: light" and "Scan for ads: full".

## 1.0.0
- Each podcast has a priority from 1 to 5: higher priorities play more often.
- "Always next" keeps a podcast's new episodes at the top of Up next.
- No episode waits for ever behind new episodes.
- Rebuild Up next puts it in priority order again, with the playing episode at the top.
- An older download no longer puts a podcast's episodes back to back.
- Each episode's menu always offers a light scan and a full scan.
- "Mark this and older as played" lets you start a podcast part-way through.
- A podcast's page can mark all its episodes as played or not played.
- A podcast's page has round action buttons and a More sheet, as an episode's page does.
- A headset's next and previous buttons skip forward and back.
- The headset's play button resumes the last episode, also after a long break.
- Voice search plays a podcast by its name, in the car or on the phone.
- Android Auto: play Up next or any podcast in the car, with the same skips.
- Each podcast has four scan choices: no scan, audio, light or full.
- The light scan transcribes only the start, the end and the likely ad breaks.
- A new advert finder judges the transcript phrase by phrase, with the episode's description.
- Skips start and end at the pauses between sentences.
- Self promotion is a skip choice of its own, on by default, with one beep.
- Scans use the faster Whisper-Tiny on the phone's NPU.
- Podcasts that use plain http, such as the BBC's, download again.
- A podcast's page and its settings show the company that hosts it, such as Acast or Megaphone.
- Prevent ad insertion is one choice: ask the provider, detect and remove, or off.
- Test ad insertion compares three copies asked without ads, then suggests Ask or Detect.
- Asking the provider not to insert ads is the default for every podcast.
- Detecting inserted adverts no longer needs a transcript.
- Settings › Skip log records each skip and each move in an episode, with the words near it.
- Share sends the skip log and the scan log as one file.
- Backups of your podcasts, played episodes, places, Up next and settings, daily by default.
- Android keeps the latest backup in your Google account, and a new phone offers to restore it.
- Settings that you did not change now follow the app's new defaults.
- A new look: a dark design with the playing show's colours behind every screen.
- Now playing shows the adverts in colour on the seek bar, and the next episode at the bottom.
- An episode's page has one Play button, four short actions, and the rest under More.
- Settings has grouped cards, and Storage shows what the app keeps on the phone.
- The app deletes leftover files when it opens.
- The tabs move to the side only when the screen is wide for its height.
- "Sync enabled" replaces "Keep the next episodes downloaded", and podcasts with sync off are dimmed in Podcasts.
- The skip tone beeps once for an intro or outro, twice for an advert, and three times for a sponsor message.
- Skip back is 10 s by default.
- Search for shows, see the top shows, or add a feed by its address.
- New episodes go into the queue in turns, so that every show gets its go.
- Each show can play next, go in at a set place, or wait its turn.
- The app checks for new episodes every day at a time that you choose.
- Downloads come on Wi-Fi, and the app keeps the newest downloads of each show.
- The app scans for adverts, sponsor messages, intros and outros, and skips adverts, with a short, soft bleep.
- You can use your own ad-free feed for a show.
- You can bring your shows, played episodes and playlist from Podcast Addict.
- You can bring and save your shows as an OPML file.
- "Play from the start" in an episode's menu, and "Start again" in the player, play an episode from 0:00.
- Whisper makes transcripts on the phone, on its NPU where it has one, to find sponsor messages.
- A tap on an episode opens its details: the description, its links, and the parts that the scan found.
- "Hide played" on a podcast's page lists only the episodes still to play.
- Downloads and scans run with a notification, so that Android does not stop them.
- A download that stopped part-way goes on from where it stopped.
- A failed download tries again by itself, and its menu says why it failed.
- Settings has a button to let the app run in the background without limits.
- The player has a sleep timer, playback speeds, and a speed for each show.
- Each show plays newest first, or oldest first to catch up on it.
- The next episodes of each show stay downloaded, the queued ones first.
- Up next is the one list: each download is in it, with its download and scan state.
- Filters on Up next show the episodes that download or wait for a scan.
- "Scan all" is an icon in Up next's top bar, apart from the filters.
- "Stop scans" on Up next stops every scan; you can then scan one episode.
- A scan that Android stopped starts again when the app opens.
- Settings › Scan log shows what each scan did and how long it took.
- Only one scan runs at a time.
- Settings › Skip chooses for every podcast: adverts and sponsor messages, intros, and outros. To keep a podcast's adverts, turn off its scan.
- The app chooses its speech model: on the Snapdragon 8 Gen 3, Qualcomm's Whisper on the NPU reads an hour in about 3 minutes.
- Each scan keeps its transcript as subtitles, and the episode's page shows it.
- The scan's progress shows how far the current step is.
- The episode that plays stays in Up next until it ends.
- "Scan later" is now "Queued for scan".
- "Test ad insertion" in Podcast Settings tells you if the host inserts adverts, and if the app avoids them.
- The app uses the word "podcast" everywhere, and its text is in plain English.
- Settings has Default Podcast Settings for new podcasts, and can give them to all podcasts.
- Each episode shows the progress of its download and of its advert scan.
- On a foldable phone, the open screen shows two panes, and the cover screen fits each episode.
