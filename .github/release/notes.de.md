## 0.6.10

**Ein Aussehen**
- Überall 4R0S in Graphit: App-Symbole, Kachel am Fernseher, Startbild, Installationsfenster und der Name auf allen Geräten
- Überschriften, Menü und Knöpfe haben die Schrift des Logos. Alles Längere bleibt so gut lesbar wie bisher

**Filmreihen**
- Selbst sortieren und auswählen, welche zu sehen sind. Die Reihenfolge ist auf allen deinen Geräten gleich, jedes Profil hat seine eigene

**Live TV**
- Zugang hinzufügen: Ein Server allein wird als Anmeldung erkannt, und die App fragt nach Name und Passwort. Zugänge werden gefunden, egal wie sie geschrieben sind, auch als zwei lose Wörter neben drei Adressen. Von mehreren Servern wird der genommen, der antwortet
- Am PC und Handy stellt ein Tipp die Art um, falls sie doch einmal nicht stimmt

**Außerdem**
- Jellyfin: Meldest du dich auf einem Gerät neu an, übernehmen es alle anderen von selbst. Bisher konnte ein Gerät die neue Anmeldung mit seiner alten überschreiben
- Fernseher: Eine einzelne Ablehnung des Servers meldet dich nicht mehr ab, und falls es doch passiert, bleibt alles am Gerät
- Streaming-Dienste: alle Zeichen einfarbig und einheitlich
- Weiterschauen zeigt auf jedem Gerät, wie viele Folgen noch kommen
- „Nur dieses Gerät bestimmt“ lässt die Startseite in Ruhe: Jedes Profil sortiert seine eigene, auf jedem Gerät
- Quiz: Musik und Filme zeigen in Prozent, wie weit sie geladen sind, und sagen genau, welcher Server warum nicht antwortet. Die Suche nach Musik ist für den Server viel leichter
- Live TV am PC: Ein Fehler im Hintergrund reißt die App nicht mehr mit. Und wenn doch etwas Schweres passiert, öffnet sie sich von selbst wieder
- Musik fürs Quiz wird Künstler für Künstler geholt, auch aus riesigen Sammlungen, und kann nach den ersten Songs losgehen
- Kommt statt einer Senderliste eine Webseite, sagt die App, welche
- Live TV am PC öffnet den letzten Sender im kleinen Bild statt im Vollbild, und der Wechsel hält bei großen Listen nicht mehr auf
- Quiz: viel mehr Witze und Text. Die Showmaster reagieren auf das, was gerade passiert, reden miteinander, und nach der Siegerehrung gibt es eine Statistik
- Live TV am PC: Eine Quelle, die nicht antwortet, lässt nicht mehr bei jedem Öffnen alle anderen neu laden

## 0.6.9

**Startseite**
- Eine Leiste mit den Streaming-Diensten deines Landes unter dem großen Bild. Tipp auf einen Dienst und du siehst seine Filme und Serien. Ein und aus, welche Dienste und in welcher Reihenfolge: alles in den Einstellungen. Braucht deinen TMDB-Schlüssel
- Filmreihen sehen am PC und Handy aus wie am Fernseher und gehen auch so: eine Karte in der Farbe der Reihe mit ihrem Zeichen, und eine Straße, auf der jeder gesehene Titel den nächsten freischaltet. Mit Fortschritt, Kapiteln, Figuren und den Reihenfolgen. Eigene Reihen bekommen genau dasselbe
- Das große Bild oben mischt jetzt alle Kataloge, für die Platz ist, statt nur der ersten zwei. Welche das sind, steht in den Einstellungen der Startseite

**Live TV**
- Listen auf Servern, die von http auf https weiterleiten, behalten die Anmeldung. Bisher kam dort die Webseite des Anbieters statt der Liste
- Der PC fragt einen Server nicht mehr zuerst nach einer Webseite
- Der Pfeil neben einer Quelle liest nur diese eine, egal wie alt die anderen sind
- Das Fenster „Sender weiterlaufen lassen?“ am PC ist dunkel wie alles andere

**Quiz**
- Zwei neue Showmaster: Graf Ego von Eigenlob und Victoria von Obenherab. Einer von beiden oder beide im Wechsel, zu wählen, wenn alle dazukommen
- Neue, natürliche Stimmen, zehn zur Auswahl. Der PC lädt sie von selbst, Fernseher und Handy, sobald du einen Showmaster wählst. Ist ein Gerät zu langsam dafür, spricht weiter seine eigene Stimme
- Witze zwischendurch, gute und schlechte
- Runden aus der eigenen Sammlung haben immer ihren Platz: spielbar, wird geladen oder mit dem Grund, warum nicht. Was einmal gefunden wurde, ist beim nächsten Mal sofort da

