# Plan bis zur ersten stabilen Version

Alles, was abgemacht ist. Erst wenn hier alles abgehakt und geprüft ist, kommt **1.0**.
Überall gilt: PC, Android TV und Handy gleich, schlicht, flüssig, Texte auf Deutsch passend. Vorbild für das Aussehen ist der TV.

## Fertig, kommt mit 0.3.10
- [x] Guide am PC neu
- [x] Sport: immer heute, nach Sportarten und Ligen
- [x] Quiz: Sonderrunden kommen zufällig, Bombe auch als eigener Modus
- [x] Alucard: Installer, Anmeldung, Uhr am TV, leere Seiten
- [x] Sechs Uhren auch am TV
- [x] Jellyfin: eigener Stand je Profil bei gemeinsamem Zugang
- [x] Favoriten je Profil: eigene anlegen oder vom ersten Profil übernehmen, alle entfernen
- [x] Live-TV-Quellen: ein Feld erkennt M3U, Xtream und Stalker (PC, Handy)
- [x] Plugins zeigen jede Quelle, auch gleiche
- [x] Add-ons und Plugins als schlanke Zeilen (PC, Handy)

## In Arbeit
- [x] Reihenfolge gemischt (Add-ons, Plugins, Jellyfin) und umbenennen (PC, Handy, TV)

## Noch offen
### Quellen und Live TV
- [x] Live-TV-Quellen am TV: dasselbe eine Feld
- [x] Mehrere Sender zusammen verschieben am PC und Handy
- [x] Vorgänger und Fortsetzung als Knöpfe auf der Detailseite (PC, Handy, TV)
- [x] Filmreihen in richtiger Reihenfolge (PC, Handy, TV)
- [x] Seerr: Anfrage-Knopf bei Filmen und Serien, die auf Jellyfin fehlen (PC, Handy, TV)
- [x] Ein Schalter: Add-ons und Plugins vom Hauptprofil übernehmen, geschützt mit dessen PIN
- [x] Jellyfin und Emby vom Hauptprofil sind in jedem Profil von selbst da, gesehen wird getrennt gemerkt
- [ ] Seerr: Liste „Meine Wünsche“

### Stabilität und Sicherheit (Recherche vom 27.12.2026)
- [x] Live TV: nach einem Netzausfall sofort weiter (TV, Handy), geduldiger wiederholen, am PC frischer Link
- [x] PC: Zugangsdaten der Live-TV-Quellen verschlüsselt
- [ ] TV: Abspieler Media3 von 1.8.0 auf 1.11.x (erkennt hängende Sender selbst), einzeln und mit Tests
- [ ] TV: OkHttp 4.12 auf 5.x (IPv4 und IPv6 gleichzeitig, eingebautes sicheres DNS)
- [ ] TV: Schlüssel und Anmeldungen (Trakt, Debrid, MDBList) mit Tink verschlüsseln
- [x] Sender-Gedächtnis: beim Ausweichen zuerst die Kopie, die zuletzt gut lief (Filme bewusst nicht: dort zählt die eigene Reihenfolge)
- [x] PC: toter Sender wechselt nach drei Ausfällen von selbst
- [x] Abgleich: Änderungen während des Abgleichs gehen gleich mit, Gelöschtes bleibt gelöscht
- [x] TV: Handy-Seiten nur mit dem Code vom Bildschirm
- [x] Hinweis auf Add-ons, die sich überschneiden
- [x] Fehlermeldungen, die sagen, was los ist: Sender tot, Zugang läuft woanders, kein Netz
- [ ] Zapp-Leiste: sehen, was nebenan läuft, ohne umzuschalten
- [ ] Knopf „Alles prüfen“ mit kurzem Ergebnis (keine eigene Seite)
- [ ] Sicherung: eine verschlüsselte Datei mit allem, dazu je Profil und Gerät
- [x] Bau auf GitHub: Bausteine fest angepinnt
- [ ] Herkunftsnachweis für jede Version

### Sport
- [x] Ein Klick zeigt die Sender (TV), halten spielt im Fenster
- [x] Deutsche Sender auch an der Gruppe erkennen (DE | SPORT, SPORT DE) und zuerst zeigen
- [x] Unpassende Sender raus: Städtenamen, Filmkanäle, andere Begegnungen
- [x] Knopf „Auswählen“ am TV: Sportarten, Mannschaften, Ligen, Ansicht an einem Ort; gleiche Kacheln; Spielseite aufgeräumt
- [x] Deutsche Vereins- und Ländernamen, Begegnungen mit Bindestrich, Wettbewerbs-Sender nur als „Vielleicht“
- [ ] Mit echten Senderlisten am TV gegenprüfen

### Filme und Bibliothek
- [x] Eigene Playlists am PC und Handy: anlegen, „Zur Playlist“, mehrere markieren und verschieben, nächster oder zufälliger Titel, pro Profil, Zufallsrad füllt eine Liste
- [ ] Playlists: am TV, auf der Startseite, von selbst weiterspielen, teilen
- [ ] Filmabend: Zufallsrad für Film, Serie oder Doku, Abstimmung per QR
- [ ] Bereich Dokus
- [ ] Bibliothek neu: Bereiche, eigener Bereich für Sender, Sortieren, Filter
- [ ] Jellyfin leichter zu finden, Curio am PC

### Startseite
- [x] TV: Uhr mit dunklem Untergrund, im Menü umschalten; Menü links oder oben
- Regel: nur, was die Startseite nicht langsamer und die App nicht größer macht
- [x] Reihen laden erst beim Hinscrollen, Bilder in Kachelgröße (TV: war schon so)
- [ ] „Heute für dich“: eine Reihe aus dem, was schon geladen ist
- [ ] „Jetzt im Live TV“: Favoriten mit laufender Sendung, aus dem gespeicherten Guide
- [ ] „Überrasch mich“, Vorlagen, ruhiger Modus

### Aussehen und Profile
- [x] Profilseite als Bühne: große Porträts, das gewählte in Farbe, Alucard schaut über den Rand, „4RCHI0S by Archi“ (PC, TV, Handy gleich)
- [x] Bildauswahl: größere Bilder nach Themen, „Überrasch mich“, Vorschau als Porträt
- [x] Profilwechsel zeigt das Profil statt noch einmal das Startlogo
- [x] Sport: auf allen Geräten dieselben Farben, Rot nur für Live
- [ ] Nach dem ersten Bau alle Seiten nebeneinander vergleichen und Reste angleichen

### Akku und Daten
- Regel: im Hintergrund läuft nur, was jemand gestartet hat (Musik, Aufnahme, Download, Erinnerungen)
- [x] Handy: alle regelmäßigen Abfragen ruhen, solange die App nicht offen ist
- [x] Handy: Playlists und Guides über mobile Daten nur, wenn Live TV geöffnet oder „Aktualisieren“ gedrückt wird
- [ ] Am echten Handy den Akkuverbrauch über einen Tag messen

