package com.dbhattarai.firm.ai;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import org.springframework.stereotype.Service;

/**
 * Computes deterministic 128-dimensional L2-normalized text embeddings using signed feature hashing
 * across normalized tokens and character trigrams, compatible with pgvector {@code vector(128)}.
 */
@Service
public class DeterministicEmbeddingService {

    public static final int DIMENSIONS = 128;

    public double[] embed(String text) {
        double[] vector = new double[DIMENSIONS];
        if (text == null || text.isBlank()) {
            return vector;
        }
        String normalized = text.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9/\\s-]", " ")
                .replaceAll("\\s+", " ")
                .trim();

        String[] tokens = normalized.split(" ");
        for (String token : tokens) {
            if (token.isBlank()) {
                continue;
            }
            addFeature(vector, "tok:" + token, 2.0);
            if (token.length() >= 3) {
                for (int i = 0; i <= token.length() - 3; i++) {
                    addFeature(vector, "tri:" + token.substring(i, i + 3), 0.6);
                }
            }
        }

        double normSq = 0.0;
        for (double v : vector) {
            normSq += v * v;
        }
        if (normSq > 0.0) {
            double norm = Math.sqrt(normSq);
            for (int i = 0; i < vector.length; i++) {
                vector[i] /= norm;
            }
        }
        return vector;
    }

    public double cosineSimilarity(double[] a, double[] b) {
        int len = Math.min(a.length, b.length);
        double dot = 0.0;
        for (int i = 0; i < len; i++) {
            dot += a[i] * b[i];
        }
        return dot;
    }

    public String toPgVectorLiteral(double[] vector) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(String.format(Locale.ROOT, "%.6f", vector[i]));
        }
        sb.append(']');
        return sb.toString();
    }

    private static void addFeature(double[] vector, String feature, double weight) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(feature.getBytes(StandardCharsets.UTF_8));
            int bucket = ((hash[0] & 0xFF) << 8 | (hash[1] & 0xFF)) % DIMENSIONS;
            double sign = (hash[2] & 1) == 0 ? 1.0 : -1.0;
            vector[bucket] += sign * weight;
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
