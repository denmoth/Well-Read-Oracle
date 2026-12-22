package io.github.denmoth.wro;

import ai.djl.engine.Engine;
import ai.djl.huggingface.tokenizers.Encoding;
import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/** multilingual-e5-small: text in any of its hundred languages to a direction, close meanings to close directions. */
final class Model implements AutoCloseable {
    static final int SIZE = 384;
    private static final int MAX_TOKENS = 256;

    private final OrtEnvironment environment = OrtEnvironment.getEnvironment();
    private final OrtSession session;
    private final HuggingFaceTokenizer tokenizer;

    Model(Path words, Path weights, int threads) throws IOException, OrtException {
        Thread thread = Thread.currentThread();
        ClassLoader before = thread.getContextClassLoader();
        // DJL looks for its native library through this one
        thread.setContextClassLoader(Engine.class.getClassLoader());
        try (InputStream file = Files.newInputStream(words); OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            tokenizer = HuggingFaceTokenizer.newInstance(file, Map.of("truncation", "true", "maxLength", String.valueOf(MAX_TOKENS), "modelMaxLength", "512", "padding", "false"));
            options.setIntraOpNumThreads(threads);
            // waiting threads would burn the processor the game needs
            options.addConfigEntry("session.intra_op.allow_spinning", "0");
            // texts differ in length, the arena would only grow
            options.setCPUArenaAllocator(false);
            options.setMemoryPatternOptimization(false);
            session = environment.createSession(weights.toString(), options);
        } finally {
            thread.setContextClassLoader(before);
        }
    }

    @Override
    public void close() {
        tokenizer.close();
        try {
            session.close();
        } catch (OrtException e) {
            WellReadOracle.LOGGER.warn("The model did not close: {}", e.toString());
        }
    }

    float[] question(String text) throws OrtException {
        return direction("query: " + text);
    }

    float[] passage(String text) throws OrtException {
        return direction("passage: " + text);
    }

    private float[] direction(String text) throws OrtException {
        Encoding tokens = tokenizer.encode(text);
        long[][] ids = {tokens.getIds()};
        float[] sum = new float[SIZE];
        try (OnnxTensor input = OnnxTensor.createTensor(environment, ids);
             OnnxTensor mask = OnnxTensor.createTensor(environment, new long[][]{tokens.getAttentionMask()});
             OnnxTensor types = OnnxTensor.createTensor(environment, new long[1][ids[0].length]);
             OrtSession.Result result = session.run(Map.of("input_ids", input, "attention_mask", mask, "token_type_ids", types))) {
            for (float[] token : ((float[][][]) result.get(0).getValue())[0]) {
                for (int i = 0; i < SIZE; i++) {
                    sum[i] += token[i];
                }
            }
        }
        float length = (float) Math.sqrt(dot(sum, sum));
        for (int i = 0; i < SIZE; i++) {
            sum[i] /= length;
        }
        return sum;
    }

    private static float dot(float[] a, float[] b) {
        float sum = 0;
        for (int i = 0; i < a.length; i++) {
            sum += a[i] * b[i];
        }
        return sum;
    }

    /** Half of the memory. Bytes would be a quarter, but close answers change places with them. */
    static short[] small(float[] direction) {
        short[] result = new short[SIZE];
        for (int i = 0; i < SIZE; i++) {
            result[i] = (short) Math.round(direction[i] * Short.MAX_VALUE);
        }
        return result;
    }

    static float dot(float[] a, short[] b) {
        float sum = 0;
        for (int i = 0; i < SIZE; i++) {
            sum += a[i] * b[i];
        }
        return sum / Short.MAX_VALUE;
    }
}
