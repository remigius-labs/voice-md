package local.voicemd;

final class Engine {
    static { System.loadLibrary("voicemd"); }
    static native String load(String asr, String vad, String para);
    static native String start();
    static native byte[] push(float[] pcm, int n);
    static native byte[] finish();
}