### Hilfe und Sicherheit
- [ ] Hilfe mit Alucard: „?“ auf jeder Seite, Einrichtung Schritt für Schritt
- [ ] Backup: eine Datei mit allem 1:1
- [ ] Zugangsdaten verschlüsselt, PIN, Fehlerberichte ohne Passwörter und private Links
- [ ] Texteingabe per QR, Passwörter extra geschützt

### Spiele
- [x] Quiz: Bombe als eigenes Minispiel, Finale in Alucards Schloss, Showmaster am Pult, klassische Showmusik
- [x] Quiz: Zuordnen, Sortieren, Heraussuchen und Aussortieren ohne Zeitdruck
- [x] Quiz: Punkteklau
- [x] Quiz: immer ein Finale, vier verschiedene zufällig, auch als eigener Modus „Nur Finale“
- [x] Quiz: Einstellungen nach Themen, kleiner QR-Code während der Runde, Männerstimme, giftigere Sprüche
- [x] Quiz: Punkteklau, Wahr-oder-falsch-Rennen, Größer oder kleiner, Glückskisten, Nebelfrage, Finde den Fehler, Zocken oder Kneifen, Nur der Schnellste, „Wer von euch?“
- [x] Quiz: Finale für alle, kleiner Vorsprung für den Führenden
- [x] Quiz: Fragenliste aus Wikidata läuft (jede Woche, rund 3000 Fakten)
- [ ] Quiz: Bilderrätsel mit freien Fotos (keine Logos, keine Videos, keine echte Musik)
- [x] Archi stapelt hoch
- [x] Knapp am Archi vorbei
- [x] Alucards Würfelbecher, Stadt Land Alucard (mit Wikipedia, Jokern, Rechtfertigung), Wer lügt gewinnt, Kritzel im Dunkeln, Vollmond über Archidorf, Ein Wort zu viel
- [ ] Optional: kleine Alucard-KI mit eigenem Schlüssel, normal aus

### Geräte zusammen
- [ ] Vom Handy auf den Fernseher schicken, Handy als Fernbedienung, Musik-Party

### Feinschliff
- [ ] Einstellungen: alles ohne Nutzen raus
- [x] Live TV, Sport, Kalender und Menü: 1100 Texte auf Deutsch (PC, TV)
- [x] Musik und OneTube auf Deutsch (PC, TV)
- [ ] Eigene Spiele-Reihe als getrennte App: erst nach 1.0

### Prüfung vor 1.0
- [ ] Alle automatischen Prüfungen grün
- [ ] Auf zwei Laptops, Fernseher und Handy benutzt, mit zwei Konten
- [ ] Update von einer alten Version getestet, nichts verloren

## Nach der 0.4.0: Zauberstab

Das Handy als Zauberstab für Archi OS (Idee vom 27.12.).

- Nur in der Android-App: Browser geben den Bewegungssensor nur auf https-Seiten frei, die QR-Seite läuft ohne.
- Knopf halten und schwingen: links, rechts, oben, unten springt die Auswahl; kräftig blättert schneller; tippen ist OK; kurze Vibration.
- PC zusätzlich als leuchtender Zeiger. Am TV nur Springen, weil dort alles über die Auswahl läuft.
- Sensor nur, solange der Knopf gehalten wird. Nichts im Hintergrund.
- Einmal koppeln (Geheimnis wie bei PhoneGuard), nur im selben WLAN, steuert nur Archi OS.
- Für iPhones: Wischfläche auf der QR-Seite.
- Empfindlichkeit am echten Gerät einstellen.
- Ablauf: Zauberstab-Symbol am TV und PC, Klick zeigt den magischen QR-Code (Alucard daneben), scannen öffnet unsere App, schwingen.
- Der Code gilt einmal und nur kurz. Öffnet die Kamera die App nicht direkt, hilft ein Scanner in der App.
- Am Handy immer sichtbar: „Zauber beenden“. Trennt sofort, Sensor aus; auch beim Schließen der App und nach längerer Ruhe.

## Gewünscht am 28.12. (nach 0.4.1)
- Startseite: gezielt einzelne Sender oder Favoriten einblenden, ein- und ausschaltbar. TV und Handy können die Reihe schon auf Favoriten, zuletzt gesehen oder eine eigene Gruppe stellen; am PC fehlt das, und überall fehlt „Auf die Startseite“ direkt am Sender.
- Kataloge: mehrere markieren und zusammen verschieben.
- Kataloge ganz entfernen (nicht nur ausblenden): weg von Startseite, Suche und Kategorien, mit einer Liste zum Zurückholen.
- Add-on im Hauptprofil löschen: fragen, ob bei allen löschen, oder wer es behalten darf (dort wird es ein eigenes Add-on des Profils).
Davon in 0.4.1: Kataloge gemeinsam verschieben/entfernen (Entfernen gilt je Gerät und Profil, noch ohne Abgleich), Nachfrage beim Löschen, neues Logo. Offen: „Auf die Startseite“ direkt am Sender, Auswahl der Sender-Reihe am PC.

## Ab Donnerstag, 31.12. (gemeldet am 28.12. um 10:45)
- Plugins: Adresse je Plugin-Liste sichtbar machen und kopierbar (Zugangsdaten darin nie ungefragt zeigen).
- Plugin-Listen auf- und zuklappbar (dort, wo die Adresse eingefügt wird und die Plugins erscheinen).
- Plugin antippen und gleich umbenennen; der Name gilt in der App und in der Reihenfolge-Liste.
- Quellen-Seite bei Film/Serie: neben dem Sortier-Symbol ein Zahnrad, direkt zu Add-ons und Plugins. „Dieser Bereich muss perfekt sein.“
- PC, Favoriten verschieben: am Rand muss die Liste weiterscrollen.
- PC: sichtbare Scrollleisten in allen langen Listen.
- Alles davon auf Windows, TV und Handy gleich (Nutzer 10:50); Kopieren am TV per QR-Code.
- Seerr: Anfragen-Zeile fehlte bei „Jumanji: Open World“ am PC (28.12., Konto auf dem Seerr des Betreibers eingetragen). Die App verschluckt Fehler: immer anzeigen, was los ist (nicht verbunden, Server antwortet nicht, laut Seerr schon vorhanden, Titel nicht erkannt), und Anfragen als festen Knopf neben „Abspielen“ zeigen.
  Befund 28.12.: Seerr führt den Film als „Requested“, die App zeigte trotzdem nichts, also Fehler bei uns. Verdacht 1: Antwort mit mediaInfo/requests lässt sich nicht lesen (null-Felder; Json ohne coerceInputValues). Verdacht 2: TMDB-Nummer fehlt (kein Schlüssel oder Abfrage fehlgeschlagen). Test mit echter Antwort schreiben, auf PC, TV und Handy beheben.
  Ursache sehr wahrscheinlich gefunden (28.12. 11:07): In den Bauten fehlt das Secret TMDB_API_KEY, ohne Schlüssel wird aus der IMDb- keine TMDB-Nummer, also keine Seerr-Zeile (auch „Das Duell um die Geld“ fehlte). Lösung ohne Schlüssel: Seerr selbst mit `imdb:tt…` suchen lassen.
