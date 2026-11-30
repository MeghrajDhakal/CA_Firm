package com.dbhattarai.firm.practice;

import com.dbhattarai.firm.portal.Client;
import com.dbhattarai.firm.portal.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * ICAI 18-digit UDIN governance record linked to a certified engagement.
 */
@Entity
@Table(name = "udin_records")
public class UdinRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "udin", nullable = false, unique = true, length = 18)
    private String udin;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "engagement_id", nullable = false, unique = true)
    private Engagement engagement;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "client_id", nullable = false)
    private Client client;

    @Column(name = "partner_membership_no", nullable = false, length = 6)
    private String partnerMembershipNo;

    @Column(name = "document_type", nullable = false, length = 80)
    private String documentType;

    @Column(name = "document_description", length = 300)
    private String documentDescription;

    @Column(name = "generated_at_ist", nullable = false, updatable = false)
    private Instant generatedAtIst;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "signed_by_id", nullable = false)
    private User signedBy;

    @Column(name = "revoked", nullable = false)
    private boolean revoked = false;

    @PrePersist
    void prePersist() {
        if (this.generatedAtIst == null) {
            this.generatedAtIst = Instant.now();
        }
    }

    public Long getId() { return id; }
    public String getUdin() { return udin; }
    public void setUdin(String udin) { this.udin = udin; }
    public Engagement getEngagement() { return engagement; }
    public void setEngagement(Engagement engagement) { this.engagement = engagement; }
    public Client getClient() { return client; }
    public void setClient(Client client) { this.client = client; }
    public String getPartnerMembershipNo() { return partnerMembershipNo; }
    public void setPartnerMembershipNo(String partnerMembershipNo) { this.partnerMembershipNo = partnerMembershipNo; }
    public String getDocumentType() { return documentType; }
    public void setDocumentType(String documentType) { this.documentType = documentType; }
    public String getDocumentDescription() { return documentDescription; }
    public void setDocumentDescription(String documentDescription) { this.documentDescription = documentDescription; }
    public Instant getGeneratedAtIst() { return generatedAtIst; }
    public void setGeneratedAtIst(Instant generatedAtIst) { this.generatedAtIst = generatedAtIst; }
    public User getSignedBy() { return signedBy; }
    public void setSignedBy(User signedBy) { this.signedBy = signedBy; }
    public boolean isRevoked() { return revoked; }
    public void setRevoked(boolean revoked) { this.revoked = revoked; }
}
