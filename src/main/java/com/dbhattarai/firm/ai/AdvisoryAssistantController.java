package com.dbhattarai.firm.ai;

import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public REST endpoint exposing grounded statutory RAG search and AI advisory answers.
 */
@RestController
@RequestMapping("/api/assistant")
public class AdvisoryAssistantController {

    private static final String ICAI_DISCLAIMER =
            "Informational overview only per ICAI Code of Ethics; does not constitute formal audit or tax opinion.";

    private final StatutoryRagService ragService;
    private final PublicAdvisoryTools tools;

    public AdvisoryAssistantController(StatutoryRagService ragService, PublicAdvisoryTools tools) {
        this.ragService = ragService;
        this.tools = tools;
    }

    @GetMapping("/search")
    public ResponseEntity<SearchResponse> search(
            @RequestParam("q") String query,
            @RequestParam(value = "limit", defaultValue = "3") int limit) {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("Query parameter 'q' is required.");
        }
        List<StatutoryRagService.KnowledgeMatch> matches = ragService.searchGuidance(query, limit);
        return ResponseEntity.ok(new SearchResponse(
                true, query.trim(), matches, "deterministic-feature-hash", ICAI_DISCLAIMER));
    }

    @PostMapping("/ask")
    public ResponseEntity<AskResponse> ask(@RequestBody AskRequest request) {
        if (request == null || request.question() == null || request.question().isBlank()) {
            throw new IllegalArgumentException("Question is required.");
        }
        String question = request.question().trim();
        List<StatutoryRagService.KnowledgeMatch> sources = tools.searchStatutoryGuidance(question);
        String answer = sources.isEmpty()
                ? "Please schedule a consultation with our Guwahati or Naharlagun chambers for case-specific review."
                : sources.getFirst().title() + ": " + sources.getFirst().content();
        return ResponseEntity.ok(new AskResponse(
                true, question, answer, sources, "deterministic-feature-hash", ICAI_DISCLAIMER));
    }

    public record AskRequest(String question) {}

    public record SearchResponse(
            boolean success,
            String query,
            List<StatutoryRagService.KnowledgeMatch> matches,
            String embeddingMode,
            String disclaimer) {}

    public record AskResponse(
            boolean success,
            String question,
            String answer,
            List<StatutoryRagService.KnowledgeMatch> sources,
            String embeddingMode,
            String disclaimer) {}
}
