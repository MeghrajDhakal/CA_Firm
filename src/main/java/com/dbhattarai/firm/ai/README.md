# AI Integration Architecture (`com.dbhattarai.firm.ai`)

This package is reserved for future **Spring AI** tool adapters (`@Tool` / `@ToolParam`) that expose D Bhattarai & Co's public advisory capabilities to LLM assistants and automated intake agents **without modifying web controllers or duplicating business rules**.

## Design Principle: Service-First Boundary

All domain logic in `com.dbhattarai.firm.publicsite` lives strictly inside Spring `@Service` beans—never inside `@Controller` or `@RestController` classes:

1. **`ComplianceService`**
   - Statutory rule lookup (`compliance_rules` in PostgreSQL)
   - IST (`Asia/Kolkata`) deadline computation, urgency categorization, and Indian fiscal quarter calculation (`FY YYYY-YY • Qx`)
   - Monthly statutory calendar markers (0-based month indexing, leap-year handling, October-only MCA marker)
2. **`OfficeService`**
   - Office hub metadata and real-time IST operating status for Guwahati (Assam) and Naharlagun (Arunachal Pradesh)
3. **`ConsultationService`**
   - Practice area catalog
   - Validated consultation registration (`DBC-YYYY-XXXX`), sanitization, and WhatsApp URL generation
   - Priority callback queueing

Because controllers (`ComplianceController`, `OfficeController`, `ConsultationController`) are thin HTTP/JSON transport adapters over those services, Spring AI `@Tool` bindings can wrap the exact same `@Service` beans directly:

```java
package com.dbhattarai.firm.ai;

import com.dbhattarai.firm.publicsite.service.ComplianceService;
import com.dbhattarai.firm.publicsite.service.ConsultationService;
import com.dbhattarai.firm.publicsite.service.OfficeService;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

@Component
public class PublicAdvisoryTools {

    private final ComplianceService complianceService;
    private final OfficeService officeService;
    private final ConsultationService consultationService;

    public PublicAdvisoryTools(
            ComplianceService complianceService,
            OfficeService officeService,
            ConsultationService consultationService) {
        this.complianceService = complianceService;
        this.officeService = officeService;
        this.consultationService = consultationService;
    }

    @Tool(description = "Get current statutory compliance deadlines and urgency status in IST.")
    public Object getUpcomingDeadlines(
            @ToolParam(description = "Optional ISO date/timestamp reference") String refDate) {
        return complianceService.getDeadlines(refDate);
    }

    @Tool(description = "Check real-time IST operating status for Guwahati or Naharlagun office.")
    public Object getOfficeStatus(
            @ToolParam(description = "Office identifier: guwahati or naharlagun") String officeId) {
        return officeService.getOfficeStatus(officeId);
    }

    @Tool(description = "Register a validated client consultation request and generate a DBC booking reference.")
    public Object bookConsultation(
            @ToolParam(description = "Client full name") String clientName,
            @ToolParam(description = "Client phone number (8+ digits)") String clientPhone,
            @ToolParam(description = "Practice area ID or label") String practiceArea,
            @ToolParam(description = "Office hub ID or label") String office,
            @ToolParam(description = "Consultation mode ID or label") String mode,
            @ToolParam(description = "Optional notes") String notes) {
        return consultationService.bookConsultation(/* mapped request */);
    }
}
```

## Embedding Mode & Current RAG Limitations

- `DeterministicEmbeddingService` generates 128-dimensional L2-normalized signed feature-hash vectors (tokens + character trigrams) so retrieval works offline and in CI without requiring external LLM API keys. Responses explicitly declare `"embeddingMode": "deterministic-feature-hash"`.
- In Docker PostgreSQL 17 (`pgvector/pgvector:pg17`), `StatutoryRagService` queries native `pgvector` `<=>` cosine distance over `embedding_vec vector(128)`. For full dense semantic embeddings in production, plug a Spring AI `EmbeddingModel` (Gemini / OpenAI / Ollama) into `StatutoryRagService` and update vector dimensions accordingly.

## Security & Boundary Rules for Future AI Tools

- **Public vs. Internal Separation**: Only `publicsite` advisory services (`ComplianceService`, `OfficeService`, `ConsultationService` intake methods) should be registered on public-facing AI assistants.
- **No Unauthenticated PII/Billing Access**: `ConsultationService.getInquiries(...)`, `portal` `TaskService`, and `billing` `InvoiceService` enforce `@PreAuthorize` / `ROLE_ADMIN` / `ROLE_EMPLOYEE` isolation and must never be registered into unauthenticated AI tool callbacks.
- **Zero Controller Coupling**: Keep `@Tool` methods free of `HttpServletRequest`, `Model`, `ResponseEntity`, or `BindingResult` dependencies; services accept typed domain inputs/records and throw domain exceptions handled uniformly at each transport boundary.
