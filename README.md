# News und Podfang

Zwei Android-Apps (ab Android 8.0) aus einer Codebasis, geschrieben in Kotlin mit Jetpack Compose:

- **News**: RSS-/Atom-Reader
- **Podfang**: Podcast-App

Beide lassen sich nebeneinander installieren und haben getrennte Daten.

## Module

| Modul | Inhalt |
|---|---|
| `core` | Gemeinsamer Kern: Feeds, Datenbank, Nextcloud-Sync, OPML, Bildschirme, Wiedergabe |
| `app` | **News**: Paket `io.github.mohnstollen.news`, ohne Podcast-Funktionen, mit Widget |
| `podfang` | **Podfang**: Paket `io.github.mohnstollen.podfang`, eigenes Symbol, Player-Widget |

Was die Apps unterscheidet, steht in `core/…/AppFeatures.kt`: ob Podcast-Funktionen da sind,
einige Bezeichnungen („Alle Artikel“ / „Alle Folgen“) und der Nextcloud-Ordner. Die
App-Module wählen ihre Variante in ihrer Application-Klasse und entfernen in ihrem Manifest, was
sie nicht brauchen.

## Funktionen beider Apps

- **Feeds** hinzufügen (mit Prüfung der Adresse; bei einer normalen Website wird der Feed
  gesucht), bearbeiten, in Ordner sortieren und löschen
- **Anzeige**: alle Einträge, ein einzelner Feed oder die gemerkten; Sortierung nach
  Datum (neueste oder älteste zuerst); Schnellfilter für Ungelesene, Einträge der letzten
  drei Stunden und einen Ordner
- **Gelesen-Status**: automatisch beim Vorbeiscrollen (abschaltbar), per langem Druck,
  oder alle Einträge der aktuellen Ansicht auf einmal
- **Aufgeräumte Liste**: gelesene Einträge verschwinden nach einstellbarer Zeit aus den Listen
  (Standard: ein Tag) und bleiben über die Suche auffindbar
- **Archiv**: in der Liste nach links wischen (oder im Eintrag oben archivieren), damit er aus allen
  Listen verschwindet. Mit „Rückgängig“, über das Archiv im Menü und über die Suche zurückzuholen
- **Merken** (Stern), **Notiz** (Stift) und **Teilen**
- **Offline**: alles liegt in einer lokalen Datenbank. Der **Volltext** der verlinkten Seite
  lässt sich pro Eintrag laden oder pro Feed automatisch bei jedem Update
- **Aktualisierung** im Hintergrund in einstellbarem Intervall (Standard 60 Minuten, auf Wunsch
  nur im WLAN) oder nur manuell
- **Große Feeds** (langjährige Podcasts) werden bis 10 MB gelesen; reicht das nicht, fehlen die
  ältesten Einträge
- **Suche** über Titel, Text, Volltext und Notizen
- **Benachrichtigung** bei Neuem nach einem Hintergrund-Update (abschaltbar, auch pro Feed)
- **OPML** Import und Export
- **Nextcloud** (WebDAV): gleicht Feeds, gemerkte Einträge, Notizen und die Warteschlange zwischen Geräten ab. News
  nutzt standardmäßig den Ordner „News“, Podfang „Podfang“, damit sich die Abos nicht vermischen

## Nur News

- **Neue Folgen melden**: nach einem Hintergrund-Update, pro Podcast an- und abschaltbar mit der Glocke in
  seiner Übersicht. Eine Folge mit Cover und den Knöpfen „Abspielen“ und „Einreihen“, mehrere mit
  „Alle einreihen“ (älteste zuerst); Texteinträge ohne Audiodatei werden nicht gemeldet
- **Android Auto**: Warteschlange, Neu und Podcasts (als Cover-Raster) zum Durchblättern, mit Cover,
  Restzeit und Hörfortschritt; Abspielen wie in der App (gespeicherte Stelle, oben in die Warteschlange),
  nächste/vorherige Folge, 10 s zurück und 30 s vor. Sprachbefehle („Spiele Lage der Nation auf
  Podfang“) finden den Podcast (neueste ungehörte Folge) oder eine Folge nach ihrem Titel; ohne
  Treffer geht die Warteschlange weiter. Play ohne geladene Folge macht dort weiter, wo die
  Warteschlange steht. Ohne Play Store muss in Android Auto unter Entwicklereinstellungen
  „Unbekannte Quellen“ an sein
