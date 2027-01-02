# Changelog

What came with every version. Click a version to unfold it.

<details open>
<summary><b>0.6.13 Beta (4R0S06.13)</b></summary>

**Jellyfin and Emby**
- Fixed: after pressing "Sign in all devices" you could end up signed out everywhere. That button is gone
- Every device now has its own sign-in. It stays on the device and counts for all its profiles. The account only knows which servers there are
- Devices that got their sign-in from another one ask for it once. If the server allows Quick Connect, no password is needed: choose "With a code" on the new device and type the code on one that is signed in

**Games**
- Fixed: on the phone page, switches covered the symbols of the game types
- Fixed: the fat bomb looked squashed on the phone

**The page with the sources, on all devices**
- Rebuilt on Windows and TV: the title on top, the sources below over the whole width, two beside each other. The picture quality stands in front
- The top tells what it is: logo, episode, rating, year, length, age, genres and what it is about
- One line with all sources, centred. On Windows and the phone a small circle shows which are still looking
- "More sources" folds away again with one press
- Notes without a video come last
- Order, names and pins now reach every device also when a collection has changed its name or two share one
- When you put the sources in order, each one says where it is from, also when two share a name

</details>

<details>
<summary><b>0.6.12 Beta (4R0S06.12)</b></summary>

**Jellyfin and Emby**
- New: "Sign in all devices". One press at the server, and every device of your account is signed in without a password. Those already signed in keep theirs
- A sign-in that still works is no longer lost when the account holds an old one: every device remembers its earlier sign-ins, over restarts and updates too, and finds its way back to the right one by itself
- A library that is closed to you no longer counts as a sign-in that ran out

**Carry on watching on any device**
- Where you are in a film or series reaches your other devices in seconds instead of minutes: saved every 30 seconds while you watch, looked up every 20 seconds and at once when you open a title
- Now also for titles opened straight from Jellyfin or Emby
- Without a connection the place is sent later

**TV**
- Smaller, more compact settings: more lines at once, on small screens too
- All windows a little smaller. The buttons are always in full view when signing in to a server
- The order of the catalogs set on the PC now also arrives when a row of your own server is hidden on the TV, or the TV followed the order of the add-ons

**Player**
- Fixed on Windows: sources, episodes and stream info were missing from the bar or did nothing
- New on Windows: the episodes open as a slim row above the buttons, like sound and subtitles. For films it holds the other parts and similar films
- On pause the logo, title and episode show small at the top left and the picture stays free. One button on Windows switches it on and off
- The list of episodes is there for every series, also when you carry on watching

**Sources**
- Every collection is asked on its own: a large one no longer takes the room of the next, and pinned ones are always asked as a whole

**Games**
- Better known questions in the rounds to listen to, and no more file names as answers
- Whoever leads the game now picks the host and the voice on the phone too

**Posters**
- Title, year, service and rating stand centred under the picture
- Titles without a picture now get the ordinary poster, also when a poster service fails
- PC: no more quotation marks around some buttons in German

</details>

<details>
<summary><b>0.6.11 Beta (4R0S06.11)</b></summary>

**Start page**
- Choose a streaming service and sort it: trending, new or most popular, films and series each on their own. For every service
- The service and the rating stand under the poster instead of on it
- The bar with the services takes the whole width
- The big picture at the top is sharp: the large version instead of the small one catalogs often name, and the proper wide picture instead of a blown-up poster

**Statistics**
- New on Windows: how long, how many films, episodes and series, what most of all and which genres. Settings > Statistics
- TV and phone already had them, now they are easier to find in the settings, under the profile

**Games**
- 840 new quiz questions (German): myths, art, video games, music, films, geography, holidays and general knowledge, each with something worth knowing about the answer
- A leaderboard for every game: on its page and at the end, the same on all your devices
- The song round gives you ten seconds instead of three, and every song question enough time. Songs can also come from your own Navidrome, and on Windows from your own MP3 folders
- The hosts speak more calmly, with pauses, and not every sentence at the same pace

**Radio**
- Stations from all over the world by country, kind and name. What you mark is on every device of your account
- The station that is on shows the song it is playing

**Live TV**
- A search stays in the open list or group, one tap searches all channels
- TV: when the hardware video decoder stops, it is started again instead of switching to the slow one
- Windows: after the internet was gone, the channel is back as soon as it returns
- Phone: very large programme guides hardly need memory any more and no longer close the app

**Sign-ins**
- Signing in to Jellyfin or Emby once is enough: every profile and device of the account takes it over, and a refused sign-in never comes back. On TV there is "From my account" and "Show password"