- „Für wen?“ als Grundregel (28.12. 11:16): Trägt das Hauptprofil etwas ein, das andere auch brauchen (TMDB-Schlüssel, Add-on, Plugin-Liste, Quellen, Medienserver-Adresse), kommt immer dieselbe Abfrage: Für alle / Nur für mich / Auswählen (Schalter je Profil, „Ich“ ist auch abschaltbar). Beispiel: Add-on nur für zwei andere Profile, im Hauptprofil aus. Ein gemeinsamer Dialog für PC, TV und Handy; persönliche Anmeldungen (Jellyfin, Seerr, Trakt) nie mitgeben; Profile mit eigener PIN beachten.
- Angesehen (28.12.): haaihond/NuvioDesktop-rs, Nuvio-Desktop neu in Rust mit GPUI und libmpv, GPL-3.0-only, erste Beta 0.1.0-beta.1 vom 27.12. Wirkt laut Nutzer sehr flott. Kein Umstieg (nur PC, alles müsste neu). Vergleichen und Ideen übernehmen, keinen Code: Listen/Bilder nur im sichtbaren Bereich, Bildspeicher, Scrollen, Start. Bei uns erst messen, dann die langsamen Seiten am PC beheben. Im Wochencheck mit beobachten.
In 0.4.2 erledigt: Seerr ohne TMDB-Schlüssel (Suche `imdb:tt…`), Plugin-Adresse sichtbar und kopierbar (TV: nur sichtbar), Plugin-Listen einklappbar. Das Secret TMDB_API_KEY will der Nutzer nicht hinterlegen (28.12. 11:33): die App muss ohne auskommen.
- Update-Taste am PC in der Leiste der Einstellungen (0.4.4); TV und Handy ab Donnerstag gleich gut erreichbar machen, auf der Startseite ein kleiner Hinweis, wenn ein Update da ist.
- Grundregel (28.12. 12:10): Nichts Irreführendes. Jeder Name sagt, was drin ist. Donnerstag: alle Einstellungs-Bereiche und Unterseiten auf PC, TV und Handy durchgehen, gleiche Gruppen, gleiche Namen, gleiche Reihenfolge (System zuletzt); die TV-Gruppen (Ansehen/Entdecken/Dienste) an „Quellen & Wiedergabe“ angleichen; „Dienste“, „Aussehen“, „Du“ auf passenden Inhalt prüfen; deutsche Texte im Zusammenhang lesen.
- Rückmeldung 28.12. 13:44 zur 0.4.5 auf einem älteren Fire TV Stick: Bedienung ruckelt deutlich. Donnerstag zuerst messen und beheben (TV ist am wichtigsten): Bilder kleiner laden, Effekte und Schatten auf schwachen Geräten automatisch aus, Startseite weniger auf einmal, Speicher.
- Showmaster ohne Stimme auf dem Fire TV: es gab auch keinen Schalter. Schalter immer zeigen; fehlt eine deutsche Sprachausgabe auf dem Gerät, das sagen und die Stimme über ein Handy aus der Runde anbieten.
- Bibliothek: mehrere eigene Listen anlegen (z. B. „Nur Archi“ und eine andere), je Profil, auf allen Geräten gleich.
- Seerr (28.12. 13:50): Die Anmeldung soll wie bei Jellyfin über das Konto (E-Mail) auf alle Geräte und Profile mitkommen, mit „Für wen?“. Löst die frühere Regel „Anmeldungen nie mitgeben“ für Jellyfin/Seerr im eigenen Konto ab; ein Profil darf ein eigenes Seerr-Konto haben. Anfragen gehören zum Profil: „Meine Wünsche“ zeigt nur die eigenen (Profil je Anfrage merken und abgleichen), Seerr selbst sieht nur das eine Konto. Sitzung nur verschlüsselt ablegen, nie das Passwort.
- „Am besten für diesen Fernseher“ hat den älteren Fire TV Stick spürbar schneller gemacht (28.12. 13:50): auf schwachen Geräten beim ersten Start von selbst anbieten.
- Quiz (28.12. 14:00, nach dem Testen am TV):
  - Schneller: kürzere Übergänge, Ansagen und Auflösungen; Showmaster spricht, während es weitergeht; Tempo-Auswahl Gemütlich/Normal/Schnell, Vorgabe schneller als jetzt. Erst messen, wo die Zeit liegen bleibt.
  - Abwechslungsreicher: nie zwei ähnliche Runden hintereinander, mehr Rundenarten je Spiel, kürzere Runden.
  - „Punkte klauen“ als eigene Buzzer-Runde: wer zuerst buzzert, beantwortet die Frage; richtig = darf sich jemanden aussuchen und Punkte klauen; falsch = gesperrt, die anderen dürfen buzzern.
  - Mehr Buzzer-Runden überhaupt (Frage baut sich auf, Bild wird scharf, Hinweis für Hinweis, Buzzer-Duell zu zweit, falsche Aussage erkennen).
  - Finale mit Fragen: jede Finalart enthält Quizfragen, nicht nur Geschick.
