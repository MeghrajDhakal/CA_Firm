package com.dbhattarai.firm.ai;

import jakarta.annotation.PostConstruct;
import java.util.Comparator;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Dual-mode statutory RAG service: uses PostgreSQL {@code pgvector} cosine distance ({@code <=>})
 * when the {@code vector} extension is installed (Docker pg17), and seamlessly computes
 * in-process cosine similarity over stored embeddings when running without pgvector.
 */
@Service
public class StatutoryRagService {

    private final StatutoryKnowledgeRepository repository;
    private final DeterministicEmbeddingService embeddingService;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private boolean pgVectorEnabled;

    public StatutoryRagService(
            StatutoryKnowledgeRepository repository,
            DeterministicEmbeddingService embeddingService,
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper) {
        this.repository = repository;
        this.embeddingService = embeddingService;
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    @PostConstruct
    @Transactional
    public void initializeEmbeddings() {
        this.pgVectorEnabled = detectPgVectorExtension();
        for (StatutoryKnowledgeChunk chunk : repository.findAllByOrderByIdAsc()) {
            if (chunk.getEmbeddingJson() == null || "[]".equals(chunk.getEmbeddingJson().trim())) {
                double[] vec = embeddingService.embed(chunk.getTitle() + " " + chunk.getContent());
                chunk.setEmbeddingJson(objectMapper.writeValueAsString(vec));
                repository.save(chunk);
                if (pgVectorEnabled) {
                    jdbcTemplate.update(
                            "UPDATE statutory_knowledge_chunks SET embedding_vec = CAST(? AS vector) WHERE id = ?",
                            embeddingService.toPgVectorLiteral(vec),
                            chunk.getId());
                }
            }
        }
    }

    @Transactional(readOnly = true)
    public List<KnowledgeMatch> searchGuidance(String query, int limit) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        int safeLimit = Math.max(1, Math.min(limit, 5));
        double[] queryVec = embeddingService.embed(query);

        if (pgVectorEnabled) {
            String vecLiteral = embeddingService.toPgVectorLiteral(queryVec);
            return jdbcTemplate.query(
                    "SELECT slug, category, title, content, 1 - (embedding_vec <=> CAST(? AS vector)) AS score "
                            + "FROM statutory_knowledge_chunks ORDER BY embedding_vec <=> CAST(? AS vector) LIMIT ?",
                    (rs, rowNum) -> new KnowledgeMatch(
                            rs.getString("slug"),
                            rs.getString("category"),
                            rs.getString("title"),
                            rs.getString("content"),
                            rs.getDouble("score")),
                    vecLiteral,
                    vecLiteral,
                    safeLimit);
        }

        return repository.findAllByOrderByIdAsc().stream()
                .map(chunk -> new KnowledgeMatch(
                        chunk.getSlug(),
                        chunk.getCategory(),
                        chunk.getTitle(),
                        chunk.getContent(),
                        embeddingService.cosineSimilarity(queryVec, parseEmbedding(chunk.getEmbeddingJson()))))
                .sorted(Comparator.comparingDouble(KnowledgeMatch::score).reversed())
                .limit(safeLimit)
                .toList();
    }

    private boolean detectPgVectorExtension() {
        try {
            Boolean exists = jdbcTemplate.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM pg_extension WHERE extname = 'vector')",
                    Boolean.class);
            return Boolean.TRUE.equals(exists);
        } catch (Exception ex) {
            return false;
        }
    }

    private double[] parseEmbedding(String json) {
        if (json == null || json.isBlank() || "[]".equals(json.trim())) {
            return new double[DeterministicEmbeddingService.DIMENSIONS];
        }
        try {
            return objectMapper.readValue(json, double[].class);
        } catch (JacksonException ex) {
            return new double[DeterministicEmbeddingService.DIMENSIONS];
        }
    }

    public record KnowledgeMatch(
            String slug,
            String category,
            String title,
            String content,
            double score) {}
}