**Keyboard on TV**
- Smaller and tidier, so more of the results stay visible
- Arrows through the text: press up until the line with your text is marked, then left and right go letter by letter and you only correct the wrong one. There are two arrow keys as well, also in the music search

**Steadier and safer**
- Windows: a new video engine (mpv 0.42 with current FFmpeg) that closes several security holes. Every new version is tested with sample videos before a release
- Windows: when the controls over the video crash, they come back by themselves and the film keeps playing
- Windows and phone: when a source only sends a short error clip instead of the film, the next one is used
- TV: when a film stands still although enough is loaded, playback starts again at the same place
- TV and phone: a slow clean-up step of Android no longer closes the app
- TV: catalogs no longer ask for a failed page again and again. OneTube plays the original sound instead of an AI dub
- Logos and icons are sharp at any size
- Windows: a provider that lists a channel or a show twice no longer ends Live TV or the calendar
- TV and phone: a programme with a wrong end time no longer ends the player

</details>

<details>
<summary><b>0.6.10 Beta (4R0S06.10)</b></summary>

**One look**
- 4R0S everywhere, in graphite: the app icons, the tile on the TV, the picture at the start, the Windows installer and the name on every device
- Headings, menus and buttons use the letters of the logo, everything you read longer stays as readable as before

**Franchises**
- Put them in your own order and choose which ones are shown. The order is the same on all your devices, and every profile has its own

**Live TV**
- Adding a source: a server alone is known as a login, and the app asks for name and password. Logins are found however they are written, even as two words beside three addresses. Of several servers the one that answers is taken
- On Windows and the phone, one tap corrects the kind should it ever be wrong

**And**
- Jellyfin: sign in again on one device and all others take it over by themselves. Before, a device could replace the new sign-in with its old one
- TV: a single refusal by the server no longer signs you out, and if it does happen, everything stays on the device
- Streaming services: all signs in one colour and one style
- Continue watching shows on every device how many episodes are left
- "Only this device decides" leaves the start page alone: every profile sorts its own, on any device
- Quiz: the rounds from your own library show in percent how far they are and name the server that does not answer, and why. Looking for them is much easier on the server
- Live TV on Windows: a mistake in the background no longer takes the app down, and after a serious one it opens itself again
- The quiz reads your own library artist by artist, however large it is, and can start with the first ones
- When a web page comes instead of a channel list, the app says which one
- Live TV on Windows opens the last channel on the page instead of full screen, and large lists no longer hold up switching
- Quiz: many more jokes and lines. The hosts react to what is happening, talk to each other, and after the podium there are statistics
- Live TV on Windows: a source that does not answer no longer makes all others load again every time you open the page

</details>

<details>
<summary><b>0.6.9 Beta (4R0S06.9)</b></summary>

**Start page**
- A bar with the streaming services of your country under the big picture. Choose one and see its films and series. Switch the bar off, pick the services and their order in the settings. Needs your TMDB key
- Franchises on Windows and the phone look and work like on TV: a card in the franchise's own colour with its emblem, and a road map where every title you watch unlocks the next. Progress, chapters, characters you have met, and the order to watch in. Franchises you put together yourself get exactly the same
- The big picture at the top now mixes all catalogs there is room for, not only the first two. Which ones is up to you in the settings of the home page

**Live TV**
- Lists on servers that send you from http to https keep their login. Before, the provider's web page came instead of the list
- Windows no longer asks a server for a web page first
- The arrow beside a source reads only that source, however old the others are
- "Keep the channel running?" on Windows is dark like everything else

**Quiz**
- Two new hosts: Graf Ego von Eigenlob and Victoria von Obenherab. Choose one of them, or both taking turns, when people come in
- New, natural voices, ten to choose from. Windows fetches them by itself, TVs and phones when you choose a host; a device that is too slow for them keeps its own voice
- Jokes in between, good ones and bad ones
- Rounds from your own library always have their place: playable, being read, or with the reason why not. What was found once is there at once the next time

</details>

<details>
<summary><b>0.6.8 Beta (4R0S06.8)</b></summary>

- Signed out on Windows or the phone? The app now says so and asks you to sign in again. Everything on the device stays. Before, it carried on as if nothing had happened, without keeping your devices in step
- Settings, Account has a "Sign in" button for that
- "Use my setup for everybody" and "Only this device decides" say plainly when a sign-in is missing
- On posters the rating stands on the right now, the streaming service stays on the left

</details>

<details>
<summary><b>0.6.7 Beta (4R0S06.7)</b></summary>

