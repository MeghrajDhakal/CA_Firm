package com.dbhattarai.firm.practice;

import com.dbhattarai.firm.portal.Client;
import com.dbhattarai.firm.portal.ClientDto;
import com.dbhattarai.firm.portal.ClientRepository;
import com.dbhattarai.firm.portal.ResourceNotFoundException;
import com.dbhattarai.firm.portal.User;
import com.dbhattarai.firm.portal.UserRepository;
import com.dbhattarai.firm.security.AuditService;
import com.dbhattarai.firm.security.FirmUserDetails;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service managing client KYC master metadata, statutory engagement tracker workflows,
 * and the 18-digit ICAI UDIN governance registry.
 */
@Service
public class PracticeService {

    private final EngagementRepository engagementRepository;
    private final UdinRepository udinRepository;
    private final ClientRepository clientRepository;
    private final UserRepository userRepository;
    private final AuditService auditService;

    public PracticeService(
            EngagementRepository engagementRepository,
            UdinRepository udinRepository,
            ClientRepository clientRepository,
            UserRepository userRepository,
            AuditService auditService) {
        this.engagementRepository = engagementRepository;
        this.udinRepository = udinRepository;
        this.clientRepository = clientRepository;
        this.userRepository = userRepository;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<EngagementDto> getEngagementsForCurrentUser(Authentication authentication) {
        Actor actor = resolveActor(authentication);
        List<Engagement> list = actor.isAdmin()
                ? engagementRepository.findAllByOrderByDueDateAscIdDesc()
                : engagementRepository.findByAssignedToIdOrderByDueDateAscIdDesc(actor.userId());
        return list.stream()
                .map(e -> EngagementDto.from(e, resolveUdinNumber(e.getId())))
                .toList();
    }

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public EngagementDto createEngagement(CreateEngagementRequest request) {
        Client client = clientRepository.findById(request.clientId())
                .orElseThrow(() -> new ResourceNotFoundException("Client not found: " + request.clientId()));
        User assignee = userRepository.findById(request.assignedToId())
                .orElseThrow(() -> new ResourceNotFoundException("Assigned user not found: " + request.assignedToId()));
        User partner = null;
        if (request.partnerId() != null) {
            partner = userRepository.findById(request.partnerId())
                    .orElseThrow(() -> new ResourceNotFoundException("Partner user not found: " + request.partnerId()));
        }

        Engagement e = new Engagement();
        e.setClient(client);
        e.setTitle(sanitizeText(request.title()));
        e.setPracticeArea(request.practiceArea());
        e.setFiscalYear(sanitizeText(request.fiscalYear()));
        e.setAssessmentYear(request.assessmentYear() != null ? sanitizeText(request.assessmentYear()) : null);
        e.setStatus(EngagementStatus.NOT_STARTED);
        e.setDueDate(request.dueDate());
        e.setAssignedTo(assignee);
        e.setPartner(partner);
        e.setNotes(request.notes() != null ? sanitizeText(request.notes()) : null);

        Engagement saved = engagementRepository.save(e);
        auditService.record(
                "ENGAGEMENT_CREATED",
                "ENGAGEMENT",
                String.valueOf(saved.getId()),
                "SUCCESS",
                "Created engagement " + saved.getPracticeArea() + " for client " + client.getId());
        return EngagementDto.from(saved, null);
    }

    @Transactional
    public EngagementDto updateEngagementStatus(
            Long engagementId,
            UpdateEngagementStatusRequest request,
            Authentication authentication) {
        Actor actor = resolveActor(authentication);
        Engagement engagement = engagementRepository.findWithDetailsById(engagementId)
                .orElseThrow(() -> new ResourceNotFoundException("Engagement not found: " + engagementId));

        if (!actor.isAdmin()) {
            if (engagement.getAssignedTo() == null || !engagement.getAssignedTo().getId().equals(actor.userId())) {
                throw new AccessDeniedException("You are not authorized to access this engagement");
            }
            if (request.status().isFinalCloseout()) {
                throw new AccessDeniedException("Only a partner (ADMIN) may mark an engagement as FILED/ACKNOWLEDGED");
            }
        }

        if (request.status().isFinalCloseout()
                && engagement.getPracticeArea().requiresUdin()
                && !udinRepository.existsByEngagementIdAndRevokedFalse(engagement.getId())) {
            throw new IllegalArgumentException(
                    "An active 18-digit ICAI UDIN must be registered before closing an audit/assurance engagement.");
        }

        engagement.setStatus(request.status());
        Engagement saved = engagementRepository.save(engagement);
        auditService.record(
                "ENGAGEMENT_STATUS_UPDATED",
                "ENGAGEMENT",
                String.valueOf(saved.getId()),
                "SUCCESS",
                "Updated engagement status to " + saved.getStatus().name());
        return EngagementDto.from(saved, resolveUdinNumber(saved.getId()));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public ClientDto updateClientKyc(Long clientId, UpdateClientKycRequest request) {
        Client client = clientRepository.findById(clientId)
                .orElseThrow(() -> new ResourceNotFoundException("Client not found: " + clientId));
        if (request.constitution() != null) {
            client.setConstitution(sanitizeText(request.constitution()));
        }
        if (request.pan() != null && !request.pan().isBlank()) {
            client.setPan(request.pan().trim().toUpperCase(Locale.ROOT));
        }
        if (request.gstin() != null && !request.gstin().isBlank()) {
            client.setGstin(request.gstin().trim().toUpperCase(Locale.ROOT));
        }
        if (request.tan() != null && !request.tan().isBlank()) {
            client.setTan(request.tan().trim().toUpperCase(Locale.ROOT));
        }
        if (request.cinLlpin() != null) {
            client.setCinLlpin(sanitizeText(request.cinLlpin().toUpperCase(Locale.ROOT)));
        }
        if (request.stateJurisdiction() != null) {
            client.setStateJurisdiction(sanitizeText(request.stateJurisdiction()));
        }
        if (request.authorizedSignatory() != null) {
            client.setAuthorizedSignatory(sanitizeText(request.authorizedSignatory()));
        }

        Client saved = clientRepository.save(client);
        auditService.record(
                "CLIENT_KYC_UPDATED",
                "CLIENT",
                String.valueOf(saved.getId()),
                "SUCCESS",
                "Updated client KYC compliance identifiers");
        return ClientDto.from(saved);
    }

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public UdinDto registerUdin(RegisterUdinRequest request, Authentication authentication) {
        String normalizedUdin = request.udin().trim().toUpperCase(Locale.ROOT);
        String membershipNo = request.partnerMembershipNo().trim();
        if (!normalizedUdin.substring(2, 8).equals(membershipNo)) {
            throw new IllegalArgumentException(
                    "UDIN digits 3-8 must match the signing partner's 6-digit ICAI membership number.");
        }
        if (udinRepository.existsByUdin(normalizedUdin)) {
            throw new IllegalArgumentException("UDIN already exists in registry: " + normalizedUdin);
        }

        Engagement engagement = engagementRepository.findWithDetailsById(request.engagementId())
                .orElseThrow(() -> new ResourceNotFoundException("Engagement not found: " + request.engagementId()));
        if (udinRepository.existsByEngagementIdAndRevokedFalse(engagement.getId())) {
            throw new IllegalArgumentException("An active UDIN is already bound to engagement " + engagement.getId());
        }

        Actor actor = resolveActor(authentication);
        User signer = userRepository.findById(actor.userId())
                .orElseThrow(() -> new AccessDeniedException("Signing user not found"));

        UdinRecord record = new UdinRecord();
        record.setUdin(normalizedUdin);
        record.setEngagement(engagement);
        record.setClient(engagement.getClient());
        record.setPartnerMembershipNo(membershipNo);
        record.setDocumentType(sanitizeText(request.documentType()));
        record.setDocumentDescription(
                request.documentDescription() != null ? sanitizeText(request.documentDescription()) : null);
        record.setGeneratedAtIst(Instant.now());
        record.setSignedBy(signer);
        record.setRevoked(false);

        UdinRecord saved = udinRepository.save(record);
        auditService.record(
                "UDIN_REGISTERED",
                "UDIN",
                saved.getUdin(),
                "SUCCESS",
                "Bound UDIN to engagement " + engagement.getId());
        return UdinDto.from(saved);
    }

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public List<UdinDto> listUdins() {
        return udinRepository.findAllByOrderByGeneratedAtIstDesc().stream()
                .map(UdinDto::from)
                .toList();
    }

    private String resolveUdinNumber(Long engagementId) {
        return udinRepository.findByEngagementIdAndRevokedFalse(engagementId)
                .map(UdinRecord::getUdin)
                .orElse(null);
    }

    private Actor resolveActor(Authentication authentication) {
        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            throw new AccessDeniedException("Authentication required");
        }
        boolean isAdmin = authentication.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
        boolean isEmployee = authentication.getAuthorities().stream()
                .anyMatch(a -> "ROLE_EMPLOYEE".equals(a.getAuthority()));
        if (!isAdmin && !isEmployee) {
            throw new AccessDeniedException("Insufficient portal role");
        }
        Long userId = (authentication.getPrincipal() instanceof FirmUserDetails details)
                ? details.getId()
                : null;
        if (userId == null) {
            userId = userRepository.findByUsername(authentication.getName())
                    .map(User::getId)
                    .orElseThrow(() -> new AccessDeniedException("Authenticated user not found"));
        }
        return new Actor(userId, isAdmin);
    }

    private static String sanitizeText(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.replaceAll("[\\u0000-\\u001F\\u007F<>]", "").trim();
    }

    private record Actor(Long userId, boolean isAdmin) {}
}