In 0.4.6: eigene Listen am TV (nur auf dem Gerät), Seerr gilt für alle Profile desselben Geräts. Offen: Abgleich beider über das Konto, TV-Listen und PC/Handy-Playlists zusammenführen.
- iPad (28.12.): Zweig `ipad`, Workflow build-ipad.yml. Zweiter Lauf kam gar nicht zum Bauen: GitHub hatte keinen freien Mac-Rechner. Neu angestoßen; ob der Code für iOS übersetzt, ist noch offen.
- Seerr mit eigenem Symbol wie Jellyfin (Einstellungen, Anfragen-Zeile, „Meine Wünsche“), auf allen Geräten (28.12. 14:47).
- IMDb (28.12. 14:47): eigene IMDb-Liste ohne Add-on in der App, als Reihe auf der Startseite. IMDb hat keine offene Anmeldung für fremde Apps, und Seiten auslesen verbieten die Bedingungen (vorher noch einmal nachlesen). Wege: 1) CSV-Export von IMDb einlesen → eigene Liste in der Bibliothek → „Auf der Startseite zeigen“; später neu einlesen gleicht ab. 2) MDBList (schon in der App): prüfen, ob dort eine IMDb-Liste von selbst aktuell bleibt. Kein IMDb-Passwort in der App. Grundsätzlich: jede eigene Liste als Reihe auf die Startseite.
- WICHTIG, Donnerstag zuerst (28.12. 15:58): Älterer Fire TV Stick startet nach etwas Benutzung der 0.4.6 neu, danach noch einmal, ohne dass die App offen war. Offen: ganzer Stick oder nur die App; Netzteil/Hitze ausschließen. Im Hintergrund laufen bei uns nur TvChannelBootReceiver → TvChannelRefreshJobService (sofort nach dem Hochfahren) und RecordingAlarmReceiver: auf schwachen Geräten verzögern, Speicher messen, letzten Absturz beim nächsten Start anzeigen und mitschickbar machen.
- Jellyfin fehlt als Quelle auf einem Gerät ohne TMDB-Schlüssel (28.12. 16:11, Fire TV; Kataloge und Anmeldung da). ServerMatcher sucht nach dem Namen; Originaltitel und TMDB-Nummer kommen nur mit Schlüssel. Findet die Namenssuche nichts (deutscher/englischer Titel), wird aufgegeben, weil findTitle eine leere Liste statt null liefert: der Vergleich über die IMDb-Nummern der ganzen Mediathek (index) kommt nie dran. Beheben auf TV, PC, Handy: leer → index als zweiter Versuch, gespeichert statt alle 10 Minuten neu. Dazu auf der Quellen-Seite sagen, dass Jellyfin gefragt wurde und nichts gefunden hat.
- TV-Fehlerbehebung (28.12. 16:30, Zweig android-tv, noch nicht veröffentlicht): Eingabe für den TMDB-Schlüssel fehlte am TV ganz, jetzt da (gilt fürs Gerät); auf Fire TV keine Startbildschirm-Reihen im Hintergrund mehr.
- In 0.4.7: Jellyfin-Quelle ohne TMDB-Schlüssel (Vergleich der Nummern, wenn der Name nichts findet), Schlüssel-Eingabe am TV, Fire TV ohne Hintergrunddienst, vier App-Symbole, Seitenleiste in einer Größe, Menü oben schiebt die Seite nach unten.
- WUNSCH (28.12. 16:34), nächste Version, alle Plattformen: Uhr wird zum Widget. Ausblendbar (eigener Schalter „Aus“, getrennt für Menü und Startseite), und statt der Uhr etwas anderes wählbar: Uhr (die sechs Arten), Datum, nächstes Spiel der Lieblingsmannschaft, was gerade am Lieblingssender läuft, Einschlaf-Timer. Nur Daten, die schon da sind, kein eigener Abruf im Hintergrund. TV: ClockStyle/HomeClock.kt, CLOCK_ROUTE in MainActivity.kt und TopMenuBar.kt; heute gibt es dort kein „Aus“.
- WUNSCH (28.12. 17:35), DONNERSTAG WEIT VORNE, alle Plattformen gleich: Quellen treffsicher, schneller, in App-Sprache zuerst (Deutsch → Mehrsprachig mit Deutsch → unbekannt → andere).
  - Sprache: bei Jellyfin/Emby/Plex aus den echten Tonspuren, sonst aus Dateiname/Beschreibung/Flaggen. Erkennung gibt es schon (TV StreamReleaseParser in core/streams/StreamRanking.kt, heute nur für Usenet; DirectDebridStreamFilter, DeviceMatchScore), auf alle Quellen anwenden. Nichts ausblenden, nur ordnen; „vermutlich“ kennzeichnen, wenn nur geraten.
  - Abgleich: Nummer (IMDb/TMDB) vor Name; sonst Originaltitel + deutscher Titel + Jahr + Staffel/Folge; Treffer mit falschem Jahr/falscher Folge nach unten.
  - Tempo: Jellyfin-Verzeichnis auf dem Gerät merken (auch nach Neustart), beim Öffnen der Filmseite schon vergleichen, nur Neues nachladen. Kein Hintergrundabruf. Liste darf nicht springen, während man auswählt.
  - Rückmeldung 0.4.7: Jellyfin kommt am Fire TV Stick als Quelle, erster Film 4–5 s.
- WUNSCH (28.12. 17:46), DONNERSTAG, alle Plattformen gleich: Jellyfin + Seerr als Hauptweg, Debrid/Torrent zurückbauen (erst abschaltbar und aus der Sicht, dann ganz raus; vorher klären: nur bei ihm oder in der App für alle).
  - Filmseite: auf Jellyfin vorhanden → Abspielen; sonst ein Knopf „Anfordern“ statt leerer Quellenliste.
  - Status nach der Anfrage als Leiste: Angefragt → Freigegeben → Wird geladen (Prozent, Restzeit) → Wird einsortiert → Bereit. Daten aus Seerr (mediaInfo.downloadStatus: size, sizeLeft, timeLeft, estimatedCompletionTime; nur wenn Seerr sie vom Server bekommt, sonst ohne Zeitangabe, nichts erfinden).
  - Zu sehen: Filmseite, „Meine Wünsche“, kleine Kachel auf der Startseite. Abfrage nur solange die Ansicht offen ist (z. B. alle 30 s), kein Hintergrunddienst; Hinweis „Bereit“ beim nächsten Öffnen.
- DONNERSTAG, alle Plattformen: Add-ons mehrfach markieren und auf einmal ausschalten/einschalten (Nutzer hat mindestens 23, rund 16 Quellensucher). Er lässt sie vorerst an, bis die App bei der Freundin installiert ist und dort nichts fehlt. Debrid/Torrent also noch nicht ausbauen.
- WICHTIG für „Für wen?“ (28.12. 17:55): Der Nutzer verwaltet ZWEI Konten: 1) Freundin (Hauptprofil) + er, 2) drei Freunde + er. Er richtet alles am PC im Hauptprofil ein. Also: Einrichtung im Hauptprofil muss bei allen Geräten des Kontos ankommen, und die Einrichtung (Add-ons, Reihenfolge, Startseite, Einstellungen) soll sich als Datei ins andere Konto übernehmen lassen (gehört zu „Backup 1:1“), mit Auswahl was und für wen; Anmeldungen (Jellyfin, Seerr, Debrid) nie ungefragt mitnehmen.
- Jellyfin/Seerr gehören NICHT dem Nutzer, sondern einem Betreiber; Grenze: 3 gleichzeitig. App: Wiedergabe beim Verlassen/Stoppen sauber beim Server abmelden (kein hängender Platz), bei voller Grenze klare Meldung „Gerade schauen schon alle Plätze“ statt allgemeinem Fehler, Vorausladen darf keinen Platz belegen.