**All your devices**
- "Only this device decides": one switch, and sources, order, start page, plugins and Live TV come from this device only. No other one can write over them. Favorites, history and sign-ins stay with everyone
- The sign-in on Windows has a place of its own. Another app built on the same code can no longer sign you out. Once after this update you may have to sign in again
- Should a sign-in ever be lost, everything stays on the device and nothing has to be read again

**Sources and plugins**
- Pinned sources really stand at the top
- Plugins work without a TMDB key too: the title's number comes from Wikidata
- Small TV sticks give slow plugins the time they need

**Live TV**
- Every login is a category of its own, with its number of channels. Favorites and recently watched stand above them
- A new link or TV guide reads only itself. Channels you have stay on screen
- Windows says beside every source what is going on: waiting, being read, how many channels, or in plain words what went wrong
- Lists that a server only gives to VLC or Kodi are read on every device. Everybody else gets the provider's web page at the same address
- Sports: choose which of your logins are searched for games
- Small TV sticks no longer run out of memory with many lists or while searching: your own channels, favorites and your language come first, and there is a limit for the rest

**TV as a receiver**
- Archi OS on a TV or stick shows up where Archi OS on Windows and the phone cast to, and in Windows under "Cast to Device". Same Wi-Fi, app open, nothing to set up. Can be switched off under About

**Home, search and library**
- Posters show the rating and the streaming service that has the title. Can be switched off. The services come from JustWatch by way of TMDB and need your TMDB key
- Discover mixes several catalogs
- On the TV, lists in the library stand side by side, and the choices of the search stand above the field

**Every device at its own pace**
- Windows and the phone find out how strong they are. Wherever the picture stutters, effects step back by themselves
- Settings on small TV sticks build a page only once the remote rests
- Buttons that are busy keep the remote where it is instead of letting it jump to the menu

**More**
- Requests carry the sign of Seerr
- "Discover" in the settings: eight short tours through what the app can do
- What is new after an update is told in your language
- Quiz: twelve more faces, and drawings of our own on the phone pages instead of emojis

</details>

<details>
<summary><b>0.6.6 Beta (4R0S06.6)</b></summary>

**Home and catalogs**
- Catalogs are grouped by add-on. One line opens, switches or moves all of them, or just one
- Franchises in the right order, now on Windows and on the phone too, and with franchises of your own
- "Use my setup for everybody": the main profile's catalogs and settings for all other profiles at once. Sign-ins, favorites and history stay with everyone
- Trailers play in your language where there is one

**Live TV**
- Opens straight on the channel you watched last, in full screen
- Windows asks whether a running channel should go on in a small window when you leave
- Favorites on the TV count from 1

**Android TV**
- A keyboard of its own for every text field. It can be switched off under About
- The app finds out how strong the device is and switches off what would slow it down. Every setting says what it does

**Requests**
- A title that was deleted from the server no longer counts as available
- Clear signs for requested, loading and available now instead of the bar

**Quiz**
- Duels in between: one against one, the last against the first, one against all, side against side, and plain luck
- Pranks for the phones of the others: fog, upside down, sticky buttons and more
- Voices on Windows: five to choose from, twelve characters that really sound different, and chance for both. A woman's voice brings a hostess
- The music can be heard on every phone, and the page says why there is no music
- Film questions use the German titles and ask about places, roles, years and directors, not only pictures
- The answer shows clearly what was right, who knew it and who did not
- Skipping takes more than half of the players
- The bomb flies on by itself, to anybody
- Fairer points: knowing counts more, luck less
- A bigger moment for the winner, and a new podium
- The phone page on TVs is the new one too

**All apps**
- Slimmer, calmer type everywhere
- On Windows the profiles no longer cover the menu

</details>

<details>
<summary><b>0.6.5 Beta (4R0S06.5)</b></summary>

**Games on the phone**
- New page for all games: one modern typeface, everything centered, more room between the buttons. "End round" is only in the break now, so nobody hits it by accident
- No answer chooses itself any more: a tap only counts once the new question is really there
- After a short drop-out the page comes back by itself and keeps your place. TV and phone keep their Wi-Fi awake while they host a game
- Every joker says what it does before you use it

**Quiz**
- The right answer stands out on the screen and on every phone, with a sentence about it worth knowing
- Everybody sees how fast they were, and the host talks about how you are really doing
- New: find the city on the map. The nearest pin wins
- New: a tournament for everybody, with two semi-finals and a final
- The bomb has a face and something to say
- Players stand at desks next to the host, with applause, drum rolls and much more varied music
- At the end: awards and numbers for the whole evening

