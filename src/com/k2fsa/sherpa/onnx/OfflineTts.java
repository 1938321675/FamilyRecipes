package com.k2fsa.sherpa.onnx;

public final class OfflineTts {
  private static volatile boolean loaded;
  private long ptr;

  private static synchronized void ensureLoaded() {
    if (!loaded) {
      System.loadLibrary("sherpa-onnx-jni");
      loaded = true;
    }
  }

  public OfflineTts(OfflineTtsConfig config) {
    ensureLoaded();
    ptr = newFromFile(config);
    if (ptr == 0L) throw new IllegalStateException("Failed to create OfflineTts");
  }

  public int sampleRate() {
    return ptr == 0L ? 0 : getSampleRate(ptr);
  }

  public GeneratedAudio generate(String text, int sid, float speed, OfflineTtsCallback cb) {
    if (ptr == 0L) return new GeneratedAudio(new float[0], 0);
    return cb != null ? generateWithCallbackImpl(ptr, text, sid, speed, cb)
        : generateImpl(ptr, text, sid, speed);
  }

  public synchronized void release() {
    if (ptr != 0L) {
      delete(ptr);
      ptr = 0L;
    }
  }

  private native long newFromFile(OfflineTtsConfig config);
  private native void delete(long ptr);
  private native int getSampleRate(long ptr);
  private native GeneratedAudio generateImpl(long ptr, String text, int sid, float speed);
  private native GeneratedAudio generateWithCallbackImpl(long ptr, String text, int sid, float speed, OfflineTtsCallback callback);
}
