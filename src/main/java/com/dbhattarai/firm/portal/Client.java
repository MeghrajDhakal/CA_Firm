package com.dbhattarai.firm.portal;

import com.dbhattarai.firm.security.EncryptedStringConverter;
import com.dbhattarai.firm.security.PiiCryptoService;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * Firm client entity mapped to the {@code clients} table with AES-256-GCM PII encryption.
 */
@Entity
@Table(name = "clients")
public class Client {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "name", nullable = false, columnDefinition = "TEXT")
    private String name;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "pan", columnDefinition = "TEXT")
    private String pan;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "gstin", columnDefinition = "TEXT")
    private String gstin;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "phone", nullable = false, columnDefinition = "TEXT")
    private String phone;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "email", columnDefinition = "TEXT")
    private String email;

    @Column(name = "pan_hmac", length = 64)
    private String panHmac;

    @Column(name = "phone_hmac", length = 64)
    private String phoneHmac;

    @Column(name = "office_hub", nullable = false, length = 40)
    private String officeHub = "guwahati";

    @Column(name = "constitution", length = 40)
    private String constitution;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "tan", columnDefinition = "TEXT")
    private String tan;

    @Column(name = "cin_llpin", length = 30)
    private String cinLlpin;

    @Column(name = "state_jurisdiction", length = 60)
    private String stateJurisdiction;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "authorized_signatory", columnDefinition = "TEXT")
    private String authorizedSignatory;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public Client() {
    }

    public Client(String name, String pan, String gstin, String phone, String email, String officeHub) {
        this.name = name;
        this.pan = pan;
        this.gstin = gstin;
        this.phone = phone;
        this.email = email;
        this.officeHub = (officeHub == null || officeHub.isBlank()) ? "guwahati" : officeHub;
    }

    @PrePersist
    void prePersist() {
        if (this.officeHub == null || this.officeHub.isBlank()) {
            this.officeHub = "guwahati";
        }
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
        refreshBlindIndexes();
    }

    @PreUpdate
    void preUpdate() {
        refreshBlindIndexes();
    }

    private void refreshBlindIndexes() {
        PiiCryptoService crypto = PiiCryptoService.getActiveInstance();
        if (crypto != null) {
            this.panHmac = crypto.hmacSha256(this.pan);
            this.phoneHmac = crypto.hmacSha256(this.phone);
        }
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getPan() {
        return pan;
    }

    public void setPan(String pan) {
        this.pan = pan;
    }

    public String getGstin() {
        return gstin;
    }

    public void setGstin(String gstin) {
        this.gstin = gstin;
    }

    public String getPhone() {
        return phone;
    }

    public void setPhone(String phone) {
        this.phone = phone;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getOfficeHub() {
        return officeHub;
    }

    public void setOfficeHub(String officeHub) {
        this.officeHub = officeHub;
    }

    public String getConstitution() {
        return constitution;
    }

    public void setConstitution(String constitution) {
        this.constitution = constitution;
    }

    public String getTan() {
        return tan;
    }

    public void setTan(String tan) {
        this.tan = tan;
    }

    public String getCinLlpin() {
        return cinLlpin;
    }

    public void setCinLlpin(String cinLlpin) {
        this.cinLlpin = cinLlpin;
    }

    public String getStateJurisdiction() {
        return stateJurisdiction;
    }

    public void setStateJurisdiction(String stateJurisdiction) {
        this.stateJurisdiction = stateJurisdiction;
    }

    public String getAuthorizedSignatory() {
        return authorizedSignatory;
    }

    public void setAuthorizedSignatory(String authorizedSignatory) {
        this.authorizedSignatory = authorizedSignatory;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