**City, country, river**
- The letter rolls. Whoever has everything presses STOP: ten points more if all of it is right, ten less if not
- One category after the other is shown, and everybody votes for the best answer

**Scribble**
- Seven colors, an eraser, three pens, other words once per turn, a second letter as a hint. The others can cheer, and good drawings earn extra points

**Card game**
- Three house rules to switch on: the seven swaps hands, throwing in the same card, drawing until one fits

**Android TV**
- The side menu no longer grows for a moment when it opens or closes
- Settings are finer: smaller rows, thin lines, calmer colors

**All apps**
- One modern typeface everywhere
- Around 300 texts that were still English are now German

</details>

<details>
<summary><b>0.6.4 Beta (4R0S06.4)</b></summary>

**Quiz: how an evening runs**
- No game starts all of a sudden: every new one is announced with its name, its rule and a countdown
- A game lasts for several questions in a row instead of one, and the screen says which round it is
- All themes take turns. Geography no longer fills half of the evening
- Sorting, matching and "what does not belong" are harder, and there are many more of them
- The code for coming back is always on the screen: small in the corner, big in the break

**Quiz: buzzer**
- Read first, then press: whoever presses before it turns green is locked for this question and loses points
- Whoever had the word more often than the others waits a moment, so everybody gets a turn

**Quiz: rounds from your own library**
- Every piece is on the device before it is asked. One that does not arrive is replaced without anybody noticing
- Only titles nearly everybody knows, under their proper names, never file names
- A piece starts together with the clock and no longer stops halfway

**Quiz: the host**
- He talks to those who were wrong in front of everybody, one after the other, instead of writing to their phones
- New level above "Devastating", for friends who want it really rude

**Phone as remote control**
- PC and TV: whoever leads a game gets from the game to the remote control and back with one tap

**Sport**
- PC: when a channel hangs, only the same channel from elsewhere or one that surely shows this game takes over. Otherwise you choose
- PC: a game of another sport between the same two teams is never offered
- All apps: German channels are found among the German ones, whatever group a playlist puts them into
- PC: the page scrolls with the touchpad over the picture too, and the player's bar goes away by itself

**Sources and Home**
- Order and names of the sources are the same on all devices, also with two add-ons of the same name
- TV: Home starts with the first six catalogs, "More categories" brings four more. Weak sticks start with four
- TV: weak sticks free the memory of the posters when a film starts
- PC and phone: Home no longer works through every catalog again on each change, which could make it freeze
- PC and phone: search shows its results in lines below each other
- PC and phone: an add-on that is moved stays in sight

</details>

<details>
<summary><b>0.6.3 Beta (4R0S06.3)</b></summary>

**Jellyfin**
- A device keeps the name it signed in with. Strict servers no longer refuse it, and it takes only one place
- New: sign in with a code. The TV shows six digits, a phone or PC that is already signed in lets it in, no password needed. The server has to allow Quick Connect
- When a server refuses a sign-in, the app names all the reasons it can have, and points out a space around the password

**Phone keyboard**
- TV: the field on the phone empties when another field is chosen on the TV, so a name never slips into the password

</details>

<details>
<summary><b>0.6.2 Beta (4R0S06.2)</b></summary>

4R0S is a beta again: the first stable version will be 4R0S 1.0.0.

**Every poster finds every source**
- Each title now has a pass of its own: all its numbers and its names in German, English and the original. Whatever catalogue or language a poster comes from, add-ons and servers are asked with what they understand
- What was found is kept on the device, so the next time is instant
- Slow add-ons get more time instead of being dropped

**Live TV on Fire TV and small televisions**
- TV: lists with far more than 15,000 channels are cut down on televisions with little memory: your favorites, recent channels and own groups stay, then your language, then the first ones. Bigger devices keep everything
- TV: starts saving memory much earlier, so a channel that hangs no longer takes the whole app with it
- TV: changing to the backup channel no longer goes through every list first

**Home**
- PC and phone: the first six rows load by themselves, "Show more categories" brings four more each time, so Home starts lighter
- PC and phone: up to six catalogs for the big picture on top
- TV: the tile of the app says 4R0S
- TV: the side menu closes without growing first

**Search and sources**
- TV: results stand below each other and fit the screen, first two lines of films and two of series, more on demand
- PC and phone: refresh and order stand in front of "All"
- The order of the sources no longer lists add-ons that only bring sports or channels
- PC and phone: a profile that uses the main profile's add-ons no longer shows arrows that do nothing, but says why

**Jellyfin and Emby**
- Signing in on one device no longer ends the sign-in on the others. Update all your devices, then sign in once more

