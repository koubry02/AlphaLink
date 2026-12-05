#!/bin/sh
# Desktop tests for the camera side, no camera needed: the HTTP API and the fast transfer
# protocol (with simulated packet loss and a capped link). Needs JDK 8+, Python 3 and Pillow.
set -e
cd "$(dirname "$0")"
JAVAC=${JAVAC:-javac}
JAVA=${JAVA:-java}
CAM=${CAM:-../camera-app/src/com/instanttransfer}

[ -d card ] || python3 mkcard.py card/DCIM/100MSDCF
rm -rf out && mkdir -p out
$JAVAC -nowarn -encoding UTF-8 -d out $(find fakes -name '*.java') \
  $CAM/CardScanner.java $CAM/PhotoServer.java $CAM/EmbeddedJpeg.java $CAM/FastSender.java \
  $CAM/BlockReader.java $CAM/Log.java $CAM/BackgroundMain.java $CAM/Avindex.java $CAM/Updater.java $CAM/RootExec.java $CAM/Spk.java \
  ../phone-app/src/com/instanttransfer/phone/FastReceiver.java \
  harness/ServerMain.java harness/FastTest.java harness/ParallelTest.java harness/EmbedTest.java harness/SpkTest.java

echo "== HTTP API"
$JAVA -Dcard="$PWD/card" -cp out ServerMain > out/server.log 2>&1 &
SERVER=$!
sleep 2
python3 client.py || true
kill $SERVER

echo "== Fast transfer, 0 to 25% packet loss"
$JAVA -Dcard="$PWD/card" -cp out FastTest | grep loss
echo "== Fast transfer, two files at once on a 3 MB/s link with 10% loss"
$JAVA -Dcard="$PWD/card" -Dcap=3145728 -Dloss=0.1 -cp out ParallelTest | grep -v "^I "
echo "== App package for the camera's installer (.spk), read back as the camera does"
for n in 1000 1048576 2500000; do
  head -c $n /dev/urandom > out/test.apk
  $JAVA -cp out SpkTest out/test.apk out/test.spk
  python3 spk_check.py out/test.apk out/test.spk
done
