# Optimus Launcher — featurelijst

Eén plek met wat er **is**, wat **nog op de lijst** staat en wat **geschrapt** is.
Bijwerken bij elke release die iets toevoegt, wijzigt of laat vallen.

Apparaat: Optimus Black (FlyAudio-ROM, RK3326, Android 8.1, 1280x720), Toyota RAV4 2003.
Laatste versie bij het bijwerken van deze lijst: **0.0.89**.

---

## ✅ Aanwezig

### Startscherm (cockpit)
- Eigen HOME-launcher in jaren-80 LED-cockpitstijl (getekende `CockpitView`)
- Klok + datum, grote GPS-snelheid, kompasband bovenin (GPS-koers)
- Ritregel: km, gem./max. snelheid, liters, kosten
- Verbruik groot als km/l, l/100 km klein eronder
- LED-balken voor accu en tank (rood → oranje → groen)
- Statuslampjes (o.a. GPS, internet, licht, versterker, werkrit)
- Accuspanning (alleen bij contact aan; onbetrouwbare waarde na wakker worden verborgen) + accuwaarschuwing (driehoek)
- Knoppen: Android Auto (CarLetter; lang = play/pauze), Radio, EQ, Tanken, Apps, RIT
- Android Auto-knop wordt "Offline navigeren" (Organic Maps) als AA na 30 s niet verbindt
- KITT-scanner (bij geluid 1x heen en weer, dan 15 s rust; waarschuwingspuls)
- Thema's: LED Cockpit, VFD Dash, Neon Grid
- Taal Nederlands / Engels (eenheden blijven km/h)
- App-raster met iconen (lang indrukken = naam)

### Menu
- Tabbladen met: thema, taal, tanken, onderhoud, rittenlog, highscores, vaste locaties, geluid (EQ/balans, speakertest), systeem
- Update zoeken (GitHub Releases), logs naar USB, debugscherm

### Ritten & verbruik
- GPS-rittracker als voorgrond-dienst (`TrackerService`)
- Rit sluit af bij contact uit / lange stilstand; ritsamenvatting (venster + melding)
- Rittenlog + routes (`TripLog`, `TripLogActivity`), top 5 zuinigst / langst
- Gecombineerde rijstijlscore + highscores
- Tik op het vak DEZE RIT: samenvatting van de lopende rit (of de vorige rit als er niets loopt); tik op de kaart = opslaan als werkrit (of ongedaan maken)
- Werkritten (RIT-knop): aparte registratie "spoonpaco-ritten" met begin/eind, afstand en coördinaten; knop gaat na elke rit vanzelf uit
- Vaste locaties opslaan met één druk ("+ HIER OPSLAAN")
- Zakelijke km + aftrek per km
- Verbruiksschatting (snelheidscurve + stationair + optrekken), zelfkalibrerend via vol-tot-vol tanken; kalibratie met echte kilometerstand als die is ingevuld
- Tanken invoeren: liters of "vol" (57 l), prijs, kilometerstand (mag leeg)
- Onderhoudsteller: olie en APK (km en datum, "te laat"-melding)

### Zwevende vensters (over Android Auto)
- Zwevend snelheidsvenster: in-/uitklappen met tik, versleepbaar, lang = naar launcher
- Zwevende mediakaart (titel, artiest, album, knoppen; groot maken = muziekscherm)

### Muziek
- Eigen muziekspeler voor USB-stick (`MusicPlayer`)
- Muziekscherm: artiest → album → nummers, genre-sortering, zoeken
- "Nu speelt" in de kompasband met lopende tekst; vegen = vorige/volgende, lang = pauze
- Hervatten na contact aan (instelbaar), positie en volgorde bewaard
- Albumhoes uit het bestand, anders een bewegende synthwave-zonsondergang
- Index wordt bijgewerkt bij stick erin/eruit; stopt na 5 fouten op rij
- Bluetooth-media (`BtMedia`) als bron

### Video
- Videospeler met ondertitels (`Subtitles`)
- Blokkeert tijdens het rijden (fail-safe: blijft dicht zonder verse GPS)

