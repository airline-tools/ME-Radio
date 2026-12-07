package org.onedroid.radiowave.speechengine;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

import java.util.HashMap;
import java.util.Map;

/**
 * Small bridge compiled into the optional speech-engine DEX package.
 * The Android APK itself does not ship ONNX Runtime or model binaries.
 */
public final class OrtBridge {
    private static OrtEnvironment environment;
    private static OrtSession.SessionOptions sessionOptions;
    private static OrtSession cattEncoder;
    private static OrtSession cattDecoder;
    private static OrtSession tinyVoca;

    private OrtBridge() { }

    public static synchronized void initialize(
            String encoderPath,
            String decoderPath,
            String tinyVocaPath
    ) throws Exception {
        if (tinyVoca != null && cattEncoder != null && cattDecoder != null) {
            return;
        }

        environment = OrtEnvironment.getEnvironment();
        sessionOptions = new OrtSession.SessionOptions();
        int threads = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors()));
        sessionOptions.setIntraOpNumThreads(threads);
        sessionOptions.setInterOpNumThreads(1);

        try {
            cattEncoder = environment.createSession(encoderPath, sessionOptions);
            cattDecoder = environment.createSession(decoderPath, sessionOptions);
            tinyVoca = environment.createSession(tinyVocaPath, sessionOptions);
        } catch (Exception error) {
            closeSessions();
            throw error;
        }
    }

    public static float[][][] runCattEncoder(long[] source) throws Exception {
        int length = source.length;
        boolean[][][][] sourceMask = new boolean[1][1][length][length];
        for (int q = 0; q < length; q++) {
            for (int k = 0; k < length; k++) {
                sourceMask[0][0][q][k] = true;
            }
        }

        try (
                OnnxTensor sourceTensor = OnnxTensor.createTensor(environment, new long[][] { source });
                OnnxTensor maskTensor = OnnxTensor.createTensor(environment, sourceMask)
        ) {
            Map<String, OnnxTensor> inputs = new HashMap<>();
            inputs.put("src", sourceTensor);
            inputs.put("src_mask", maskTensor);
            try (OrtSession.Result result = cattEncoder.run(inputs)) {
                return (float[][][]) result.get(0).getValue();
            }
        }
    }

    public static float[][][] runCattDecoder(
            long[] target,
            float[][][] encodedSource,
            int sourceLength
    ) throws Exception {
        int targetLength = target.length;
        boolean[][][][] targetMask = new boolean[1][1][targetLength][targetLength];
        boolean[][][][] sourceTargetMask = new boolean[1][1][targetLength][sourceLength];

        for (int q = 0; q < targetLength; q++) {
            for (int k = 0; k < targetLength; k++) {
                targetMask[0][0][q][k] = target[q] != 0L && target[k] != 0L && k <= q;
            }
            for (int k = 0; k < sourceLength; k++) {
                sourceTargetMask[0][0][q][k] = target[q] != 0L;
            }
        }

        try (
                OnnxTensor targetTensor = OnnxTensor.createTensor(environment, new long[][] { target });
                OnnxTensor encodedTensor = OnnxTensor.createTensor(environment, encodedSource);
                OnnxTensor targetMaskTensor = OnnxTensor.createTensor(environment, targetMask);
                OnnxTensor sourceTargetMaskTensor = OnnxTensor.createTensor(environment, sourceTargetMask)
        ) {
            Map<String, OnnxTensor> inputs = new HashMap<>();
            inputs.put("trg", targetTensor);
            inputs.put("enc_src", encodedTensor);
            inputs.put("trg_mask", targetMaskTensor);
            inputs.put("src_trg_mask", sourceTargetMaskTensor);
            try (OrtSession.Result result = cattDecoder.run(inputs)) {
                return (float[][][]) result.get(0).getValue();
            }
        }
    }

    public static float[] runTinyVoca(long[] tokens, long[] stress, int voice) throws Exception {
        try (
                OnnxTensor tokenTensor = OnnxTensor.createTensor(environment, new long[][] { tokens });
                OnnxTensor stressTensor = OnnxTensor.createTensor(environment, new long[][] { stress });
                OnnxTensor voiceTensor = OnnxTensor.createTensor(environment, new long[] { voice });
                OnnxTensor speedTensor = OnnxTensor.createTensor(environment, new float[] { 1.0f });
                OnnxTensor pitchShiftTensor = OnnxTensor.createTensor(environment, new float[] { 0.0f });
                OnnxTensor pitchRangeTensor = OnnxTensor.createTensor(environment, new float[] { 1.0f })
        ) {
            Map<String, OnnxTensor> inputs = new HashMap<>();
            inputs.put("tokens", tokenTensor);
            inputs.put("stress", stressTensor);
            inputs.put("voice", voiceTensor);
            inputs.put("speed", speedTensor);
            inputs.put("pitch_shift", pitchShiftTensor);
            inputs.put("pitch_range", pitchRangeTensor);
            try (OrtSession.Result result = tinyVoca.run(inputs)) {
                float[][] audio = (float[][]) result.get(0).getValue();
                return audio[0];
            }
        }
    }

    public static synchronized void closeSessions() {
        try { if (tinyVoca != null) tinyVoca.close(); } catch (Exception ignored) { }
        try { if (cattDecoder != null) cattDecoder.close(); } catch (Exception ignored) { }
        try { if (cattEncoder != null) cattEncoder.close(); } catch (Exception ignored) { }
        try { if (sessionOptions != null) sessionOptions.close(); } catch (Exception ignored) { }
        tinyVoca = null;
        cattDecoder = null;
        cattEncoder = null;
        sessionOptions = null;
    }
}