- **Widget** für den Startbildschirm mit den neuesten ungelesenen Artikeln aller Feeds, eines
  Ordners oder eines einzelnen Feeds (pro Widget wählbar, auch mehrere nebeneinander) und mit
  eigenem, einstellbarem Aktualisierungsintervall

## Nur Podfang

- **Ablauf einer Folge**: Neue Folgen landen unter **Neu** (dem Eingang). Nach rechts wischen,
  herunterladen oder abspielen bringt sie in die **Warteschlange**, nach links wischen ins **Archiv**
  („nicht interessiert“). Eingereihte Folgen werden im WLAN geladen; heruntergeladene werden
  eingereiht (beides abschaltbar). Zu Ende gehört verlässt eine Folge die Warteschlange, die Datei wird
  auf Wunsch gelöscht
- **Tabs** unten: Neu, Warteschlange, Podcasts (Cover-Raster der Abos) und „Mehr“ (Einstellungen,
  Verlauf, Statistik, Podcasts entdecken, Gemerkt, Archiv). Kein Seitenmenü
- **Podcast-Übersicht**: Cover, Erscheinungsrhythmus und alle Folgen mit Abspielen, Herunterladen und
  Einreihen; Einstellungen des Podcasts und Abbestellen. Aus jeder Folge erreichbar
- **Podcasts-Tab sortieren, filtern und durchsuchen**: alphabetisch, nach neuester Folge oder nach Zahl
  ungehörter Folgen; Filter „Neu in 7 Tagen“ und „Neu in 30 Tagen“ (nach der neuesten Folge). Die Wahl
  bleibt gespeichert. Die Suche (Lupe) findet Podcasts nach Name oder Ordner, ohne auf Groß-/Kleinschreibung
  und Akzente zu achten („lohr“ findet „Löhr“), und sucht dabei in allen Abos, unabhängig vom Filter
- **Updates pausieren** pro Podcast (Knopf in seiner Übersicht): Er wird beim Aktualisieren übersprungen,
  erscheint im Raster blasser mit Pause-Zeichen; die Folgen bleiben. Datenbank Version 10
- **Pro Podcast**: eigene Geschwindigkeit (eine Änderung im Player gilt dann nur für diesen Podcast) und
  „Anfang überspringen“ (10 bis 90 Sekunden, für Intro oder Werbung; nur bei noch nicht begonnenen
  Folgen). Unter den Einstellungen des Podcasts in seiner Übersicht
- **Cover**: in den Listen als Vorschaubild, groß im Player und klein im Mini-Player; zwischengespeichert,
  also auch offline sichtbar
- **Kapitel** im Player: aus dem Feed (Podlove Simple Chapters), aus einer verlinkten Kapiteldatei
  (Podcasting 2.0) oder aus der MP3-Datei (ID3); aktuelles Kapitel, Liste zum Springen, vorheriges
  und nächstes Kapitel
- **Wiedergabe** im Hintergrund mit Mini-Player, Player mit Positionsregler und
  Geschwindigkeitsregler (0,5× bis 3× in Schritten von 0,1, „Normal“ setzt auf 1× zurück; in der Folge
  auch direkt umschaltbar), 10 s zurück / 30 s vor, Steuerung über
  Benachrichtigung, Sperrbildschirm, Kopfhörer und Bluetooth. Auf dem Sperrbildschirm und in der
  Benachrichtigung: vorherige/nächste Folge (aus der Warteschlange), 10 s zurück und 30 s vor; welches
  Paar neben Play liegt, ist einstellbar (manche Handys zeigen dort nur zwei Knöpfe); zurück liegt immer links
  von vor, wie im Player der App. Jede Folge merkt
  sich, wo sie aufgehört hat; zu Ende gehörte Folgen gelten als gelesen
- **Android Auto**: Warteschlange, Neu und Podcasts (als Cover-Raster) zum Durchblättern, mit Cover,
  Restzeit und Hörfortschritt; Abspielen wie in der App (gespeicherte Stelle, oben in die Warteschlange),
  nächste/vorherige Folge, 10 s zurück und 30 s vor. Sprachbefehle („Spiele Lage der Nation auf
  Podfang“) finden den Podcast (neueste ungehörte Folge) oder eine Folge nach ihrem Titel; ohne
  Treffer geht die Warteschlange weiter. Play ohne geladene Folge macht dort weiter, wo die
  Warteschlange steht. Ohne Play Store muss in Android Auto unter Entwicklereinstellungen
  „Unbekannte Quellen“ an sein
