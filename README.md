# Red Deck

An old Android phone as a control deck for a Windows PC. Four screens, and a TV mode:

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
- **TV mode** - the monitor becomes a TV, and the phone its remote. The home page shows a large picture of the
  chosen film over rows of cards: what was begun, the services (Hotstar, Prime Video, Netflix, YouTube), what is new,
  film sets and all films. OK opens a film's page or a set, Play starts a film at once. Films play in VLC, and the phone
  then has a time line, volume, subtitles with their timing, and audio. Services are their websites in a full-screen
  window of their own, larger than on a desk; the arrows move a white frame through them. The remote has three ways:
  arrows, a touchpad, and pointing with the phone, which moves a large pointer: a tap clicks, a slide scrolls, a
  resting thumb holds it still. While a film of a service runs the arrows are the film's: left and right go back and
  on, OK pauses, keys for ten seconds back and on work in all three ways, up and down bring its buttons, and a list such as the subtitles opens with OK and closes with Back.
  OK on a text box brings the phone's keyboard, with a row of figures, for searches and the first sign-in.

While something plays it is on the phone's **lock screen** too, with pause, ten seconds back or on, and the phone's volume
keys. It goes ten minutes after a pause, or when the app is closed. On a charger the phone goes **dark** after a minute
and a half without a touch, and shows only the time and what plays.

- `pc/` – the PC program, Rust. Build: `cargo build --release` in `pc`.
- `phone/` – the phone app, plain Java, Android 9 or newer. Build: `phone/build.ps1`.

`RedDeck.exe --install` (or "Install on this PC" in its window) puts the program in `%LOCALAPPDATA%\Programs\Red Deck`,
with a Start menu entry and starting with Windows, or updates an installed one. Windows' list of apps removes it again,
with its settings, its firewall rule and its change to VLC.

- `test/run.ps1` – runs the PC program on a hidden desktop with its own VLC and a silent player, and
  plays the phone against it with the app's own link code. `-Tls TLSv1.3` tests the newer encryption.
- `test/desk.ps1` – apps, windows and browser tabs, on a hidden desktop with an Edge profile of its own.
- `test/tv.ps1` – TV mode on a hidden desktop, with a page of its own (`test/service.html`) instead of the real services.
- `test/setup.ps1` – installs, updates and removes a test build, with folders and registry entries of its own.
- `test/on-phone.ps1` – runs the shrunk app code on a phone with USB debugging on: reading the picture and pairing.
- `test/ui.ps1` – uses the app on a phone like a hand would: taps, drags, swipes, turning. Build the test copy first
  with `phone/build.ps1 -Preview`. `-Only panels` runs one part, `-NoTabs` leaves out Edge, `-Pictures` keeps pictures
  of the screens. All of it takes a few minutes. It can run beside `desk.ps1`, but not beside `run.ps1`.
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
  names and web addresses are not among them.
- Text from the phone (`tv.rs`, `typed`) goes into one place only: the text box that is chosen in the service open in TV
  mode, never to Windows or another program. The PC gives each box a number, and text for another number is dropped, as
  is text longer than 200 letters or with control characters. It is not kept, logged or sent on; the PC tells the phone
  what stands in a search box, never what stands in any other. The phone's keyboard is asked not to learn from it, and
  the screen cannot be recorded while a password or a PIN is typed.
- The magic remote (`hand.rs`) can click anything, so it is off until it is switched on in the PC program's window, and
  off again after "Forget phones". It has no key but Ctrl while it zooms, and Windows keeps it out of its administrator questions.
- The phone can lock the PC but not unlock it. That would need the Windows password kept here, and the phone would be
  the key to everything.
- Only the user of the PC writes shortcuts (`tiles.rs`). Only https:// addresses are opened, and the phone never gets them.
- Private browser windows (InPrivate, Incognito) send neither their tabs nor their title.
- Pictures of windows (`shots.rs`) are taken only while the phone shows that screen, are never written to a file by Red
  Deck, and leave the phone's memory with that screen. There are none of private windows, of browsers whose private
  windows cannot be told apart (all but Edge and Chrome), or of programs that forbid recording their window.
- TV mode (`tv.rs`) runs in the browser part of Windows (WebView2) and opens no port. The phone sends one of fourteen keys, a
  volume from 0 to 100, the place of a service in a fixed list, or text as above.
  The home page comes out of the program itself and can load nothing else; it names films by their id and services by
  their place in a fixed list. Services see none of that: they get no messages, downloads, windows, camera or place,
  only encrypted pages, and a folder for sign-ins apart from the browser (`%LOCALAPPDATA%\Red Deck\tv`). The script
  for the arrows (`tv/arrows.js`) sends nothing anywhere; of its answer only a place to click, a few keys and
  the kind of a chosen text box count.
- Without the firewall rule the program listens only on this PC itself (enough for a USB cable).
  "Allow on Wi-Fi" adds a rule for this one program file and devices on the same network.
- VLC's remote control is bound to this PC and has a random password. The settings from before are
  kept as `vlcrc.before-red-deck`.

## How things work

- What moves by itself on the TV's home page is only ever moved, turned or faded, rests after three minutes without a
  key, and stops while a film or a service is open.
- TV mode shows a service only once its page has drawn something; until then its colour covers for it. The service that
  was left last sleeps, muted, so that it is there again at once. It is closed when less than 400 MB of memory are free,
  after 15 minutes, or when another one is opened.
- The TV's home page paints the large picture and the shade over it into one layer and only ever moves or fades
  what lies on it, so that weak graphics keep up at 2560 × 1440. Rows far away are taken off the page.
- While the phone shows a remote it asks Android to keep its Wi-Fi from resting between two presses. For the lock
  screen (`OnAir.java`) the link is kept while the app is not seen, but only while something plays or was paused less
  than ten minutes ago; else nothing of the app runs once it is left.
- VLC is linked by itself: the program turns on VLC's own web interface in its settings file. A VLC that was open
  before that has only play, previous, next and volume until it is started again.
- TV mode goes to a monitor beside the laptop's own screen if there is one. Its browser part runs only while it is open,
  and one service at a time. How sharp a service is, is up to the service.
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
