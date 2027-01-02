package com.k2fsa.sherpa.onnx;

public interface OfflineTtsCallback {
  Integer invoke(float[] samples);
}