- **Widget** für den Startbildschirm, ein Widget für alle Größen: ab 2×1 Cover, Folge und Play/Pause,
  ab 4×1 zusätzlich 10 s zurück, 30 s vor und nächste Folge, ab 4×2 die nächsten drei Folgen der
  Warteschlange. Zeigt die laufende Folge mit verbleibender Zeit (läuft beim Abspielen mit) oder, wenn
  nichts geladen ist, die erste der Warteschlange; Play startet sie. Cover oder Titel öffnen den Player,
  eine Folge der Liste ihre Seite
- **Downloads**: Folgen pro Stück herunterladen (Knopf in der Folge) oder pro Podcast automatisch nach
  jedem Update, einstellbar schon beim Abonnieren oder später unter Podcasts verwalten → Podcast
  antippen. Standardmäßig nur im WLAN; unterbrochene Downloads laufen weiter, wo sie aufgehört haben.
  Gehörte Folgen werden auf Wunsch gelöscht, auf Wunsch schon kurz vor dem Ende („Abspann
  überspringen“: die letzten 10 bis 120 Sekunden zählen als gehört); Belegung und „Alle löschen“
  unter Einstellungen → Podcasts
- **Warteschlange**: Länge jeder Folge, ein Balken für das schon Gehörte, und die verbleibende Gesamtzeit; nach rechts wischen schiebt ans Ende
  („später“), nach links wischen nimmt heraus (mit Rückgängig); Reihenfolge mit Pfeilen ändern.
  Die laufende Folge bleibt drin, bis sie zu Ende gehört ist. Danach (und bei „nächste Folge“) kommt die,
  die in der Liste auf sie folgt; am Ende der Liste geht es oben mit den übrigen weiter.
  Längen, die der Feed nicht nennt, lernt die App beim Abspielen
- **Downloads nacheinander**: eine Folge nach der anderen, in der Reihenfolge der Warteschlange, damit bei
  langsamer Verbindung die nächste Folge zuerst fertig ist. Wartende Downloads zeigen, worauf sie warten:
  ein WLAN-Symbol bei „nur im WLAN“ (antippen: „Jetzt über Mobilfunk laden“ für diese eine Folge oder
  abbrechen), sonst einen ruhigen Ring; in der Warteschlange steht es auch als Text („wartet auf Netz“,
  „lädt 23 %“). Sperrt Android mobile Daten im Hintergrund für die App oder ist der Speicher fast voll,
  sagt die Warteschlange das. Selbst angestoßene Downloads bittet die App, sofort zu starten. Wird „nur
  im WLAN“ umgeschaltet, gilt das sofort auch für wartende Downloads
- **Downloads**: Knopf an jeder Folge. Übersicht aller heruntergeladenen Folgen mit Gesamtlänge und
  Speicherbedarf unter Einstellungen → Podcasts → „Ansehen“
- **Sleep-Timer** im Player: 5 bis 90 Minuten oder bis zum Ende der Folge, mit sanftem Ausblenden
- **Verlauf**: die gehörten Folgen nach Tagen, neueste zuerst, mit Hörzeit; wieder abspielen oder einreihen.
  Mit Nextcloud-Synchronisation von allen Geräten. Folgen, die nicht mehr in der App sind, fehlen
- **Statistik**: Hörzeit dieser Woche, dieses Monats, dieses Jahres und insgesamt, Lieblingspodcast,
  meistgehörte Podcasts, die letzten 7 Tage, zu Ende gehörte Folgen und durch Geschwindigkeit
  gesparte Zeit. Bleibt erhalten, wenn ein Podcast abbestellt wird. Mit Nextcloud-Synchronisation
  zählt sie alle Geräte des Kontos zusammen
- **Podcasts entdecken**: Suche im öffentlichen Podcast-Katalog von Apple und Vorschläge passend zu den
  abonnierten Podcasts („Weil du … hörst“): gleiche Kategorie, Themen aus den Folgentiteln, für alle
  oder einen ausgewählten Podcast. Ein Tipp auf einen Podcast zeigt die letzten Folgen und wie oft er
  erscheint. Fragt den Katalog nur auf Knopfdruck; dabei gehen Podcast-Namen und Stichwörter an Apple,
  ohne Konto. Dazu die Podcast-**Charts** von Apple (Top 50 des Landes) und von **ARD Sounds** die Charts und
  „Neu dabei“, wie sie dort auf der Startseite stehen. Ein Tipp sucht den Feed des Podcasts und zeigt ihn;
  was es nur in ARD Sounds gibt, hat keinen Feed und öffnet sich dort