## 0.6.8

- Am PC oder Handy abgemeldet? Die App sagt es jetzt und fragt nach der Anmeldung. Alles auf dem Gerät bleibt. Bisher lief sie einfach weiter, ohne deine Geräte abzugleichen
- Unter Einstellungen → Konto gibt es dafür den Knopf „Anmelden“
- „Mein Setup für alle übernehmen“ und „Nur dieses Gerät bestimmt“ sagen klar, wenn die Anmeldung fehlt
- Auf den Postern steht die Bewertung jetzt rechts, der Streaming-Dienst bleibt links

## 0.6.7

**Alle deine Geräte**
- „Nur dieses Gerät bestimmt“: ein Schalter, und Quellen, Reihenfolge, Startseite, Plugins und Live TV kommen nur noch von diesem Gerät. Kein anderes kann sie überschreiben. Favoriten, Verlauf und Anmeldungen bleiben bei jedem
- Die Anmeldung am PC hat einen eigenen Platz. Eine andere App mit demselben Unterbau kann dich nicht mehr abmelden. Nach diesem Update kann noch einmal eine Anmeldung nötig sein
- Geht eine Anmeldung doch verloren, bleibt alles am Gerät und nichts muss neu geladen werden

**Quellen und Plugins**
- Angepinnte Quellen stehen wirklich ganz oben
- Plugins gehen auch ohne TMDB-Schlüssel: Die Nummer des Titels kommt von Wikidata
- Kleine TV-Sticks geben langsamen Plugins mehr Zeit

**Live TV**
- Jeder Zugang ist eine eigene Kategorie mit Senderzahl, Favoriten und Zuletzt stehen darüber
- Ein neuer Link lädt nur sich selbst, deine Sender bleiben sichtbar
- Am PC steht neben jeder Quelle, was gerade passiert, oder in klaren Worten, was schiefging
- Listen, die ein Server nur VLC oder Kodi gibt, laufen jetzt auf jedem Gerät
- Sport: auswählen, welche Zugänge nach Spielen durchsucht werden
- Kleinen Sticks geht bei vielen Listen und bei der Suche nicht mehr der Speicher aus: Deine eigenen Sender, Favoriten und deine Sprache kommen zuerst, für den Rest gibt es eine Grenze

**Fernseher als Empfänger**
- Archi OS am Fernseher oder Stick taucht am PC und Handy beim TV-Symbol auf, und in Windows unter „Wiedergeben auf“. Gleiches WLAN, App offen, nichts einzustellen

**Startseite, Suche und Bibliothek**
- Poster zeigen Bewertung und Streaming-Dienst, abschaltbar. Die Dienste kommen von JustWatch über TMDB und brauchen deinen TMDB-Schlüssel
- Entdecken mischt mehrere Kataloge
- Am Fernseher stehen die Listen der Bibliothek nebeneinander und die Auswahl der Suche über dem Feld

**Jedes Gerät in seinem Tempo**
- PC und Handy erkennen, wie stark sie sind. Ruckelt es, schalten sich Effekte von selbst zurück
- Die Einstellungen laufen auf kleinen Sticks flüssiger
- Die Fernbedienung springt beim Aktualisieren nicht mehr ins Menü

**Außerdem**
- Anfragen tragen das Zeichen von Seerr
- „Entdecken“ in den Einstellungen: acht kurze Rundgänge
- Neuerungen nach einem Update stehen in deiner Sprache
- Quiz: zwölf neue Gesichter und eigene Zeichnungen statt Emojis am Handy

## 0.6.6

**Startseite und Kataloge**
- Kataloge sind nach Add-on gruppiert: eine Zeile klappt auf, schaltet und verschiebt alle auf einmal oder nur einen
- Filmreihen in der richtigen Reihenfolge, jetzt auch am PC und am Handy, und mit eigenen Reihen
- „Mein Setup für alle übernehmen“: Kataloge und Einstellungen des Hauptprofils für alle anderen Profile
- Trailer in deiner Sprache, wo es einen gibt

**Live TV**
- Öffnet sofort den letzten Sender im Vollbild
- Der PC fragt beim Verlassen, ob der Sender in einem kleinen Fenster weiterlaufen soll

**Quiz**
- Duelle zwischendurch, Nervensägen fürs Handy der anderen, fünf Stimmen und zwölf Arten
- Deutlichere Auflösung, fairere Punkte, große Siegerehrung