### Systeem & beheer
- Opstartfilmpje ook bij wakker worden uit slaap (`WakeAnimActivity`)
- Autolog: autodata uit logcat naar dagbestanden (MCU-berichten, contact, licht, accu, GPS); ruisfilter
- Power-log (`power.txt`): opstart, slaap, scherm, contact, GPS-tijden, accu; versie bij elke dienststart
- Crashlog met versie
- Debugscherm (klok lang indrukken): GPS-satellieten, IP/ADB/root, CPU-temp, RAM, opslag, autolog, laatste crash
- Eigen klok via GPS-tijd (tabletklok klopt niet zonder internet); weigert onzintijden
- GPS-bewaking na wakker worden: meldt "nog geen positie", vraagt GPS elke 6 min opnieuw aan
- Nep-posities genegeerd (te oud, < 3 satellieten, geen satellietinfo)
- Zelf-update via GitHub Releases (één tik op Installeren)
- **USB-stick:**
  - logs naar de stick (max. 1x per dag, laatste 3 mappen)
  - update van de stick: hoofdmap of `OptimusUpdate/`; alleen deze app met eigen handtekening en hogere versie; ook bij contact aan; wacht tot stilstand; zelfde versie max. 1x per 6 uur
- Afstandsbediening voor troubleshooting via adb (`RemoteActivity`: tap, swipe, dump, menu, open …)
- Zuinig tekenen: alleen veranderde stukken scherm opnieuw tekenen, geen loops in rust

---

## 📋 Nog op de lijst

| Feature | Notitie |
|---|---|
| Verbruik via VSP-model | Vehicle Specific Power (EPA MOVES / MOVESTAR) uit snelheid, optrekken en helling; tanken blijft de correctie |
| Waarschuwingen "bucket A" | Snelheidslimiet + te hard (OSM maxspeed), vaste flitsers/trajectcontrole uit OSM — offline |
| Lage brandstof → dichtstbijzijnde tankstation | Offline (OSM) |
| Pauzesuggestie bij lange rit | |
| Q-Park | Nog geen keuze: EasyPark/ANWB Onderweg via AA, of telefoonspiegel (Screen2Auto / eigen scrcpy-spiegel, optie D) |
| Handrem-signaal | Niet gevonden; komt waarschijnlijk niet bij de tablet aan |
| Echt verbruik via OBD | Overweging: USB-OBD-kabel (ELM327 USB) |
| GPS-hulpgegevens (tijd/baan) injecteren | Testen of de ontvanger het accepteert als er wifi/hotspot is |
| Bloatware twijfelgevallen | Galerij, Video, Bestandsbeheer, AUX, videooutput, CarVideo, FlyMusic — pas na keuze van Mick |
| Dubbele artiest in muziekindex | Bv. "ANTHONY ROTHER" 2x — tags/index nakijken |
| Speaker links voor doet het niet | Oorzaak onbekend (hardware?) |

### Hardware / buiten de app
- **GPS-antenne:** het signaal is zwak (max. ~35 dBHz). Antenne beter plaatsen of vervangen
- **Accu laten testen:** de startdip is ~9,4 V
- **Pre-Android bootlogo:** pas na een volledige firmware-backup

---

## ❌ Geschrapt / vervallen
- Telefoon-, muziek- en navigatieknoppen voor Spotify, Google Maps en BtPhone: dat loopt via Android Auto
- Flitsmeister (statusbalk, autostart, meldingen)
- Optimus Link (telefoon-GPS via Bluetooth/UDP): de GPS-antenne werkt
- HERE WeGo (vereist nieuwere Android); Google Maps op de tablet
- Nachtmodus bij koplampen
- Berichten voorlezen / spraakantwoorden, "nu speelt"-balk van AA
- "Waar staat mijn auto"-push (dat doet AA/Google Maps)
- Files/weer op route (geen internet tijdens AA)
- Hotspot-automatisering
- Lichtere opstartanimatie (de 26 MB-versie blijft)
- Rit voortzetten na herstart; locale-test voor de FlyAudio-EQ-crash
- Stil installeren via device owner (optie B): er is gekozen voor één tik
