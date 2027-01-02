#!/bin/bash
# Kompletter Durchlauf im Android-TV-Emulator: Teil 1 mit Test-Doppel und echten Tunneln, Teil 2 mit der echten Mullvad-App
cd "$(dirname "$0")/.."; mkdir -p out; touch gestartet; TEIL=${TEIL:-1}; PK=app.vpnturbo; MV=net.mullvad.mullvadvpn; A=app/build/outputs/apk
shot() { adb exec-out screencap -p > out/$1.png; }
key() { for k in "$@"; do adb shell input keyevent $k; sleep 0.4; done; }
emu() { # echte Tastenereignisse wie von einer Fernbedienung: laufen durch die Tastensperre (braucht Root, nur Teil 5)
  [ -n "$EV" ] || { EV=$(adb shell getevent -lp 2>/dev/null | tr -d '\r' | awk '/add device/ { d = $NF } /KEY_HOMEPAGE|KEY_BACK/ && !f { print d; f = 1 }'); echo "Tastengeraet: $EV"; }
  for k in "$@"; do case $k in home) C=172;; back) C=158;; down) C=108;; up) C=103;; left) C=105;; right) C=106;; ok) C=28;; esac
    adb shell "sendevent $EV 1 $C 1; sendevent $EV 0 0 0; sleep 0.1; sendevent $EV 1 $C 0; sendevent $EV 0 0 0" || bad "Taste $k"; sleep 0.3; done; }
who() { adb shell "printf 'GET /whoami HTTP/1.0\r\n\r\n' | toybox timeout 5 toybox nc 10.0.2.2 8080" | tr -d '\r' | tail -1; }
logs() { adb logcat -d -s VpnTurbo:I FakeMullvad:I | awk -v m="MARKE-$(cat /tmp/marke 2>/dev/null)-" 'index($0, m) { b = ""; next } { b = b $0 "\n" } END { printf "%s", b }'; }
clr() { M=$(date +%s%N); echo $M > /tmp/marke; adb shell log -t VpnTurbo "MARKE-$M-"; }
waitlog() { for i in $(seq $2); do logs | grep -qE "$1" && return 0; sleep 1; done; bad "Zeitlimit: $1"; }
start() { adb shell monkey -p $PK -c android.intent.category.LEANBACK_LAUNCHER 1 >/dev/null 2>&1; }
such() { start; sleep 4; key 20 20 20 20 20 20 21 21 21 66; }
finish() { logs > out/app.txt; adb logcat -d > out/logcat.txt; cat out/app.txt; tail -20 /tmp/mock.log; }
bilder() { montage out/[0-9]*.png $(ls out/fehler.png 2>/dev/null) -tile 3x -geometry 640x360+4+4 -quality 55 /tmp/m.jpg; echo "BILD-ANFANG"; base64 -w 4000 /tmp/m.jpg; echo "BILD-ENDE"; }
bad() { echo "FEHLER: $1"; adb shell dumpsys window | grep -m1 mCurrentFocus; adb shell dumpsys accessibility | grep -E "Enabled|Bound|Crashed|Binding|installed|Service\[" | cut -c1-300; adb logcat -d | grep -iE "Accessib|MullvadRemote|am_kill|Killing|has died" | tail -25; shot fehler; adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb shell cat /sdcard/u.xml 2>/dev/null | grep -oE '(text|resource-id|content-desc)="[^"]+"' | sort | uniq -c | head -40; finish; adb logcat -d | grep -A8 "FATAL EXCEPTION" | head -30; bilder; exit 1; }
is() { [ "$1" = "$2" ] && echo "ok  $3" || bad "$3 (war: '$1', erwartet: '$2')"; }
vorbereiten() {
  adb logcat -G 16M; adb logcat -c; clr
  adb install -r fake/build/outputs/apk/debug/fake-debug.apk && adb install -r $A/debug/app-debug.apk || bad install
  adb shell appops set $MV ACTIVATE_VPN allow; adb shell am start -n $MV/.Fake >/dev/null; waitlog BEREIT 70
  adb shell settings put secure enabled_accessibility_services $PK/$PK.MullvadRemote; adb shell settings put secure accessibility_enabled 1; sleep 2
}
lebt() { adb logcat -d | grep -A8 "FATAL EXCEPTION" | grep -q "$PK" && bad "Absturz ($1)"; adb logcat -d | grep -q "ANR in $PK" && bad "App haengt ($1)"; adb shell pidof $PK >/dev/null || bad "App beendet ($1)"; }
if [ $TEIL = 1 ]; then
adb logcat -G 16M; adb logcat -c; clr
adb install -r fake/build/outputs/apk/debug/fake-debug.apk && adb install -r $A/debug/app-debug.apk || bad install
adb shell appops set $MV ACTIVATE_VPN allow
adb shell am start -n $MV/.Fake >/dev/null; waitlog BEREIT 70
echo "== ohne Bedienungshilfe kommt ein klarer Hinweis"
start; sleep 5; logs | grep -q "Lade Serverliste" && bad "sucht ungefragt"; echo "ok  Start ohne Suche"; shot 0-start; key 66; waitlog "ERROR: Die Bedienungshilfe ist aus" 20; echo "ok  Hinweis"; sleep 1; shot 1-hinweis
adb shell settings put secure enabled_accessibility_services $PK/$PK.MullvadRemote; adb shell settings put secure accessibility_enabled 1
waitlog "BEDIENUNGSHILFE an" 15; echo "ok  Bedienungshilfe an"
echo "== Suche"; clr; key 66; waitlog "QUICK" 60; sleep 3; shot 2-messung; waitlog "CONNECTED |ERROR" 200; sleep 2; shot 3-ergebnis
logs | grep -E "WECHSEL|SCHON DA|DAUER"; is "$(logs | grep -c 'CONNECTED mock-b')" 1 "schnellster Server in der Mullvad-App eingestellt"
is "$(logs | grep -c 'QUICK mock-d down=-1.0')" 1 "toter Server erkannt"
is "$(logs | grep -c 'RESULT mock-')" 3 "Runde 2 misst nur Server mit Antwort"
for x in "a 25" "b 70" "c 8"; do set -- $x
  V=$(logs | sed -n "s/.*RESULT mock-$1 down=\([0-9.]*\).*/\1/p"); awk -v v="$V" -v s=$2 'BEGIN { exit !(v > s * 0.7 && v < s * 1.15) }' && echo "ok  mock-$1: $V gemessen, $2 Mbit/s echt" || bad "mock-$1: '$V' statt $2"; done