**Old sticks**
- TV: on devices with 1 GB nothing runs in the background any more, neither after switching on nor beside the open page
- TV: when the app breaks down twice right after opening, it starts in this calm mode by itself on every device

</details>

<details>
<summary><b>0.6.1 (4R0S06.1)</b></summary>

**Sources**
- No matter which catalogue a poster comes from: when its number is unknown to the add-ons, the title is found by name and year and asked for by the right one
- The very frequent exchange between devices is taken back: it got in the way of the servers, sources disappeared while they were being asked

</details>

<details>
<summary><b>0.6.0 (4R0S06)</b></summary>

**Sources**
- Titles from the search are now asked for by the number the add-ons understand. Before, some of them showed no source at all
- "Nothing found" is not remembered any more: opening the page again asks again

**Player**
- TV: one player for everything. What it cannot play, another built-in engine takes over by itself at the same place, also when only the picture or only the sound is missing

**Live TV**
- TV: favorites stay visible even while the lists are loading or a provider answers with only half of them
- TV: televisions with little memory load the channel lists only when they are needed

**Search**
- Starts with films and series; channels have an area of their own
- Fewer results that only sound alike

**Quiz**
- Seven different finales, none comes twice before all have been played
- The winner gets the whole screen
- Sorting, matching and picking stay for several rounds

**Requests**
- A short reminder before every request, and two series a month for everybody who does not run the server

**Between your devices**
- Changes reach the other devices much sooner, settings included, without restarting the app

</details>

<details>
<summary><b>0.5.2 Beta (4R0S05.2)</b></summary>

**Your own server**
- A film or series that was only just requested appears as a source as soon as the server has it. Until now "not there" was remembered for up to an hour, or until the app was restarted
- The same series from two catalogues now finds the server from both: the different numbers of a title are brought together, also without a key of your own
- One library that does not answer no longer hides what the others have
- What lies in the library still opens after a server was removed and added again
- A series opened from the server shows all its seasons, not only those the server has

**Films and series**
- An add-on that hangs no longer holds up the page of a film: after two seconds the next one is asked as well, and whoever answers first wins
- TV: when a video does not run, the other player takes over by itself and goes on at the same place

**Search**
- After Enter the first card is selected, not one in the middle of the row
- When enough titles hold the words, everything that only sounds alike stays out

**Phone as a keyboard for the TV**
- Rewritten: what is typed arrives at once and in one piece, no more doubled words

**Quiz**
- The QR code no longer covers questions and answers: it is there between the rounds and in the break when a phone is missing
- The next round waits until the host has finished his sentence, and he no longer starts a new one just before it
- Between the rounds the curtain falls, so that everybody sees that something new begins
- The bomb burns between 8 and 45 seconds, purely by chance and never the same time twice in a row
- Rounds from your own library are there at once from the second start on, and a busy server is asked again
- Rounds from your own library: no more titles in foreign alphabets or garbled signs, no English stories

</details>

<details>
<summary><b>0.5.1 Beta (4R0S05.1)</b></summary>

**Quiz**
- Rounds from your own library now also work with very large collections, and there are two games of their own on the games page as soon as the library answers
- Far more kinds of questions there: close-ups, stories, directors, cast, roles, years
- The question fills the screen, the host stands in the middle. Everybody sees the points of all on the phone
- Whoever leads can choose another game on the phone
- "End round" is small and out of the way of the answers
- The host on Windows: another sound, seven ways of speaking to choose from, and you can see when his voice is ready
- The bomb round has many more lines
- Alucard knows less by default, and how good he is can be chosen

**Archi stapelt hoch**
- Tips on what fits can be turned off

**Android TV**
- The side menu no longer seems to grow when it closes

**Windows**
- Plain pictures in the installer

</details>

<details>
<summary><b>0.5.0 Beta (4R0S05)</b></summary>

**Quiz**
- 36 themes instead of 10, with over 2,300 questions built in and new ones from the internet
- Rounds from your own media library, if you have connected one. The app brings no media itself, and without such a library these rounds do not exist
- Buzzer: the tap that hits the buzzer no longer chooses an answer by accident
- iPhones: a note on what is different there, and light and sound where other phones vibrate
- Scribble in the dark: Alucard draws too, and with four players it is two against two

**Search**
- Two wheels for the years, genres and catalogs to choose from, and films, series and channels kept strictly apart
- Faster: only what fits is asked, and what was already answered comes at once
- Actors and directors open their films, also without TMDB

