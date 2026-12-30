#!/bin/bash
# Builds build/voice-md.apk. Offline: uses only ../tools, ../src and ../models.
set -euo pipefail
A=$(cd "$(dirname "$0")" && pwd); R=$(dirname "$A"); T=$R/tools; O=$R/build/app
export JAVA_HOME=$T/jdk PATH=$T/jdk/bin:$T/rust/bin:$PATH CARGO_HOME=$T/cargo-home CARGO_TARGET_DIR=$R/build/rust
BT=$T/sdk/buildtools/android-15; AJ=$T/sdk/platform/android-35/android.jar
N=$T/sdk/ndk/android-ndk-r28c/toolchains/llvm/prebuilt/linux-x86_64/bin
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER=$N/aarch64-linux-android28-clang
cargo build -q --offline --release --features c-api --target aarch64-linux-android --manifest-path $R/src/Cargo.toml
rm -rf "$O"; mkdir -p $O/{assets,classes,gen,dex,z/lib/arm64-v8a}
cp $R/models/en-ru-uk.tzf.gz $O/assets/asr1.bin; cp $R/models/silero_vad.onnx.gz $O/assets/vad1.bin; cp $R/models/tinypar.tpar.gz $O/assets/par1.bin
$N/aarch64-linux-android28-clang -O2 -Wall -shared -fPIC -I$R/src/include $A/jni/engine.c $CARGO_TARGET_DIR/aarch64-linux-android/release/libtinyasr.a \
  -Wl,--gc-sections,--exclude-libs,ALL,-z,max-page-size=16384 -lm -ldl -s -o $O/z/lib/arm64-v8a/libvoicemd.so
$BT/aapt2 compile --dir $A/res -o $O/res.zip
$BT/aapt2 link -I $AJ --manifest $A/AndroidManifest.xml -A $O/assets -0 bin --java $O/gen -o $O/base.apk $O/res.zip
javac -Xlint:all,-options,-serial -source 11 -target 11 -cp $AJ -d $O/classes $(find $A/java $O/gen -name '*.java')
$BT/d8 --release --min-api 28 --lib $AJ --output $O/dex $(find $O/classes -name '*.class')
cp $O/dex/classes.dex $O/z/; (cd $O/z && zip -q -0 -r ../base.apk classes.dex lib)
K=$R/keys/voice-md.jks; P=$R/keys/pass
if [ ! -f $K ]; then mkdir -p $R/keys; chmod 700 $R/keys
  [ -f $P ] || (umask 077; head -c 24 /dev/urandom | base64 > $P)
  keytool -genkeypair -keystore $K -storepass:file $P -alias app -keyalg RSA -keysize 3072 -validity 20000 -dname "CN=voicemd" 2>/dev/null; chmod 600 $K; fi
$BT/zipalign -f -P 16 4 $O/base.apk $O/aligned.apk
$BT/apksigner sign --ks $K --ks-pass file:$P --out $R/build/voice-md.apk $O/aligned.apk
$BT/apksigner verify $R/build/voice-md.apk; $BT/zipalign -c -P 16 4 $R/build/voice-md.apk
ls -la $R/build/voice-md.apk
