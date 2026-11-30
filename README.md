# ThemeparkCoasters

Achterbahnen für **Paper 26.3**: frei verlegbare Strecken (wie TC-Coasters), Züge mit echter Schwerkraft-Physik (wie TrainCarts)
und Fahrgeschäft-Schilder (wie TrainCarts-AdvancedSigns, aber deutlich erweitert) – alles in **einem** Plugin, ohne BKCommonLib.

Mitgeliefert: die fertigen Bahnen **Schwur des Kärnan** (Hansa-Park) und **Krake** (Heide Park) sowie ein Resource Pack mit dem
Kärnan-Zug aus Blockbench (Modell + animierte Bügel).

## Installation

1. `ThemeparkCoasters-x.y.z.jar` in den `plugins`-Ordner (Paper 26.3, Java 25).
2. Resource Pack in der `server.properties` eintragen:
   ```properties
   resource-pack=https://raw.githubusercontent.com/ERik6414/ThemeparkCoasters/main/ThemeparkCoasters-pack.zip
   resource-pack-sha1=<SHA1 aus tools/build_pack.py>
   ```
   Ohne Pack werden die Wagen automatisch aus Block-Displays gebaut (`models.use-resource-pack: false`).
3. Server starten, ingame: `/tpc ride build kaernan szenerie 1`

## Fertige Fahrgeschäfte

| Befehl | Bahn |
|---|---|
| `/tpc ride build kaernan [szenerie] [züge]` | Schwur des Kärnan – 73 m vertikaler Lift mit Rückwärts-Freifall, 97°-Drop, Herzfigur, Airtime-Hügel, Oktopus-Arme, überhöhte Kurve, Heartline Roll; 4 Wagen à 4 Sitze |
| `/tpc ride build krake [szenerie] [züge]` | Krake – 41 m Kettenlift, Haltebremse über dem 87°-Drop, Splash-Zone, Immelmann, Camelback; 3 Reihen à 6 Sitze |

Gebaut wird an deiner Position in Blickrichtung. `szenerie` setzt echte Blöcke (Stützen, Bahnsteig, Kärnan-Turm, Krake-Wasserbecken).
Mit `2` oder `3` Zügen fahren mehrere Züge mit Blockabschnitten (Station → Lift-Block → Bremsen-Block).
Die Layouts folgen den öffentlichen Eckdaten (Höhe, Länge, Elemente, Reihenfolge); exakte Baupläne sind nicht öffentlich.

Einsteigen: Rechtsklick auf einen Sitz, sobald die Bügel offen sind. Aussteigen geht nur mit offenen Bügeln.

## Strecken-Editor (`/tcc`, TC-Coasters-kompatibel)

`/tcc give` gibt den Editor. **Linksklick** wählt Nodes (Schleichen = hinzufügen), **Rechtsklick** führt den Modus aus,
**F** wechselt den Modus: Erstellen, Bewegen (halten = ziehen, Schleichen = einrasten), Neigen (±15°), Verbinden, Löschen, Schienenblock.

`undo · redo · copy · cut · paste · delete · select · list · info · lock · unlock · save · reload · export [nl2] · import ·
posx/posy/posz [add|align|average] · orientation · rail · animation <select|play|add|remove|clear> · sign <add|list|remove|clear> ·
destination · switch · style · render · deletecoaster`

* Strecken werden als CSV in `plugins/ThemeparkCoasters/coasters/<welt>/` gespeichert.
* NoLimits 2 CSV: `/tcc export nl2` bzw. Datei nach `import/` legen und `/tcc import datei.csv`.
* Strecken werden mit Block-Displays gezeichnet (Schienen, Mittelrohr, Querträger); Farben per `/tcc style`.
* Node-Animationen (Weichen, Kipp-/Fallstrecken): `/tcc animation add <name>` speichert die aktuelle Lage, `play` fährt sie ab.

## Züge (`/train`, TrainCarts-ähnlich)

`types · list · spawn <typ> [speed] · destroy [nearest|all|name*] · info · property <eigenschaft> <wert> · launch · stop ·
lapbar <auf|zu> · eject · enter · name · dest`

Eigenschaften: `gravity, friction, slowdown, maxspeed, playerenter, playerexit, keepchunksloaded, addtag, remtag, cleartags, destination, waitdistance`.
Eigene Zugtypen in `trains.yml` (Sitze, Abstände, Modelle, Bügel-Animation).

Physik: Schwerkraft entlang der mittleren Neigung aller Wagen (9,81 m/s²), Roll- und Luftwiderstand, Drehgestell-Tracking
(Wagen richten sich zwischen Vorder- und Hinterachse aus), Vorausschau-Bremsung auf Stationen und Haltepunkte, Chunk-Tickets.

## Schilder

Schilder stehen unter dem **Schienenblock** eines Nodes (wie bei TrainCarts/TC-Coasters) – oder direkt am Node als
virtuelles Schild: `/tcc sign add [+train] | station | 10s | 0.3`.

Zeile 1: `[train]` (Strom nötig), `[+train]` (immer an), `[!train]` (invertiert), `[-train]` (aus), `[/train]` `[\train]` `[/\train]`
(Redstone-Pulse), `[cart]` (pro Wagen), Richtungsfilter `[+train:ns]` / `:lrfb` / `:*`, Fernsteuerung `[train Name*]`.

**TrainCarts:** `station, launch/brake, destination, destroy, eject, enter, effect, sound, announce, animate, property, blocker,
waiter, mutex, spawn, switcher (Tag/Ziel/Zufall → nächste Weiche), skip, reverse, teleport, detector`

**AdvancedSigns (verbessert – keine Richtungszeile nötig):** `holdandrelease, enableslowdown, brakeandslow, freefall, parkbahn,
coaster` (Station mit Countdown-Bossbar, Bügeln, Redstone-Block für Tore)

**Neu:** `lift` (Kettenlift bis `lift | end`), `rollback` (Rückwärts-Freifall im Lift), `blocksection` (Blockbremse),
`trim`, `wait`, `splash`, `photo` (Onride-Foto), `title`, `music`, `countdown`, `gate`, `command`, `speedlimit`

Alle Schilder mit Erklärung ingame: `/tpc signs`.

## Resource Pack bauen

```
python tools/build_pack.py
```

Liest `models/kaernan_zug.bbmodel` (Blockbench, Generic Model), wandelt Wagen und Bügel in Java-Item-Modelle um
(Maßstab 0,5, Rotationen > 45° werden exakt in 90°-Drehung + Restwinkel zerlegt) und schreibt `resourcepack/` und
`ThemeparkCoasters-pack.zip` samt SHA-1.

## Bauen

```
mvn package
```
Benötigt Java 25. Ergebnis: `target/ThemeparkCoasters-1.0.0.jar`.

## Nicht enthalten (gegenüber TrainCarts)

Vanilla-Schienen/Minecarts, Lagerwagen-Schilder (craft, transfer, elevator, blockchanger), Ticket/Vault, Attachment-Editor-GUI,
Hastebin-Upload. Der Fokus liegt auf Achterbahnen und Fahrgeschäften.