## Silvester, Donnerstag 31.12.: Party, auch Fremde testen (28.12. 18:06)
- Früh anfangen, sobald das Limit frei ist. Reihenfolge: 1) Fire TV Stick/TV stabil und flott, 2) Quiz (Tempo, abwechslungsreicher, Punkte-klauen-Buzzer, Finale mit Fragen, Stimme-Schalter), 3) Jellyfin: Plätze freigeben, klare Meldung, Deutsch zuerst, 4) Irreführende Namen. Danach nur, was sicher ist.
- Kleine Versionen statt einer großen. Letzte Version mit Neuem gegen 15 Uhr, danach nur Fehler beheben. 0.4.7 bleibt als Rückfall.
- Vor dem Abend am echten Fernseher eine ganze Quizrunde mit mehreren Handys spielen.
- Nicht für Silvester: Debrid-Rückbau, iPad, Zauberstab, Bibliothek neu, Backup zwischen Konten, große Bibliotheks-Updates (Media3, OkHttp).
- Klarstellung (18:08): Gäste testen nicht, sie benutzen 4RCHI0S als Party-App und kennen sie nicht. Also Quiz und Party-Spiele zuerst: QR scannen, Name, los, ohne Erklärung; Spätkommer jederzeit rein; Regeln je Runde in einem Satz; Gäste sehen nur das Spiel, nie Konto, Verlauf oder Einstellungen.
- Quiz, Teams (28.12. 18:10), SILVESTER: 2, 3 oder 4 Teams gegeneinander (Farbe + eigener Name, Handy zeigt Teamfarbe; zufällig mischen, selbst wählen, ungleiche Größen fair werten). Runden an Teams angepasst: Team berät und einer gibt ab, abwechselnd antworten, Buzzer zählt fürs Team, Punkte klauen vom Team, Staffel, Finale Team gegen Team.
- Sprüche, SILVESTER: deutlich beleidigender, groß aufploppend auf dem Fernseher für alle; persönliche Beleidigung bildschirmfüllend nur auf dem Handy des Betroffenen (mit Vibration). Stufe vor dem Spiel: Frech / Gemein / Ohne Gnade. Über Leistung im Spiel, Name, Tempo; nie über Aussehen, Herkunft, Religion, Sexualität, Behinderung. Keine Wiederholung am selben Abend, darf das Spiel nicht aufhalten.
- Quiz, mehrere Arten Punkte zu sammeln (28.12. 18:11), SILVESTER, für Einzel und Teams: Einsatz setzen (vor der Frage, falsch = weg), Serie (Multiplikator, falsch = zurück auf 1), Risiko-Leiter (weiterspielen oder sichern), Kopfgeld auf den Führenden, Joker (doppelt, Schild gegen Klauen), Topf wächst bis zur richtigen Antwort, Aufholbonus für Letzte. Je Runde nur EINE Art, vorher in einem Satz angesagt; Punkte fliegen sichtbar; Spiel bleibt bis zum Finale offen. Ansatz: Wertung je Runde als eigene kleine Regel in QuizGame.kt, gleich auf TV und PC.
- Sprüche: Nutzer will „Ohne Gnade“ NOCH HÄRTER als „Du hast nicht falsch geraten. Du hast falsch gelebt.“ (28.12. 18:12). Richtung: „Dein Handy hat mehr Akku als du Hoffnung.“ Kurz, trocken, auf Intelligenz, Tempo, Punktestand.
- Quiz wild und abwechslungsreich (28.12. 18:20), SILVESTER, Stimmung wie eine große TV-Spielshow, aber nur eigene Spiele, Namen, Texte und Bilder:
  - Show-Klau: Rundensieger wird Showmaster (wählt am Handy nächste Runde, Opfer, Gemeinheit), bis ihn jemand schlägt; Finale: Herausforderer gegen Showmaster.
  - Rauswurf-Runden: falsch = raus (Zuschauer tippen weiter, wer überlebt, und holen so Punkte; nie länger als 2–3 Min. draußen), letzter bleibt.
  - Weitere: Falle (eine Antwort kostet alles), Alles oder nichts, Punktetausch, Duell auf Ansage, Verräter im Team, Überbieten („Ich nenne 7“), Rückwärts-/verdrehte Frage, Reihenfolge unter Zeitdruck, Stummrunde.
  - Ablauf zufällig gemischt, nie dieselbe Art zweimal nacheinander, Überraschung ca. alle 3 Runden.
- Duell: Gegner werden ZUFÄLLIG gelost (28.12. 18:21), nicht ausgesucht. Auslosung als kurzes Rad am Fernseher, bei Teams aus verschiedenen Teams, niemand doppelt, bevor alle dran waren; die anderen tippen auf den Sieger.
- MUSS bis Donnerstag (28.12. 18:25), nach dem Quiz:
  - PC „Auf den Fernseher“: ganze App/Bildschirm spiegeln. Erster Weg Windows-eigenes Miracast (Knopf öffnet die Geräteauswahl, ms-settings-connectabledevices:devicediscovery / Win+K; kein eigener Encoder, läuft auf vielen Samsung/LG/Sony), HDMI als sicherer Weg. DLNA/Chromecast nur für einzelne Videos.
  - PC erkennt neuen Bildschirm (HDMI oder Funk, GraphicsEnvironment/WM_DISPLAYCHANGE): fragt einmal „Hier im Vollbild zeigen?“, schaltet auf TV-taugliche große Ansicht und zeigt den QR-Code für die Fernbedienung.
  - Handy als Fernbedienung: eine Webseite über GameHttp (gleiches WLAN, einmaliger Code, nichts installieren) für PC und TV: Steuerkreuz/Wischfläche, OK, Zurück, Start, Suche, Abspielen, Lautstärke; steuert nur 4RCHI0S.
  - Texteingabe: öffnet sich am Handy von selbst, sobald am Fernseher ein Textfeld aktiv ist; Text erscheint live, Einfügen, Senden, Löschen; Verbindung bleibt den ganzen Abend, nur ein Mal scannen. Ersetzt die schlechte QR-Eingabe am Fire TV. Passwörter verdeckt, nie gespeichert.