**Android TV**
- Your own franchises: type a name, take out what does not belong, done
- New tile: the 4 in the middle, readable in every shape
- "4RCHI0S Live TV" for the Live TV key of the remote: straight to Live TV with the last profile
- The side menu keeps its size, and the sports cards carry the colours of the teams
- Favourites sort themselves from the menu of a list, and every source shows how many hits it has

**Windows**
- The host has a real German voice now. It is fetched once when the quiz is opened (about 100 MB) and then works without the internet
- The search finds the channels of your playlists too
- Favourites: type the number a channel should have
- The icons in the settings stand in one line

</details>

<details>
<summary><b>0.4.14 Beta</b></summary>

**Everywhere**
- New player, the same on TV, phone and computer: light glass with gently rounded corners and one bar at the bottom. Subtitles and audio come first, everything else waits behind the arrow
- New logo and app icon: plain and elegant in black and greys, the same on every device
- Two plugins with the same name can now be moved, pinned and renamed one by one, and both appear on the TV
- Sources: the pinned ones come first, each says how many links it has, and "more sources" stands at the end. On the computer all of them are in view
- Auto optimization, Minimal, Balanced and Maximum: chosen for each device on its own, and always marked clearly
- The games turn like a wheel, the chosen one is the largest
- The same row from two add-ons is shown only once, both add-ons stay on

**Android TV**
- Updates on TVs with little storage: the update is installed while it loads and no longer lies on the storage twice. This helps from the next update on
- Missing favourites: the lists they belong to are loaded again by themselves, and there is a button for it in the Live TV settings
- Curio rows can be hidden from the start page
- The trailer starts with sound after a few seconds on a title
- The clock is easier to read on bright pictures

**Windows**
- Favourites sort themselves: best picture first, known channels at the top, doubles at the end

**Windows and phone**
- Every catalog chosen for the hero gets its share

</details>

<details>
<summary><b>0.4.13 Beta</b></summary>

**Quiz**
- Longer rounds and finales, harder questions, and finales made only of quiz questions. New: the crown hunt, and boxes that only the first right answer opens
- Every round has its own colours and its own music, without gaps, and faster when time runs out
- The host has far more to say, repeats himself less and shortens the waits
- Phone: larger answers, points and pause always at the top, right and wrong clearly marked, jokers you can't miss
- The bomb flies to a random player and asks far less maths. Matching works on every phone again, estimates show their unit

**Android TV**
- Updates: the download always shows its progress, a check no longer interrupts it, and the app says how long the restart can take
- The side menu fades without changing its size
- The code for the phone sits at the end of the settings list and leaves the pages their room
- Favourites also show when their group is filtered out

**Phone**
- Request progress and playlist button no longer cover "Play"

**Windows**
- Stop works in Sports
- A renamed group gets its original name back with one click
- Tidier icons in the settings

**Everywhere**
- A pin in the list of sources keeps chosen sources always visible, on all devices

</details>

<details>
<summary><b>0.4.12 Beta</b></summary>

**Sound**
- On the TV, films with Dolby or DTS have sound everywhere: the app converts it itself. With an amplifier or soundbar that plays Atmos or DTS, a switch hands it on unchanged.
- The PC app never starts silent any more.

**Jellyfin, Emby and other servers**
- They are asked first, and everything else leaves them the line for a moment.
- A title found once is found again without any search, also after a restart. Series are looked up as soon as their page opens.
- The other sources load only when you ask for more.

**Games**
- Die Arch-i-Karte works again: the page on the phones stayed blank after scanning the code.
- One profile per person: a phone that is not recognised, like an iPhone that forgets who it is, shows everybody who has played before, and one tap brings the profile back. Whoever wants to can protect theirs with four digits.
- Quiz: more time to see what was right and what was wrong, little breaks with something to laugh about, and five new rounds: puzzles, a stage for somebody brave, against the current, catching up, all or nothing. Everything is on from the start, there is music throughout, and the host repeats himself less.
- Buzzer rounds are harder: a wrong answer costs 800 points and the next question too.
- Stadt, Land, Alucard: words are looked up first, and only what is in doubt goes to the others, one after the other, saying what it is about.
- Archi stapelt hoch: a tidier page on the phone, and cards lie down by themselves or by hand.
- Wer lügt, gewinnt: every answer is written the same way, so nobody is given away by their spelling.
- Drawing needs three people now, minigolf is gone, and leaving a game leads back to where it was in the row.

**Player and home, PC**
- Subtitles and sound stand right beside play; size, bold and colour of the subtitles are one tap away. What is rarely used waits behind the three dots.

**Everywhere**
- Continue watching looks the same on every device, and the time left stands beside the progress bar.

