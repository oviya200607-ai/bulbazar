/*
 * Minimal in-process Android binding for eSpeak NG 1.52.0.
 * JNI interface derived from the Apache-2.0 Android wrapper in espeak-ng;
 * the linked synthesizer and voice data are GPL-3.0-or-later.
 */
package com.reecedunn.espeak;

public final class SpeechSynthesis {
    public interface Callback {
        void onAudio(byte[] pcm16);
        void onComplete();
    }

    static {
        System.loadLibrary("ttsespeak");
        if (!nativeClassInit()) throw new IllegalStateException("eSpeak JNI initialization failed");
    }

    private final Callback callback;
    private final int sampleRate;

    public SpeechSynthesis(String dataRoot, Callback callback) {
        this.callback = callback;
        this.sampleRate = nativeCreate(dataRoot);
        if (sampleRate <= 0) throw new IllegalStateException("eSpeak voice data could not be loaded");
    }

    public int getSampleRate() { return sampleRate; }
    public static String getVersion() { return nativeGetVersion(); }
    public String[] getAvailableVoices() { return nativeGetAvailableVoices(); }
    public boolean setLanguage(String language) { return nativeSetVoiceByProperties(language, 0, 0); }
    public boolean setFemaleLanguage(String language) {
        // eSpeak NG voice variants keep the language rules while applying a female formant profile.
        return nativeSetVoiceByName(language + "+f3") || nativeSetVoiceByProperties(language, 2, 30);
    }
    public boolean setRate(int wordsPerMinute) { return nativeSetParameter(1, wordsPerMinute); }
    public boolean setVolume(int percent) { return nativeSetParameter(2, percent); }
    public boolean setPitch(int percent) { return nativeSetParameter(3, percent); }
    public boolean synthesize(String text) { return nativeSynthesize(text, false); }
    public boolean synthesizeSsml(String text) { return nativeSynthesize(text, true); }
    public boolean stop() { return nativeStop(); }

    @SuppressWarnings("unused")
    private void nativeSynthCallback(byte[] audioData) {
        if (audioData == null) callback.onComplete(); else callback.onAudio(audioData);
    }

    private static native boolean nativeClassInit();
    private native int nativeCreate(String path);
    private static native String nativeGetVersion();
    private native String[] nativeGetAvailableVoices();
    private native boolean nativeSetVoiceByName(String name);
    private native boolean nativeSetVoiceByProperties(String language, int gender, int age);
    private native boolean nativeSetParameter(int parameter, int value);
    private native int nativeGetParameter(int parameter, int current);
    private native boolean nativeSetPunctuationCharacters(String characters);
    private native boolean nativeSynthesize(String text, boolean isSsml);
    private native boolean nativeStop();
}
