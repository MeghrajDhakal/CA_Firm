package com.dbhattarai.firm.security;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * Append-only security & PII access audit ledger entry mapped to {@code audit_events}.
 */
@Entity
@Table(name = "audit_events")
public class AuditEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "occurred_at_ist", nullable = false, updatable = false)
    private Instant occurredAtIst;

    @Column(name = "actor_username", length = 80, updatable = false)
    private String actorUsername;

    @Column(name = "actor_role", length = 60, updatable = false)
    private String actorRole;

    @Column(name = "ip_hash", length = 64, updatable = false)
    private String ipHash;

    @Column(name = "action", nullable = false, length = 80, updatable = false)
    private String action;

    @Column(name = "resource_type", nullable = false, length = 60, updatable = false)
    private String resourceType;

    @Column(name = "resource_id", length = 120, updatable = false)
    private String resourceId;

    @Column(name = "outcome", nullable = false, length = 30, updatable = false)
    private String outcome;

    @Column(name = "details", length = 500, updatable = false)
    private String details;

    @PrePersist
    void prePersist() {
        if (this.occurredAtIst == null) {
            this.occurredAtIst = Instant.now();
        }
    }

    public Long getId() {
        return id;
    }

    public Instant getOccurredAtIst() {
        return occurredAtIst;
    }

    public void setOccurredAtIst(Instant occurredAtIst) {
        this.occurredAtIst = occurredAtIst;
    }

    public String getActorUsername() {
        return actorUsername;
    }

    public void setActorUsername(String actorUsername) {
        this.actorUsername = actorUsername;
    }

    public String getActorRole() {
        return actorRole;
    }

    public void setActorRole(String actorRole) {
        this.actorRole = actorRole;
    }

    public String getIpHash() {
        return ipHash;
    }

    public void setIpHash(String ipHash) {
        this.ipHash = ipHash;
    }

    public String getAction() {
        return action;
    }

    public void setAction(String action) {
        this.action = action;
    }

    public String getResourceType() {
        return resourceType;
    }

    public void setResourceType(String resourceType) {
        this.resourceType = resourceType;
    }

    public String getResourceId() {
        return resourceId;
    }

    public void setResourceId(String resourceId) {
        this.resourceId = resourceId;
    }

    public String getOutcome() {
        return outcome;
    }

    public void setOutcome(String outcome) {
        this.outcome = outcome;
    }

    public String getDetails() {
        return details;
    }

    public void setDetails(String details) {
        this.details = details;
    }
}