**TV**
- The menu is part of the page now, no black box on top of it, and it no longer changes its size when you choose something.
- An update shows how far it is, while downloading and while installing.
- On the page of a title the remote always gets back up, also after a lot of scrolling.

**PC**
- The menu no longer twitches when a section opens.

**Clocks**
- Alucard asleep: he hangs upside down, day and night.

</details>

<details>
<summary><b>0.4.11 Beta</b></summary>

**Jellyfin**
- A source no longer disappears when the account syncs at the same moment, or when the server is slow for once: it is asked again, and what it had last stays.
- Found faster: the app asks your servers right away instead of waiting for TMDB first, and all servers at the same time.
- The language no longer matters: a film the server keeps under its English name is found from its German title too, by its year and ids, without reading the whole library first.
- On the TV, sound that stops while the picture goes on is noticed and opened again by itself.
- Films without any ids on the server are found by name and year.

**Sources**
- Your media servers and the first sources in your order load first, five in all. "+ more sources" fetches the rest; when the first ones have nothing, that happens by itself.
- Sources for live sports and channels are no longer listed for films and series.
- The order and names of your sources belong to the account now: arrange them once and it is the same in every profile on every device.
- Plugins switched on another device are switched on the PC and the phone too, even when that news arrives right at the start.

**Quiz**
- New buzzer rounds: a big buzzer on every phone. The first one answers alone; a wrong answer costs points and locks you out until the next question.
- Jokers, with or without: everybody is dealt two of six on the phone (50:50, throw somebody out, double, second chance, spy, pickpocket).
- Every new kind of game is explained first and starts when everybody has tapped "Got it".
- The bomb has a round of its own halfway through: three bombs, and you choose who gets it or leave it to chance.
- Harder tasks for the bomb, and closer calls in higher or lower.
- The finale is about questions now: you see the topic, stake your points and answer. The castle nobody understood is no longer drawn.
- The host repeats himself far less.

**Updates**
- All apps look for a new version every hour while they are open, not only when they start.
- The message is a card of its own with a slim progress line.
- On the PC an update installs itself without a wizard and opens the app again.

**PC**
- A picture greets you right after the double click, and from the second start on the window opens faster: the list of classes Java keeps for that was never written before.
- With the menu open, the clock and the day are one card in the colour of the clock, and nothing is shown twice.

**TV**
- All nineteen clocks of the PC are on the TV as well: digital, neon, blood moon, hourglass, cockpit, movie, sports, comic, anime and more.
- The code for typing with the phone stands above every window now, and the phone has a key that deletes single letters.
- Channel search says that it is searching until the results are there.

</details>

<details>
<summary><b>0.4.10 Beta</b></summary>

**Live TV**
- Favorites far down in very long add-on lists are found now: the apps stopped reading a list at 30,000 channels, now at 80,000.
- On the phone, the channel list you already had is there at once and is renewed in the background, even after a load that broke off.
- The small player on the phone tries a channel twice more, also in its other form, before it gives up.

**Phone**
- One bar at the bottom for every profile, with the same buttons: solid with round shoulders, words under the icons and a filled pill behind the chosen one.
- What scrolls by at the top stays behind the clock instead of in between.

**Everywhere**
- Alucard's hands on the profile picture are much smaller.

</details>

<details>
<summary><b>0.4.9 Beta</b></summary>

**One account, the same everywhere**
- Playlists, guides and add-on lists belong to the account now: every profile and every device has the same ones, down to the logins. Lists that only one profile had are kept and shared.
- Sync for Live TV is on by itself, looks every ten minutes and whenever the app comes back, and fills in whatever is missing.
- Sign in to Seerr or enter your TMDB key once; it is there on every device and in every profile. Jellyfin already was, for each server you add.
- Plugins you switch on or off in the main profile are switched the same way everywhere, and the colors a profile chooses come along to every device.
- Favorites from add-on lists starred on the PC were missing on the TV and the phone. They show up now, and stars from two devices are put together instead of replacing each other.

**Jellyfin**
- The app asks your servers as soon as you open a title, so the source is ready when you press Play.

**TV**
- Leaving Live TV with a channel on asks whether it goes on in a small window or stops.
- While the phone is your keyboard, the TV's own keyboard stays out of the way.
- The code in the settings is small and quiet now.
- A tile of its own on the home screen of Fire TV and Android TV, without grey bars at the sides.

**Phone**
- A plain bar at the bottom, no glass. The start page loads its big pictures in the size of the screen and rebuilds itself far less often.