is "$(who)" mock-b "alle Apps laufen durch den schnellsten Server"
adb shell dumpsys activity activities | grep -m1 -E "mResumedActivity|topResumedActivity" | grep -q $PK && echo "ok  Ergebnis bleibt im Vordergrund" || bad "App nicht vorn"
sleep 6; is "$(logs | grep -c 'Lade Serverliste')" 1 "keine Endlosschleife"
echo "== anderen Server waehlen"; clr; key 19 19 19 19 19 20; shot 4-auswahl; key 66; waitlog "CONNECTED mock-" 40; sleep 1
S=$(logs | grep -o 'CONNECTED mock-.' | tail -1 | cut -d' ' -f2); [ "$S" != mock-b ] || bad "nicht gewechselt"; is "$(who)" "$S" "Wechsel per Fernbedienung auf $S"
echo "== App waehrend der Suche verlassen"; key 3; sleep 2; clr; such; waitlog "QUICK" 60; for n in 1 2 3; do key 3; for i in $(seq 10); do logs | grep -q "Suche abgebrochen" && break 2; sleep 1; done; done; waitlog "Suche abgebrochen" 3; [ $n = 1 ] || bad "Home erst beim $n. Mal"; echo "ok  Home-Taste bricht ab (Versuch $n)"; sleep 14; W=$(who); case "$W" in mock-?) echo "ok  Abbruch, VPN laeuft weiter ($W)";; *) bad "nach Abbruch: $W";; esac
echo "== gemerktes Ergebnis"
adb shell am force-stop $PK; sleep 1; start; sleep 5; shot 4b-gemerkt; adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb shell cat /sdcard/u.xml | grep -q "Letzte Messung vom" && echo "ok  letztes Ergebnis gemerkt" || bad "Ergebnis nicht gemerkt"
echo "== Update"; mkdir -p /tmp/up; cp out-up/up.apk /tmp/up/up.apk
echo "{\"code\":999,\"sha256\":\"$(sha256sum /tmp/up/up.apk | cut -d' ' -f1)\",\"apk\":\"http://10.0.2.2:8080/up.apk\"}" > /tmp/up/version.json
adb shell appops set $PK REQUEST_INSTALL_PACKAGES allow; adb shell pm grant $PK android.permission.WRITE_SECURE_SETTINGS; adb shell am force-stop $PK; clr; such; waitlog "selbst eingeschaltet" 30; echo "ok  schaltet Bedienungshilfe nach Zwangsende selbst ein"; waitlog "UPDATE verfuegbar 999" 30; waitlog "QUICK" 60; for n in 1 2 3; do key 3; for i in $(seq 10); do logs | grep -q "Suche abgebrochen" && break 2; sleep 1; done; done; waitlog "Suche abgebrochen" 3; sleep 14; start; sleep 3
key 20 20 20 20 20 20 21 21 21 22 22 22; shot 5-update; key 66; waitlog "UPDATE Status -1" 30; sleep 4; shot 6-update-frage
adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb shell cat /sdcard/u.xml > /tmp/u.xml
XY=$(python3 -c "
import re;s=open('/tmp/u.xml').read()
m=re.search(r'resource-id=\"android:id/button1\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"',s) or re.search(r'text=\"(?:Install|INSTALL|Update|UPDATE)\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"',s)
print((int(m[1])+int(m[3]))//2,(int(m[2])+int(m[4]))//2) if m else print('')")
[ -n "$XY" ] || bad "Update-Abfrage nicht sichtbar"; adb shell input tap $XY; for i in $(seq 45); do adb shell dumpsys package $PK | grep -q "versionCode=999" && break; sleep 1; done; sleep 3
is "$(adb shell dumpsys package $PK | grep -m1 -o 'versionCode=[0-9]*')" versionCode=999 "Update installiert"
adb shell settings get secure enabled_accessibility_services | grep -q MullvadRemote && echo "ok  Bedienungshilfe bleibt nach Update an" || bad "Bedienungshilfe nach Update aus"
clr; start; sleep 5; key 20 20 20 20 20 20 21 21 21 22 22 22 66; waitlog "UPDATE Antwort: Du hast die neueste Version .999." 20; sleep 1; shot 6b-neueste; echo "ok  Knopf Nach Update suchen"
adb logcat -d | grep -A5 "FATAL EXCEPTION" | grep -q "$PK" && bad Absturz; finish > /dev/null
echo "== ausgelieferte Version"; adb uninstall $PK >/dev/null 2>&1; clr; adb install $A/release/app-release.apk || bad "install release"; start; sleep 8; shot 9b-release
adb shell pidof $PK >/dev/null || bad "Release startet nicht"; adb logcat -d | grep -A5 "FATAL EXCEPTION" | grep -q "$PK" && bad "Absturz Release"
bilder; touch bestanden; echo "ALLES BESTANDEN"
elif [ $TEIL = 2 ]; then
echo "== TEIL 2: echte Mullvad-App"
adb logcat -G 16M; adb logcat -c; clr; adb install $A/debug/app-debug.apk && adb install /tmp/mullvad.apk || bad "install echt"
adb shell dumpsys package $MV | grep -m1 versionName; adb shell appops set $MV ACTIVATE_VPN allow
adb shell settings put secure enabled_accessibility_services $PK/$PK.MullvadRemote; adb shell settings put secure accessibility_enabled 1
adb shell am start -n $PK/.TestStart >/dev/null; waitlog "BEDIENUNGSHILFE an" 20; sleep 12; shot 7-echt
adb shell am start -n $PK/.TestStart --es login 1234567890123456 >/dev/null; waitlog "ECHT ANGEMELDET|ANMELDUNG" 110; logs | grep -q "ECHT ANGEMELDET" || bad "Anmeldung echt"; echo "ok  echte Mullvad-App ist bereit"; sleep 2; shot 8-echt-start
clr; adb shell am start -n $PK/.TestStart --es live 1 >/dev/null; waitlog "LIVE" 90; logs | grep LIVE | cut -c40-; logs | grep -qE "liste=true pruefung=true gut=[23]" && echo "ok  echte Adressen klappen auf Android" || bad "Live auf Android"
for h in ch-zrh-wg-001 de-fra-wg-001 cz-prg-wg-102 ch-zrh-wg-002; do clr; adb shell am start -n $PK/.TestStart --es host $h >/dev/null; waitlog "ECHT" 60; L=$(logs | grep "ECHT" | tail -1); echo "$L" | grep -q "ok=true anzeige=.*$h" && echo "ok  echte Mullvad-App: $(echo $L | grep -o 'ECHT.*')" || bad "echt $h: $L"; done; sleep 1; shot 9-echt-gewaehlt
bilder; touch bestanden; echo "ALLES BESTANDEN"
elif [ $TEIL = 5 ]; then
echo "== TEIL 5: Fernbedienung"; adb root; sleep 4; adb wait-for-device; adb shell id; vorbereiten; vorn() { adb shell dumpsys activity activities | grep -m1 -E "mResumedActivity|topResumedActivity"; }
such; waitlog "CONNECTED mock-b" 200; sleep 2
echo "-- versehentliche Tasten"; clr; such; waitlog "QUICK" 60; emu down ok up ok left ok right ok; sleep 2; shot 1-tasten; logs | grep -qE "abgebrochen|verlassen" && bad "fremde Tasten stoeren"; waitlog "CONNECTED |ERROR" 200; logs | grep -q "CONNECTED mock-b" && echo "ok  Tasten waehrend der Suche stoeren nicht" || bad "Suche nach Tasten"
echo "-- Zurueck-Taste"; clr; such; waitlog "QUICK" 60; emu back; waitlog "Zurueck-Taste: Abbruch" 5; waitlog "Suche abgebrochen" 10; sleep 14; shot 2-zurueck; vorn | grep -q $PK && echo "ok  Zurueck bricht ab, App ist vorn" || bad "nach Zurueck nicht in der App"; case "$(who)" in mock-?) echo "ok  Mullvad laeuft weiter";; *) bad "nach Zurueck ohne VPN";; esac
echo "-- Tasten sind danach wieder frei"; key 20 20 20 20 20 21 21 21; emu right right ok; sleep 1; emu ok; sleep 2; shot 3-frei; adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb shell cat /sdcard/u.xml | grep -q "Jetzt prüfen" && echo "ok  Tasten frei" || bad "Tasten bleiben gesperrt"; key 4; sleep 1
echo "-- Home-Taste"; clr; such; waitlog "QUICK" 60; emu home; waitlog "verlassen: Home-Taste" 5; waitlog "Suche abgebrochen" 10; sleep 18; shot 4-home; vorn | grep -qi launcher && echo "ok  Home fuehrt sofort zum Startbildschirm und bleibt dort" || bad "nach Home nicht auf dem Startbildschirm"; case "$(who)" in mock-?) echo "ok  Mullvad laeuft weiter";; *) bad "nach Home ohne VPN";; esac
for n in 1 2 3 4; do clr; such; waitlog "QUICK" 60; sleep $n; key 3; waitlog "Suche abgebrochen" 12; sleep 17; vorn | grep -qi launcher || bad "Home $n: nicht auf dem Startbildschirm"; done; echo "ok  Verlassen zu verschiedenen Zeitpunkten"; lebt Tasten
bilder; touch bestanden; echo "ALLES BESTANDEN"
elif [ $TEIL = 6 ]; then
echo "== TEIL 6: Schnellpruefung, Verlauf, Laender, Sperren"; vorbereiten; oben() { start; sleep 3; key 20 20 20 20 20 20 21 21 21; }; mehr() { oben; key 22 22 66; sleep 1; }
echo "-- Schnellpruefung ohne Messwerte"; clr; oben; key 22 66; waitlog "SCHNELLPRUEFUNG ohne Messwerte" 10; sleep 2; shot 0-ohne-werte; adb shell uiautomator dump /sdcard/u.xml >/dev/null; U=$(adb shell cat /sdcard/u.xml); echo "$U" | grep -q "Starte dafür zuerst einmal" && echo "$U" | grep -q 'text="Schnellprüfung"' && echo "ok  Knopf sichtbar und erklaert sich" || bad "Hinweis fehlt"; logs | grep -qE "QUICK |RESULT " && bad "Suche ohne Messwerte gestartet"
such; waitlog "CONNECTED mock-b" 200; sleep 2; logs | grep RESULT; logs | grep -qE "RESULT mock-b .*loss=[0-9]" && echo "ok  Stabilitaet gemessen" || bad "Stabilitaet nicht gemessen"; shot 1-ergebnis
echo "-- Schnellpruefung"; clr; S0=$(date +%s); oben; key 22 66; waitlog "SCHNELLPRUEFUNG 3" 20; waitlog "CONNECTED |ERROR" 150; sleep 2; shot 2-schnell; echo "Dauer $(( $(date +%s) - S0 )) s"
logs | grep -E "WECHSEL|SCHON DA|DAUER"; is "$(logs | grep -c "SCHON DA mock-b")" 1 "Sieger muss nicht neu eingestellt werden"; is "$(logs | grep -c 'QUICK ')" 0 "ohne Runde 1"; is "$(logs | grep -c 'RESULT mock-')" 3 "misst die gemerkten Server"; is "$(who)" mock-b "schnellster eingestellt"
echo "-- Verlauf und sperren"; clr; mehr; shot 3-mehr; key 20 66; waitlog "VERLAUF server=3 bester=mock-b messungen=2" 10; sleep 1; shot 4-verlauf; key 66; sleep 1; shot 5-server; key 20 66; waitlog "GESPERRT mock-b" 10; sleep 1; shot 6-gesperrt
key 4 4; sleep 1; clr; such; waitlog "CONNECTED |ERROR" 200; logs | grep -q "mock-b" && bad "gesperrter Server wurde benutzt"; logs | grep -q "CONNECTED mock-a" && echo "ok  gesperrter Server wird uebersprungen" || bad "Suche mit gesperrtem Server"
clr; mehr; key 20 20 20 66; sleep 1; shot 7-sperrliste; key 66; waitlog "ENTSPERRT mock-b" 10; echo "ok  wieder freigegeben"; key 4 4; sleep 1
echo "-- Laender"; clr; mehr; key 20 20 66; waitlog "LAENDERLISTE 2" 20; sleep 1; key 66; waitlog "LAENDER .nl." 10; sleep 1; shot 8-laender; key 4 4; sleep 1; clr; such; waitlog "CONNECTED |ERROR" 200; sleep 1; shot 9-nur-nl
logs | grep -q "mock-d" && bad "falsches Land getestet"; logs | grep -q "CONNECTED mock-b" && echo "ok  nur das gewaehlte Land" || bad "Suche mit Laenderwahl"
adb shell am force-stop $PK; clr; mehr; key 20 20 66; waitlog "LAENDERLISTE 2" 20; sleep 1; key 66; waitlog "LAENDER ..$" 10; echo "ok  Auswahl gemerkt und wieder aufgehoben"; key 4 4; sleep 1
echo "-- DNS vergleichen"; V0=$(who); clr; mehr; key 20 20 20 20; shot 92-mehr; key 66; sleep 2; shot 93-dns-laeuft; waitlog "DNS-BESTER|DNS-TEST" 60; sleep 1; shot 94-dns; logs | grep "DNS"
adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb shell cat /sdcard/u.xml | grep -q "als Reserve dazu" && echo "ok  Reserve-DNS" || bad "Reserve-DNS fehlt"; logs | grep -q "DNS-BESTER Cloudflare umgeleitet=false" && echo "ok  bester DNS erkannt" || bad "DNS-Vergleich"; is "$(who)" "$V0" "DNS-Vergleich laesst Mullvad in Ruhe"
clr; key 66; sleep 1; key 4; waitlog "DNS-TEST abgebrochen" 10; echo "ok  DNS-Vergleich abbrechen"; key 4; sleep 1
echo "-- OK gedrueckt halten"; clr; oben; key 19 19 19 19; adb shell input keyevent --longpress 23; sleep 1; shot 91-lang; adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb shell cat /sdcard/u.xml | grep -q "In Mullvad einstellen" && echo "ok  Servermenue" || bad "Servermenue fehlt"; key 4; sleep 1
ausfall() { adb shell am start -n $PK/.TestStart --es ausfall "$1" >/dev/null; waitlog "AUSFALL $1" 10; }; seite() { adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb shell cat /sdcard/u.xml; }
adb shell pm grant $PK android.permission.WRITE_SECURE_SETTINGS # wie auf dem echten Stick, die Bedienungshilfe ist nach dem force-stop oben aus
echo "-- Sieger verbindet sich am Ende nicht"; clr; ausfall verbinden:mock-b; such; waitlog "CONNECTED |ERROR" 200; logs | grep -q "AUSWEICHEN nach mock-b" && logs | grep -q "CONNECTED mock-a" && echo "ok  nimmt den naechstbesten" || bad "kein Ausweichen"; is "$(who)" mock-a "Verkehr ueber den naechstbesten"; sleep 2; shot 95-ausweichen
echo "-- Server faellt in der Schnellpruefung aus"; clr; ausfall messen:mock-c; oben; key 22 66; waitlog "SCHNELLPRUEFUNG 3" 20; waitlog "CONNECTED |ERROR" 150; sleep 2; seite | grep -q "mock-c" && bad "ausgefallener Server wird angezeigt"; clr; ausfall nichts; oben; key 22 66; waitlog "SCHNELLPRUEFUNG 3" 20; echo "ok  Liste schrumpft nicht"
echo "-- Abbruch: alte Rangliste kommt zurueck"; waitlog "RESULT" 60; for n in 1 2 3; do key 3; for i in $(seq 10); do logs | grep -q "Suche abgebrochen" && break 2; sleep 1; done; done; waitlog "Suche abgebrochen" 3; sleep 14; start; sleep 3; shot 96-abbruch; U=$(seite); echo "$U" | grep -q "mock-b" && echo "$U" | grep -q "mock-a" && echo "$U" | grep -q "Letzte Messung vom" && echo "ok  Rangliste wieder da" || bad "Rangliste weg"; lebt Neues
bilder; touch bestanden; echo "ALLES BESTANDEN"
elif [ $TEIL = 3 ]; then
echo "== TEIL 3: Ruckel-Analyse"; vorbereiten
such; waitlog "CONNECTED mock-b" 200; sleep 2
tun() { adb shell ip -o link | tr -d '\r' | grep -oE "^[0-9]+: tun[0-9]+" | tr '\n' ' '; }  # Nummer aendert sich, sobald das VPN neu aufgebaut wird
echo "-- schneller Server: keine Ursache"; T0=$(tun); echo "Tunnel: $T0"; [ -n "$T0" ] || bad "kein Tunnel"; clr; key 20 20 20 20 20 20 21 21 21 22 22; shot 1-server; key 66; sleep 1; key 66; sleep 1; shot 2-menue; key 66; sleep 4; shot 3-pruefung; for n in 1 2 3 4 5 6 7 8; do case "$(who)" in mock-b) ;; *) bad "VPN waehrend der Pruefung aus";; esac; adb shell dumpsys activity activities | grep -m1 -E "mResumedActivity|topResumedActivity" | grep -q $PK || bad "andere App wurde geoeffnet"; sleep 1; done; waitlog "BEFUND|analyse" 90; sleep 2; shot 4-befund
logs | grep ANALYSE; is "$(logs | grep -m1 -o 'BEFUND.*')" "BEFUND 0 Deine Verbindung ist in Ordnung" "guter Server: alles in Ordnung"; is "$(who)" mock-b "Verkehr laeuft weiter ueber Mullvad"; is "$(tun)" "$T0" "VPN wurde nie getrennt"
echo "-- langsamer Server"; adb shell am start -n $PK/.TestStart --es host mock-c >/dev/null; waitlog "ECHT mock-c ok=true" 30; sleep 2; T1=$(tun); start; sleep 2; clr; key 21 21 21; key 66; waitlog "BEFUND|analyse" 90; sleep 2; shot 5-bremst
logs | grep ANALYSE; is "$(logs | grep -m1 -o 'BEFUND.*')" "BEFUND 2 Der Mullvad-Server oder deine Leitung bremst" "langsamer Mullvad-Server erkannt"; is "$(tun)" "$T1" "VPN auch hier nie getrennt"
echo "-- ohne Bedienungshilfe"; adb shell settings put secure enabled_accessibility_services '""'; sleep 2; clr; key 21 21 21; key 66; waitlog "BEFUND 2" 90; echo "ok  Pruefung braucht keine Bedienungshilfe"; is "$(tun)" "$T1" "VPN unveraendert"
echo "-- Mitschreiben mit kuenstlicher Stoerung"; key 4; sleep 1; key 20; shot 6-menue2; key 66; sleep 2; shot 7-mitschreiben; key 3; sleep 25
echo "-- Gerade hat es geruckelt, ohne Stoerung"; clr; start; waitlog "MITSCHRIFT laeuft=true" 20; sleep 1; key 66; waitlog "MOMENT" 10; sleep 1; shot 71-dienst; is "$(logs | grep -m1 -o 'MOMENT.*')" "MOMENT Sehr wahrscheinlich der Streaming-Dienst" "Streaming-Dienst genannt"; adb shell dumpsys activity services $PK | grep -q "\.Watch" && echo "ok  Mitschreiben laeuft weiter" || bad "Mitschreiben beendet"; key 3; sleep 2
curl -s "http://127.0.0.1:8080/stoer?an=1"; sleep 22; curl -s "http://127.0.0.1:8080/stoer?an=0"; sleep 15; clr; start; waitlog "MITSCHRIFT laeuft=true" 20; sleep 1; shot 8-mitschrift
logs | grep MITSCHRIFT; logs | grep -q "MITSCHRIFT laeuft=true Meistens hakte es" && echo "ok  Stoerung aufgezeichnet" || bad "Stoerung nicht erkannt"
logs | grep -q "Lade Serverliste" && bad "Suche stoert das Mitschreiben"; echo "ok  Oeffnen startet keine Suche beim Mitschreiben"
key 66; waitlog "MOMENT" 10; sleep 1; shot 81-moment; logs | grep MOMENT; logs | grep -qE "MOMENT Wahrscheinlich (Mullvad|die Strecke)" && echo "ok  Stoerung im richtigen Moment erkannt" || bad "Moment falsch"
is "$(tun)" "$T1" "VPN beim Mitschreiben nie getrennt"; key 66; sleep 1; key 22 66; sleep 2; logs | grep -q "MITSCHRIFT laeuft=false" && echo "ok  beendet" || bad "Beenden"; shot 9-ende; adb shell dumpsys activity services $PK | grep -q "\.Watch" && bad "Dienst laeuft weiter"
echo "-- sofort neu mitschreiben"; for n in 1 2 3; do key 66; sleep 3; key 22 66 66; sleep 8; adb shell dumpsys activity services $PK | grep -q "\.Watch" || bad "neues Mitschreiben endet still ($n)"; key 22 66; sleep 1.$n; done; echo "ok  Neustart bleibt am Leben"; lebt Analyse
bilder; touch bestanden; echo "ALLES BESTANDEN"; finish >/dev/null
else
echo "== TEIL 4: Stabilitaet"; vorbereiten
ram() { adb shell dumpsys meminfo $PK | grep -m1 -oE "TOTAL( PSS:)? +[0-9]+" | grep -oE "[0-9]+$"; }
such; waitlog "CONNECTED mock-b" 200; sleep 3; R0=$(ram); T0=$(adb shell "ls /proc/\$(pidof $PK)/task | wc -l" | tr -d '\r')
echo "-- 5 Suchen hintereinander"; for n in 1 2 3 4 5; do clr; key 20 20 20 20 20 20 21 21 21; key 66; waitlog "CONNECTED |ERROR" 200; logs | grep -q "CONNECTED mock-b" || bad "Lauf $n"; is "$(who)" mock-b "Lauf $n"; lebt "Lauf $n"; sleep 2; done
sleep 75; adb shell am start -n $PK/.TestStart --es threads 1 >/dev/null; sleep 2; logs | grep THREADS | cut -c40-260; R1=$(ram); T1=$(adb shell "ls /proc/\$(pidof $PK)/task | wc -l" | tr -d '\r'); echo "Speicher $R0 -> $R1 KB, Threads $T0 -> $T1"; [ "$R1" -lt $((R0 + 40000)) ] && [ "$T1" -lt $((T0 + 25)) ] && echo "ok  kein Speicherleck" || bad "Speicherleck"
echo "-- Internet faellt waehrend der Suche aus"; clr; key 66; waitlog QUICK 60; adb shell svc wifi disable; adb shell svc data disable; waitlog "ERROR|CONNECTED " 280; shot 1-ohne-netz; logs | grep -E "ERROR" | tail -1; lebt Netzausfall; adb shell svc wifi enable; adb shell svc data enable; sleep 15
clr; key 20 20 20 20 20 20 21 21 21; key 66; waitlog "CONNECTED mock-b" 240; echo "ok  nach Netzausfall klappt es wieder"
echo "-- Mullvad wird mittendrin beendet"; clr; key 20 20 20 20 20 20 21 21 21; key 66; waitlog QUICK 60; adb shell am force-stop $MV; waitlog "CONNECTED |ERROR" 280; shot 2-mullvad-weg; lebt "Mullvad beendet"; logs | grep -E "PhaseX|ERROR|CONNECTED " | tail -1; echo "ok  uebersteht das Ende der Mullvad-App"
echo "-- Bedienungshilfe wird ausgeschaltet"; key 3; sleep 15; adb shell am start -n $MV/.Fake >/dev/null; sleep 3; clr; adb shell settings put secure enabled_accessibility_services '""'; sleep 2; such; waitlog "ERROR" 60; echo "ok  $(logs | grep -o 'ERROR.*' | tail -1)"; adb shell pm grant $PK android.permission.WRITE_SECURE_SETTINGS; clr; key 20 20 20 20 20 20 21 21 21; key 66; waitlog "CONNECTED mock-b" 240; echo "ok  repariert sich selbst"
echo "-- sehr langsamer Stick (jede Seite braucht 2,5 s)"; adb shell am start -n $MV/.Fake --ei traege 2500 >/dev/null; sleep 4; start; sleep 3; clr; key 20 20 20 20 20 20 21 21 21; key 66; waitlog QUICK 90; shot 2b-langsam; waitlog "CONNECTED |ERROR" 400; logs | grep -E "Anlauf|frisch|Tastatur|QUICK"; logs | grep -q "CONNECTED mock-b" || bad "langsamer Stick"; logs | grep -qE "verlassen|abgebrochen" && bad "faelschlich abgebrochen"; is "$(logs | grep -c 'neuer Anlauf')" 0 "langsamer Stick ohne einen Fehlversuch"
echo "-- Mullvad steht auf einer Unterseite"; adb shell am start -n $MV/.Fake --ei traege 0 >/dev/null; sleep 4; key 19 19 66; sleep 1; start; sleep 3; clr; key 20 20 20 20 20 20 21 21 21; key 66; waitlog "CONNECTED |ERROR" 240; logs | grep -q "CONNECTED mock-b" && echo "ok  findet zurueck auf die Startseite" || bad "Unterseite"
echo "-- 1500 zufaellige Fernbedienungs-Tasten"; clr; adb shell monkey -p $PK --pct-touch 0 --pct-motion 0 --pct-trackball 0 --pct-nav 50 --pct-majornav 45 --pct-syskeys 0 --pct-appswitch 5 --pct-anyevent 0 --throttle 120 -s 42 --ignore-security-exceptions 1500 2>&1 | tail -3; sleep 3; adb logcat -d | grep -A8 "FATAL EXCEPTION" | grep -q "$PK" && bad "Absturz (Zufallstasten)"; adb logcat -d | grep -q "ANR in $PK" && bad "haengt (Zufallstasten)"; echo "ok  kein Absturz"; shot 3-zufall
adb shell am force-stop $PK; sleep 2; adb shell run-as $PK rm -f shared_prefs/auswahl.xml; clr; such; waitlog "CONNECTED mock-b" 240; echo "ok  danach laeuft alles normal"; lebt Ende
bilder; touch bestanden; echo "ALLES BESTANDEN"; finish >/dev/null
fi