- Erledigt 28.12. 19:05 (für 0.4.8): 2–4 Teams mit Mischen, Duell (gelost), Topf, Kopfgeld, Falle, „Letzter steht“, Stufe „Vernichtend“ mit persönlichem Spruch groß am Handy, Spiele warten höchstens 10 s auf ein Handy, Absturz beim Entfernen des Letzten, neue Jellyfin-Filme nach 10 Min. Geprüft: 6000 Zufallsspiele (bis 16 Leute, 4 Teams), fünf Runden im echten Browser.
- Als Nächstes: Show-Klau (Sieger wird Showmaster), Fernbedienung mit Texteingabe, PC auf den Fernseher, Uhr ausblendbar, Quellen Deutsch zuerst, Seerr-Status.
- WUNSCH (28.12. 19:14), alle Plattformen: mehrere Zugänge desselben Anbieters als EINE Liste („Bündel“). Erkennen über gleichen Server bzw. fast gleiche Senderliste, fragen „Zusammenlegen?“. Sender nur einmal zeigen, beim Start den freien/funktionierenden Zugang nehmen; blockt oder hängt er, sofort dieselbe Sender-Nummer (stream_id) mit dem nächsten Zugang, erst danach andere Kopien nach Namen. Gesperrten/vollen Zugang (401/403/458, max_connections) einige Minuten überspringen. Jeder Zugang höchstens so viele Streams wie erlaubt. Anzeige klein: „Zugang 2“. Keine Dauerprüfung im Hintergrund. Vorhanden: Wechsel zu Kopien nach Namen (autoBackupChannel, SosPlan.copies).
- Halbfertig, noch NICHT geprüft/hochgeladen (28.12. 19:14): Handy als Fernbedienung (tv75 remote/PhoneRemote.kt, RemotePage.kt, PhoneRemoteDialog.kt; PC features/remote/*, TvScreenWatcher noch nicht in Main.kt eingehängt: vor dem Ende der Box im Zweig smokePlayerUrl == null).

## Offen seit 28.12. abends
- Höchstens 5 Zugänge je Anbieter (jetzt ohne Grenze), gesperrte Zugänge ganz überspringen, freie Plätze vorher prüfen.
- Zugänge im Abgleich selbst verschlüsseln oder abschaltbar machen: sie liegen beim Abgleich-Server von Nuvio One.
- Uhr am PC: oben, unten, aus und fünf neue Zifferblätter sind drin; am TV noch nicht.
- Nach Donnerstag: Controller (PS4, Xbox und alles, was sich verbinden lässt) für Bedienung und Spiele, später vielleicht Emulatoren einbinden.
- Nach Donnerstag: „Läuft bei …“: eigene Streaming-Dienste anhaken, beim Film den Dienst zeigen und dessen offizielle App öffnen. Keine Passwörter in 4RCHI0S.
- Nächstes Projekt (nach Donnerstag): eigenständige App für offizielle Dienste (Netflix, Joyn, Pluto, ORF ON …): zeigen, was wo läuft, und die offizielle App öffnen. Vorher je Dienst Regeln und Direktlinks prüfen.
- Idee aus Scorio TV (28.12. 20:40): beim Fußballspiel den besten Sender schon vor dem Klick bereit haben; höchstens eine Verbindung je Zugang belegen. Nur Idee, keinen Code übernehmen.
- 28.12. 21:04: Live TV am Handy neu geordnet (Suche immer sichtbar und über alle Sender und laufende Sendungen, Knöpfe Favoriten/Alle/Gruppen/Zuletzt, Gruppe suchen). Danach am PC und TV vergleichen.
- Offen: PC-Player darf die Anmeldung aus der Adresse bei Weiterleitungen nicht weitergeben (mpv/ffmpeg prüfen).

## Neujahr (01.01., 09:53–09:58), der Reihe nach
0.6.6: Eingabefenster am Stick schließt sich (eigene Tastatur, kein Amazon-QR), Favoriten beginnen bei 1, Live TV öffnet den letzten Sender im Vollbild, eigene Franchise genau und in Kanon-Reihenfolge, Trailer in Gerätesprache, Musik, Reihenfolge am TV beginnt oben, Kataloge je Add-on eingeklappt, PC: Profile überlappen „Startseite“, Curio blendet sich nicht von selbst ein, Admin-Knopf „Für alle übernehmen“, Franchise-Reihenfolge am PC.
0.6.7: ein Design für alles; Live TV (Liste, Seite, Weg nach oben, Zahnrad), Bibliothek, Suche/Entdecken, Quellen-Seite, Darstellung mit fertigen Designs.
0.6.8: Uhren (eigene Schriften; Sport: Wechseltafel, Basketball-Anzeige, Tennis), Statistik auf der Startseite und genauer, Beste Einstellungen erklärt, eigenes Curio, Musikserver im Musik-Bereich.
Danach: Sender „Auf die Startseite“, Plugins umbenennen, „Für wen?“ überall, Update-Hinweis, Widgets statt Uhr, „Alles prüfen“, IMDb-Export, Seerr auf allen Geräten, höchstens 5 Zugänge, sherpa-onnx, RapidFuzz, Media3 neu.
Dazu 10:05: Musikspiel: auf Wunsch spielt jedes Handy die Musik mit (ohne Titel zu verraten). Gerät beim ersten Start selbst erkennen und alles Unnötige ohne Nachfrage abschalten. Punkt 44 (Emulatoren, eigene Apps) bleibt hinten.
10:23: Seerr: Gelöschtes gilt nicht mehr als verfügbar; klare Kennzeichen (Angefragt, Wird geladen, Jetzt verfügbar) statt Balken; Knöpfe und Symbole überlappen nie. 10:24 (0.6.7): Symbol des Streamingdienstes auf jedem Poster (TMDB/JustWatch, nur mit Schlüssel, nur sichtbare Poster, eine Woche gemerkt).

## Neujahr, 10:31 bis 10:49

- 0.6.6: schlankere Schrift überall; mehr Stimmen und Arten, Zufall; Filmquiz deutsch und abwechslungsreicher; Bombe fliegt zufällig; Auflösung deutlicher; Überspringen nur mit Mehrheit und klein in der Ecke; Sieger und Podest; Punkte; PC fragt beim Verlassen von Live TV.
- 0.6.7: Archi OS am Fire Stick als Empfänger: Der PC (und das Handy) findet ihn im selben WLAN in der Liste am TV-Symbol, ohne Einstellung. Nur Adresse, Kopfzeilen und Titel, verschlüsselt im eigenen Konto oder nur im WLAN nach einmaligem Ja am Fernseher.
- 0.6.7: Zeichen auf den Postern, selbst gezeichnet (Anregung: Pictorium, kein Code daraus, AGPL): Bewertung, Streamingdienst, 4K/HDR wo die Quelle bekannt ist, Top 10. Auf schwachen Geräten aus.
- 0.6.7: mehr und aufwendigere Profilbilder; am Handy gezeichnete Zeichen statt Emojis; 4RCHI0S-Schriftzüge prüfen.

**Grundregel (1. Jänner, 11:57):** So wenig wie möglich von Add-ons und Plugins abhängig sein. Was ohne geht, kommt in die App selbst, solange es sie nicht überlädt; abschaltbar und erst geladen, wenn es gebraucht wird.
- 0.6.7, ZUERST: Geräteerkennung auch am PC und Handy (automatisch, ohne Nachfrage), und überall laufend: ruckelt es oder wird der Speicher knapp, eine Stufe zurück.
- 0.6.7 Live TV (TV, Handy): je IPTV-Zugang eine eigene aufklappbare Kategorie in der Seitenliste mit Name und Senderzahl, wie am PC; Favoriten und Zuletzt darüber gemeinsam; je Zugang ein Schalter, ob Sport darin sucht.
- 0.6.7: „Entdecken“: ein Knopf (Einstellungen, oben) mit kurzen Rundgängen auf den echten Seiten (2 bis 4 Schritte), Häkchen für Gesehenes, Neues nach einem Update oben, nie von selbst.
- 0.6.7: Neuerungen nach einem Update in der Gerätesprache (notes.de.md neben notes.md, in releases.json).

## Neujahr, 15:01 (0.6.9, ZUERST; 0.6.8 ist nur die Anmelde-Korrektur)

- Leiste mit Streaming-Diensten unter dem großen Bild der Startseite, ÜBER den Franchises (PC, TV, Handy): ganze Leiste ein/aus, jeder Dienst einzeln, Reihenfolge; Antippen öffnet Filme und Serien des Dienstes in der eigenen Region (TMDB discover, with_watch_providers, watch_region). Zeichen der Dienste kommen zur Laufzeit von TMDB, nichts davon liegt in der App. Hinweis JustWatch. Schwache Geräte ohne Glas. Ohne TMDB-Schlüssel bleibt sie weg, mit kurzem Hinweis in den Einstellungen.
- Aus 0.6.7 übrig: Bibliothek und Quellen-Seite auch am PC und Handy, 4K/HDR und Top 10 auf Postern, ein Design für alles (Formen, Farben, 4RCHI0S-Schriftzüge), Darstellung mit fertigen Designs.
- 15:04: Seite „Zugänge und Schlüssel“: alles an einer Stelle eintragen, prüfen (grüner Haken), ersetzen: TMDB, MDBList, Debrid, Trakt, Jellyfin/Emby/Plex, Seerr, IPTV. Gilt für alle Geräte und Profile des Kontos. Für ein zweites Konto: einmaliger Code, den die andere Person auf ihrem Gerät bestätigt; verschlüsselt übergeben, nie ungefragt. Je Eintrag wählbar, was mitgeht.
- Debrid-Schlüssel auf der Seite „Zugänge und Schlüssel“ je Profil möglich (jede Person ihr eigener Zugang); beim Übergeben an ein zweites Konto ist Debrid standardmäßig NICHT angehakt, mit Hinweis, dass ein Zugang für eine Person gilt. Kein Umgehen der Anbieter-Prüfung.
- 15:13: NuvioTV Smart 2.0.0 (Samsung/LG/VIDAA/Vega, anderer Unterbau) durchgehen. Bei uns prüfen und fehlendes übernehmen:
  1. Live TV: Sender steht trotz fertigem Bild -> selbst neu starten; kleine Lücken springen nicht zurück; zwei Server hinter einem Sender -> bei einem bleiben
  2. Trailer läuft beim Öffnen der Detailseite weiter
  3. Hintergrund, Farben und Logo wechseln gemeinsam; Farbberechnung außerhalb der Oberfläche
  4. Gedrückt halten hoch/runter scrollt durch (auch Entdecken), Bilder der bewegten Reihe laden; Fokus-Karte bleibt sichtbar bei Richtungswechsel
  5. Zurück nach Wiedergabefehler behält Folge, Sprache, Tonspur; Überspringen-Zeiten nach Fehler neu holen
  6. Altersfreigabe, Status, Macher auf der Detailseite
  7. Untertitel an Ton angleichen bei jedem Video; externe Untertitel ohne UTF-8
  8. Seitenleiste: kein Glas / dunkles / helles Glas
  9. Besetzung max. 100; Quellenliste ändert Chips ohne Neuaufbau; MDBList-Werte zuerst aus dem Speicher
  Später, eigene Frage: Ausgabe für Samsung/LG.
- 15:14 WUNSCH: Archi OS auch für Smart-TVs (Samsung, LG, VIDAA, Fire TV Vega) als vierte App. Grundlage NuvioTV Smart (Lizenz prüfen, nennen). Nach 0.6.8. Erst Kern: Anmelden, Startseite, Suche, Abspielen, Live TV, 4R0S-Aussehen; dann Sport, Spiele.
- 15:21 WUNSCH Aufnehmen und externe Medien (Freundin nimmt gern Sendungen auf, hat Blu-ray-Recorder mit Festplatte):
  a) Aufnahme-Knopf und Timer in Live TV/EPG; Aufnahme über Jellyfin (Live-TV/DVR des Servers) oder am PC in einen Ordner; Stick nur als Fernbedienung
  b) USB-Festplatte am TV/Stick: eigener Bereich „Meine Medien“, Filme/Serien erkennen
  c) Geräte im Heimnetz (DLNA-Server, z. B. Recorder, NAS): Aufnahmen durchsuchen und abspielen
  d) Aufnahme auf USB am Android TV, nur bei genug Platz und starkem Gerät
  STAND: Aufnehmen gibt es auf TV und Handy schon komplett (livetv/record: Timer, Serien, USB, Netzwerkordner SMB, Werbung). NICHT neu bauen. Fehlt: PC; Bereich „Meine Medien“ für USB; DLNA-Geräte (Recorder) durchsuchen; Anleitung dazu.
  Recorder der Freundin: Panasonic DMR-BCT820 und DMR-BCT721 (Kabel, zwei Tuner, DLNA-Server). Ziel c) also DLNA-Server durchsuchen (ContentDirectory) und MPEG-TS/AVCHD abspielen.
- 15:51 FEHLER 0.6.7 (PC): „Mein Setup für alle übernehmen“ -> „1 von 1 Profilen nicht erreichbar“. Vermutlich nach dem Update nicht angemeldet, aber die App sieht normal aus. 0.6.8: deutlich zeigen „nicht angemeldet, anmelden“, mit Knopf; den echten Grund nennen statt raten (abgemeldet / offline / Server lehnt ab); „Nur dieses Gerät bestimmt“ und Übernehmen ohne Anmeldung sperren.
- 16:05 GANZ WICHTIG, 0.6.9 ZUERST: Seite „Verwaltung“ (PC und Handy): beide KONTEN (nicht Profile) von einem Gerät verwalten, auch ohne am Gerät des anderen Kontos zu sein. Zweite Anmeldung neben der eigenen (eigener SessionManager je Konto, verschlüsselt, kein Passwort gespeichert). Je Konto: Quellen, Reihenfolge, Plugins, Jellyfin, Seerr, Schlüssel, Live-TV-Listen, Startseite; übertragen mit Auswahl (Debrid aus); Geräte und letzter Kontakt; darf auch bei „Nur dieses Gerät bestimmt“ schreiben. Verlauf anderer nicht anzeigen; im Konto sichtbar, wer mitverwaltet. Zusammen mit „Zugänge und Schlüssel“ bauen.

### Ton und Bild (1. Jänner)
- Live TV und Streams: erkennen, wenn Ton und Bild auseinanderlaufen, und neu angleichen
- Verzögerung von Soundbar/Bluetooth einmal messen, je Ausgabegerät merken
- Untertitel nach dem gesprochenen Ton ausrichten auch auf PC und Handy (am TV da, ab Werk aus)
- 26 neue Änderungen des Originals (zoga2o3-ops) ansehen und Brauchbares übernehmen
- Gleiche Daten, gleiches Ergebnis: ein Test, der PC, Handy und TV bei Filmreihen und Quiz automatisch vergleicht (Idee aus rust-anything)

## 0.7.0 (begonnen 1. Jänner, 18:26)
- Aussehen „Graphit“ als Standard auf allen Geräten: dunkle Kacheln, alle Zeichen einfarbig hellgrau, auch die Streaming-Dienste (durchsichtige Logos von TMDB networks/{id}/images einfärben). Fertige Designs zum Durchblättern mit Vorschau (Graphit, Glut, Lagune, Wald, Orchidee, „Mein Design“). Uhr und Wetter klein oben rechts. Vorbild: Bilder einer TV-Oberfläche mit einfarbigen Symbolen, nichts davon 1:1. Erst ein Bild zeigen, dann bauen. Kein Glas am Handy.
- 18:46 Fire TV: Kachel zeigt noch Name und Zeichen vom 25./26.12. („Archi OS“, Λ), also aus dem Zwischenspeicher von Fire OS. Nach Neuinstallation ansehen: wird das breite Zeichen (android:icon = Banner) gezeigt oder gequetscht? Gequetscht -> quadratisches Zeichen für Fire OS. Großes Bild oben nur mit Eintrag im Amazon Appstore.
- 18:46 TV: Anmeldung ging verloren. Gebaut (noch nicht geprüft/veröffentlicht): eine Ablehnung versucht zuerst zu erneuern, und beim Verlust bleibt alles am Gerät (bisher wurde alles gelöscht).

## Aussehen 4R0S (1. Jänner)
- [x] Graphit-Symbol mit 4R0S in einer Zeile (Schrift Michroma) auf PC, Fernseher und Handy, Installationsfenster, Startbild, Projektseite
- [x] Anzeigename überall 4R0S
- [x] Schrift gemischt: Überschriften, Menü, Knöpfe und Quiz-Titel in der Logo-Schrift, Texte in der normalen
- [x] Filmreihen sortieren, auf allen Geräten gleich
- [ ] Seerr, Geräteliste und Gerätenamen: prüfen, wo noch der alte Name steht

## Nach 0.6.10
- [x] Suche bleibt in der offenen Senderliste, „Alle Sender“ daneben (PC, Fernseher, Handy), in Prüfung
- [x] Alle Bilder scharf beim Verkleinern (PC: NuvioAsyncImage und sharpPainter überall), Streaming-Logos in w500
- [x] Jellyfin/Emby: abgelehnte Anmeldungen kommen nicht mehr aus dem Konto zurück, funktionierende ersetzen sie dort; am Fernseher „Vom Konto holen“ und „Passwort zeigen“
- [x] Neue Server-Anmeldung geht an alle Profile des Kontos; mit „Nur dieses Gerät bestimmt“ verteilt dieses Gerät seine gültigen Anmeldungen

## Stand 2. Jänner 2027 (0.6.11)
- Der Name ist überall nur noch 4R0S. „Archi OS“ bleibt intern: Name des Projekts, der Dateien (die Updater suchen danach), Datenordner und die Programmdatei am PC. Die Kurzbeschreibung des Projekts auf GitHub muss der Nutzer selbst ändern.
- Spielerpass wieder entfernt (Wunsch). Der Code liegt in der Geschichte des Zweigs pc-next nicht mehr; Idee: kleine Seite, die den Pass im Handy behält.
- Videowiedergabe am PC: liegt als Datei auf dem Zweig `engine`, geholt von `scripts/engine/fetch.sh`, geprüft von „Check the video engine“. Neue Fassungen brauchen `vulkan-1.dll` daneben.
- Radio später: Sender in Stücken (HLS), das Lied auch im kleinen Player.
- Nur am Gerät zu prüfen: Stimmen, Radio, Dienste am Fire TV, Anmeldung auf allen Profilen, Schärfe des großen Bilds.

### Zurückgestellt am 2. Jänner (bewusst nicht in 0.6.11)
- Doppelte Sender zusammenfassen und bei Störung selbst wechseln (Idee Stream-Mapparr). Spiel „Bluff“ (Idee Matah). Ruckler suchen (Dejavu, Rebound). Werbung leiser (AdHush).
- Kinderprofil mit PIN und Zeitlimit. Handy als Fernbedienung und „Am TV abspielen“ (Nuvio One 9.2 / 12.2). Zurück zur vorigen Version, wenn die App nicht startet. „Zu live“.
- Aus Nuvio KE (GPL-3.0, sehr gründlich gebaut): Warnung, wenn die Datei viel länger oder kürzer ist als der Titel; Gründe für Fehler im Klartext (Webseite statt Video, Anmeldeseite, zu langsam); ein paar Sekunden zurück nach längerer Pause; Netzwerk-Einstellung je Film nach gemessener Geschwindigkeit; Diagnose „warum wurde die App beendet“; Sicherung mit PIN; Profil-PIN als Tastenfolge; Altersgrenze je Profil.
- Aus dem ysosrs-Fork (GPL-3.0): kleinerer Puffer beim Start, wenn das Gerät zuletzt an Speichermangel gestorben ist; Pause bleibt Pause, wenn HDMI kurz weg ist.
- SkipDB: offene Zeiten für Intro, Rückblick und Abspann, als weitere Quelle prüfen.
- Im Wochencheck dazu: Nuvio-KE, NuvioTV-Fork (ysosrs), velvet, Lumora, notflix, nuviofy, StreamVault-IPTV, tortuga, OpalPlayer.

## Nach 0.6.13 zuerst: 4K und Geräte
- Jedes Gerät kennt seine Grenze (Decoder und Bildschirm). Passende Fassung zuerst, nichts ausblenden
- Jellyfin/Emby: Grenze im Geräteprofil mitschicken (CodecProfiles Width/Height), damit der Server umrechnet, falls erlaubt
- Kein Bild beim Start: nächste passende Quelle, gleiche Stelle. Langes Ruckeln: „Auf 1080p wechseln?“
- Knopf „Alle Geräte anmelden“ über Quick Connect
- Spiele: eigene Grafik je Spiel (Ansage am Bildschirm über dem Titel, klein in der Handy-Liste: Symbol links, Schalter rechts) statt Emojis; roter Kreis der Buzzer-Ansage ist oben und rechts abgeschnitten. Entwürfe zuerst zeigen
- Quiz: Auswahlfragen immer mit vier Antworten, nie drei (ergänzen oder weglassen); Ausnahme Wahr/Falsch und ähnliche Formen
