#!/bin/bash
# Schneller Logiktest ohne Android: test/local.sh ORDNER_MIT_ORG_JSON
set -e; cd "$(dirname "$0")/.."; O=$(mktemp -d)
javac -encoding UTF-8 -d $O -cp $1 app/src/main/java/app/vpnturbo/{Relay,Ranker,SpeedTest,MullvadApi,Diagnose,Net,History,DnsTest}.java test/LogicTest.java
DNS_IP=127.0.0.1 python3 test/mock.py main test/sample.json & PIDS=$!
for x in "8081 15" "8082 40" "8083 150"; do python3 test/throttle.py ${x% *} 8080 ${x#* } & PIDS="$PIDS $!"; done
trap 'kill $PIDS' EXIT; sleep 1.5
for x in "8081 15" "8082 40" "8083 150"; do java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -cp $O:$1 app.vpnturbo.LogicTest http://127.0.0.1:8080 http://127.0.0.1:${x% *} ${x#* }; done