- Spricht von Folgen und Podcasts statt von Artikeln und Feeds; kein Volltext, kein Artikel-Widget

## Bauen

Benötigt JDK 17 oder neuer und das Android SDK (Plattform 35).

```bash
./gradlew :app:assembleDebug :podfang:assembleDebug
```

Die APKs liegen danach unter `app/build/outputs/apk/debug/app-debug.apk` (News) und
`podfang/build/outputs/apk/debug/podfang-debug.apk` (Podfang).

```bash
./gradlew :core:testDebugUnitTest
```

## Releases und F-Droid

Bei jedem Push auf `main` baut der Workflow `Build` signierte Release-APKs. Für jede App, deren
Code sich seit ihrem letzten Release geändert hat, legt er ein GitHub-Release an
(`news-v1.9.<Lauf>` mit `news.apk`, `podfang-v1.1.<Lauf>` mit `podfang.apk`). Der `versionCode`
ist die Laufnummer des Workflows und steigt damit von selbst. Von dort übernimmt das
[F-Droid-Repo](https://mohnstollen.github.io/fdroid/) beide Apps.

Dafür braucht das Repo unter *Settings → Secrets and variables → Actions* den Release-Schlüssel
(PKCS12, Alias `release`, ein Schlüssel für beide Apps):

- `ANDROID_KEYSTORE_BASE64`: der Schlüssel, Base64-kodiert (`base64 -w0 news-release.p12`)
- `ANDROID_KEYSTORE_PASSWORD`: sein Passwort

Ohne diese Secrets entstehen nur Debug-APKs und keine Releases. Den Schlüssel nie wechseln, sonst
lassen sich Updates nicht mehr über die installierte App installieren. Lokal signiert Gradle mit
denselben Werten, wenn `ANDROID_KEYSTORE_FILE` (Pfad) und `ANDROID_KEYSTORE_PASSWORD` gesetzt sind.

`fdroid/news-icon.png` und `fdroid/podfang-icon.png` sind die Launcher-Icons als PNG für F-Droid,
das die Vektor-Icons der Apps nicht darstellen kann. Bei einem neuen Icon bitte mit erneuern.

**Update-Check in den Apps**: Einmal am Tag (beim Hintergrund-Update) sehen die Apps in der öffentlichen
Release-Liste auf GitHub nach, ob es eine neuere Version mit ihrem Tag gibt, und melden sie einmal per
Benachrichtigung; ein Tipp lädt die APK herunter. Wer über F-Droid aktualisiert, kann ihn unter
Einstellungen → App abschalten; dort stehen auch die installierte Version und „Jetzt prüfen“.

## Nextcloud-Synchronisation

In der App unter **Einstellungen → Nextcloud-Synchronisation** einer von drei Wegen:

- **„Mit Nextcloud anmelden“** (am einfachsten): Server-Adresse eintragen, antippen, auf der
  Anmeldeseite der Nextcloud anmelden und „Zugriff gewähren“ (Login Flow v2). Die App erhält ein
  eigenes App-Passwort „News (Android)“ bzw. „Podfang (Android)“, speichert alles und synchronisiert. Die Seite öffnet sich
  als Custom Tab über der App; nach dem Schließen ist man zurück.
- **„Mit QR-Code anmelden“**: In Nextcloud unter **Persönliche Einstellungen → Sicherheit** ein
  App-Passwort erstellen und **„QR-Code für mobile Apps anzeigen“**, dann den Code scannen.
- **Von Hand**: Server-Adresse, Benutzername und App-Passwort eintragen.

Bei den ersten beiden Wegen werden Server, Benutzer und Passwort übernommen und gleich
synchronisiert. Der Text des QR-Codes (`nc://login/…`) lässt sich alternativ ins Feld
„Server-Adresse“ einfügen.

Die Kamera wird nur für den Scan gebraucht (CameraX und ZXing, ohne Google-Dienste). Meldet man
sich mit einer E-Mail-Adresse an, ermittelt die App beim ersten Sync die Nextcloud-Benutzer-ID
für den WebDAV-Pfad.

Die App legt im gewählten Ordner zwei Dateien an:

- `news-sync.json`: Feeds (inklusive gelöschter, damit sie nicht zurückkommen), gemerkte
  Artikel und Notizen. Bei Konflikten gewinnt pro Feed bzw. Artikel die jüngste Änderung.
  Dazu die **Warteschlange** mit ihrer Reihenfolge: Hier gilt die zuletzt geänderte als Ganzes.
  Folgen, die ein Gerät noch nicht geladen hat, kommen mit Titel und Audiodatei mit und lassen
  sich gleich abspielen bzw. werden wie andere eingereihte Folgen heruntergeladen. Was auf einem
  Gerät danach zu Ende gehört oder archiviert wurde, bleibt dort draußen. Beim ersten Abgleich nach
  dem Update gehen keine Folgen verloren: Die Warteschlangen werden zusammengeführt.
- `feeds.opml`: Kopie der Abonnements für andere Programme. Wird nur geschrieben, nie gelesen.
- `Statistik/<geräte-id>.json`: die Hörzeit dieses Geräts (pro Tag und Folge). Jedes Gerät
  schreibt nur seine eigene Datei und liest die der anderen; die Statistik zählt alle zusammen,
  eine auf mehreren Geräten gehörte Folge zählt dabei als eine. Wird die Datei eines
  ausrangierten Geräts gelöscht, fällt seine Hörzeit aus der Statistik.

**Wann synchronisiert wird** („Automatisch synchronisieren“): bei jedem Hintergrund-Update (Standard: alle
60 Minuten). Podfang zusätzlich beim Öffnen der App, etwa 5 Sekunden nach einer Änderung an der
Warteschlange, beim Pausieren und beim Herunterziehen der Liste. Ohne Netz wird es nachgeholt; „Nur im WLAN“ gilt
auch hier, außer beim Herunterziehen.

Der Gelesen-Status wird nicht synchronisiert. Das Passwort wird verschlüsselt im Android
Keystore abgelegt.

**Podfang mit gPodder Sync**: Ist auf dem Server die Nextcloud-App
[gPodder Sync](https://apps.nextcloud.com/apps/gpoddersync) installiert, gleicht Podfang bei jedem
Sync zusätzlich Abos und Hörstand über deren Schnittstelle ab, dieselbe, die AntennaPod und andere
Podcast-Apps nutzen. Abos gehen in beide Richtungen; Hörposition und „gehört“ (bis kurz vor dem
Ende gehört) ebenso, wobei pro Folge die jüngste Änderung gilt. Beim ersten Abgleich bleiben die
Podcasts auf dem Handy erhalten und werden hochgeladen. Fehlt die App auf dem Server, steht das unter
Einstellungen → Nextcloud-Synchronisation; der übrige Abgleich läuft weiter. Abschaltbar dort.

## Code im Kern

Pfade relativ zu `core/src/main/java/io/github/mohnstollen/news/`.

| Pfad | Inhalt |
| --- | --- |
| `AppFeatures.kt` | Was News und Podfang unterscheidet |
| `data/Database.kt` | Room-Datenbank: Feeds, Artikel, Warteschlange, Hör-Protokoll, Löschmarker, Suchindex |
| `data/Chapters.kt` | Kapitel aus Feed, Kapiteldatei und ID3 |
| `data/Recommendations.kt` | Podcast-Suche und Vorschläge über den Katalog von Apple |
| `data/Charts.kt` | Charts von Apple, Charts und Neues von ARD Sounds |
| `playback/` | Wiedergabedienst, Android-Auto-Mediathek und Cover, Downloads, Sleep-Timer (nur Podfang) |
| `data/FeedParser.kt` | RSS 2.0, RSS 1.0 (RDF) und Atom, Datumsformate |
| `data/Network.kt` | Abruf, Feed-Suche auf Webseiten, Volltext-Extraktion |
| `data/Opml.kt` | OPML lesen und schreiben |
| `data/Sync.kt` | WebDAV-Client und Abgleich |
| `data/GpodderSync.kt` | Abos und Hörstand mit der Nextcloud-App gPodder Sync (nur Podfang) |
| `data/NextcloudLogin.kt` | Anmeldung: Login Flow v2, Anmelde-QR-Code lesen und dekodieren |
| `data/Repository.kt` | Aktualisieren, Abonnements, Artikelstatus |
| `work/RefreshWorker.kt` | Hintergrund-Aktualisierung mit WorkManager |
| `work/SyncWorker.kt` | Abgleich beim Öffnen und kurz nach Änderungen (nur Podfang) |
| `work/Notifier.kt` | Benachrichtigung über neue Artikel bzw. Folgen, mit Knöpfen in Podfang |
| `widget/` | Startbildschirm-Widgets: Artikel mit Auswahl pro Widget (News), Player (Podfang) |
| `ui/QrScanner.kt` | Kamera-Ansicht für den QR-Code |
| `ui/` | Oberfläche: Artikelliste, Leseansicht, Feeds, Einstellungen |