**PC**
- Games are chosen with a click or the mouse wheel; the row no longer slides away under the pointer.
- The side menu opens faster and shows where the pointer is. Every clock fits over the profile picture.
- Settings pages all have the same width and stand in the middle.

**Everywhere**
- Alucard holds the chosen profile's picture from above, right in the middle.
- After an update the app opens again by itself where the system allows it.

</details>

<details>
<summary><b>0.4.8 Beta</b></summary>

**Quiz & games**
- Every game now has its own world: the background changes with the game.
- Archi's Quiz Time has its team behind it — the showman on his throne, with Alucard watching from a huge painting.
- All 24 players have their own drawn picture instead of an emoji, on the phone and on the big screen.
- Up to 4 teams, wild special rounds (trap, pot, bounty, duel, last one standing), a harsher tone with big personal jabs on your phone.
- The quiz waits at most 10 seconds for a missing phone when at least three are in; the crash when the last player left is gone.

**Live TV**
- Several logins of the same provider count as one list: if one drops or is blocked, another takes over by itself. The TV checks a live game's best channels while the highlight rests on it, so the first click opens one that works.
- A channel that keeps freezing for five seconds (or three times in 90 seconds) makes way for the same station from elsewhere; after a few hops in a row it waits longer, since then it is the connection at home.
- Playlists with the login written into the address (as Kodi takes them) work now, and that login never leaks into a report or on to another server.
- On the phone, Live TV is reordered: a search that looks through all channels and shows, and clear buttons for Favorites, All, Groups and Recently watched.

**Jellyfin & requests**
- New films on Jellyfin show up after about ten minutes, and there is a clear message when every place on the server is taken.
- A request shows how far it is and how long it still takes, under "My requests", with a note when something is ready.

**Phone as remote**
- For the TV and the PC, with a keyboard; at a text field on the TV the code comes by itself. A QR code in the TV settings leads to adding sources and arranging the start page from the phone, with help and error hints.

**PC**
- "To the TV" over HDMI, Miracast or a TV browser; starts faster, opens only once, with the settings tidied.
- The clock can sit at the top, at the bottom or be hidden, and there are many new faces to choose from.

</details>

<details>
<summary><b>0.4.7 Beta</b></summary>

**Jellyfin**
- Jellyfin shows up as a source even when the server knows the film by another name and there is no TMDB key.

**TV**
- The side menu has one size: clock and options are no longer bigger than the rest. With the menu at the top, the page moves down instead of showing behind it.
- A TMDB key of your own can be typed in: settings, TMDB. It counts for every profile on the device.
- On Fire TV the app no longer wakes up in the background.
- The new icon really is the new icon now.

**App icon**
- Four to choose from: Alucard with 4RCHI0S, Alucard alone, 4RCHI0S alone, or the 4.


**Library on the TV**
- Lists of your own: as many as you like, each profile for itself. Library, "Manage lists" makes them; hold OK on a title, or on the library button of its page, to put it into them. They stay on this device for now.

**Seerr**
- Signed in once in the main profile is enough for every profile on the device. A profile can still use its own.


**Settings**
- Windows: "Check for updates" is right in the list on the left.
- "System" is always last, and "Media" is now called "Sources & Playback" (on TV: "Movies & Series").

**Seerr**
- Requesting films and series works without a TMDB key of your own: Seerr itself is asked for the title.

**Plugins**
- The address of every plugin list is shown, and can be copied on Windows and the phone.
- Plugin lists fold up and unfold.

</details>

<details>
<summary><b>New since 0.4.0</b></summary>

**Channels on the home page**
- One switch hides or shows the channel row, for each profile on its own: in the home page settings, and right at the row (on TV: hold OK on a channel).

**Add-ons for the whole family**
- New profiles use the main profile's add-ons from the start.
- The main profile decides who gets them ("Share your add-ons") and can switch single add-ons on or off for each profile. Switching one off for yourself leaves it on for the others.

**Softer change of profile**
- The chosen profile fades in, and the home page only appears once it is ready. On the phone the work no longer holds up the picture.
- On TV, changing to a profile with the same language no longer restarts the whole page.

**Channels after an update (Windows)**
- Saved channels appear at once. Only sources that really changed are read again, and the app checks quietly in the background.

**Catalogs**
- Mark several rows and move them to the top or the end, hide them or remove them in one go.
- Removed catalogs are gone from the home page, the search and the categories. A list brings them back. Every device and profile decides for itself.

**Deleting an add-on in the main profile**
- The app asks whether it goes for everybody or who may keep it.

**New app icon:** Alucard holding on to 4RCHI0S.

</details>
