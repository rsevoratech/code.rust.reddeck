# Red Deck

An old Android phone as a control deck for a Windows PC. Four screens:

- **Shortcuts** - what plays now, then web pages and apps as icons. A tap goes to the open tab or window, or opens it
  where there is none. The **magic remote** turns the whole screen into a pad: hold it and point the phone, or slide, to
  move the PC's pointer; two fingers zoom. **Lock**, held for a moment, locks the PC, as Windows and L do, and pauses
  what plays. When nothing plays, the last film waits there to be gone on with.
- **Playing** - VLC (up to 200 % loud), Spotify, Edge, Chrome and every other player Windows knows.
- **Apps and tabs** - small pictures of the open windows, the tabs of Edge and Chrome to show, refresh or close, and the
  apps pinned to the taskbar.
- **Films** - a folder of films (first D:\Movies, else Videos), with the places where VLC left them, sorted into shelves;
  films that belong together are one card.
  One that is still being downloaded has a shelf of its own until all of it is there; samples are left out.

- `pc/` – the PC program, Rust. Build: `cargo build --release` in `pc`.
- `phone/` – the phone app, plain Java, Android 9 or newer. Build: `phone/build.ps1`.

`RedDeck.exe --install` (or "Install on this PC" in its window) puts the program in `%LOCALAPPDATA%\Programs\Red Deck`,
with a Start menu entry and starting with Windows, or updates an installed one. Windows' list of apps removes it again,
with its settings, its firewall rule and its change to VLC.

- `test/run.ps1` – runs the PC program on a hidden desktop with its own VLC and a silent player, and
  plays the phone against it with the app's own link code. `-Tls TLSv1.3` tests the newer encryption.
- `test/desk.ps1` – apps, windows and browser tabs, on a hidden desktop with an Edge profile of its own.
- `test/setup.ps1` – installs, updates and removes a test build, with folders and registry entries of its own.
- `test/on-phone.ps1` – runs the shrunk app code on a phone with USB debugging on: reading the picture and pairing.
- `test/ui.ps1` – uses the app on a phone like a hand would: taps, drags, swipes, turning. Build the test copy first
  with `phone/build.ps1 -Preview`. `-Only panels` runs one part, `-NoTabs` leaves out Edge, `-Pictures` keeps pictures
  of the screens. All of it takes about two minutes. It can run beside `desk.ps1`, but not beside `run.ps1`.
- `.tools/` – Java and Google's Android tools, used only by this project. Not in git.

## Shortcuts

"Shortcuts" in the PC program's window opens `%LOCALAPPDATA%\Red Deck\shortcuts.txt`, one tile per line:

    Name | https:// address | words in the tab's title, with commas between them

An installed app with exactly that name is opened instead of the page. A picture for a tile goes into the folder
`shortcuts` beside the file, named like the tile, such as `YouTube.ico`. Changes show on the phone within seconds.
An open page is recognised by its address once its tab was in view, and until then by its title. The address is read
from the browser's address bar, kept only in memory, and never leaves the PC.

## Security rules

- Every connection is TLS. The phone accepts only the certificate whose fingerprint was in the QR picture.
- A pairing code works once, for two minutes, and stops after three wrong tries.
- The PC keeps only a hash of each phone's key, in a file encrypted for this Windows account.
  The phone keeps its key encrypted with a key that stays in Android's key store.
- `hub.rs` (players), `desk.rs` (apps, windows, tabs, shortcuts) and `films.rs` hold every action a phone may do.
  Apps, windows, tabs, shortcuts and films are named only by an id from the last list the PC sent. Commands, file
  names, web addresses and free text are not among them.
- The magic remote (`hand.rs`) can click anything, so it is off until it is switched on in the PC program's window, and
  off again after "Forget phones". It has no text and no key but Ctrl while it zooms, and Windows keeps it out of its administrator questions.
- The phone can lock the PC but not unlock it. That would need the Windows password kept here, and the phone would be
  the key to everything.
- Only the user of the PC writes shortcuts (`tiles.rs`). Only https:// addresses are opened, and the phone never gets them.
- Private browser windows (InPrivate, Incognito) send neither their tabs nor their title.
- Pictures of windows (`shots.rs`) are taken only while the phone shows that screen, are never written to a file by Red
  Deck, and leave the phone's memory with that screen. There are none of private windows, of browsers whose private
  windows cannot be told apart (all but Edge and Chrome), or of programs that forbid recording their window.
- Without the firewall rule the program listens only on this PC itself (enough for a USB cable).
  "Allow on Wi-Fi" adds a rule for this one program file and devices on the same network.
- VLC's remote control is bound to this PC and has a random password. The settings from before are
  kept as `vlcrc.before-red-deck`.

## How things work

- VLC is linked by itself: the program turns on VLC's own web interface in its settings file. A VLC that was open
  before that has only play, previous, next and volume until it is started again.
- Tabs are read the way a screen reader does it, so no browser extension is needed. Nothing is read unless the phone
  shows that screen, and never the web page itself.
- The icon is drawn in `pc/build.rs` (for the program file) and `phone/res/drawable/icon_front.xml`, in the same units.
- Film pictures are made once by a hidden VLC at the lowest priority and kept in `%LOCALAPPDATA%\Red Deck\pictures`.
  Up to six moments of a film are compared (`still.rs`): light, contrast, and whether there is a face, which Windows finds
  on this PC. A poster.jpg, folder.jpg or cover.jpg beside a film goes first. Where the face is stands in the JPEG's
  comment, so that no card cuts it off.
  This waits while VLC plays or while less than 330 MB (4K) or 160 MB of memory are free.

## Parts by others

- Outfit (letters), SIL Open Font License, see `phone/assets/outfit-licence.txt`
- Material icons by Google and ZXing (reads the QR picture), Apache License 2.0

## Later stages

Claude alerts, a screen for code, more tests
