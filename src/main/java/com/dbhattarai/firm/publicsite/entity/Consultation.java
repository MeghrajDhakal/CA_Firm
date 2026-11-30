package com.dbhattarai.firm.publicsite.entity;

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
 * Persistent consultation booking inquiry submitted through the public engagement hub
 * with AES-256-GCM encryption at rest on client PII columns.
 */
@Entity
@Table(name = "consultations")
public class Consultation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "booking_id", length = 32, nullable = false, unique = true)
    private String bookingId;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "client_name", columnDefinition = "TEXT", nullable = false)
    private String clientName;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "client_phone", columnDefinition = "TEXT", nullable = false)
    private String clientPhone;

    @Column(name = "phone_hmac", length = 64)
    private String phoneHmac;

    @Column(name = "practice_area", length = 80, nullable = false)
    private String practiceArea;

    @Column(name = "office", length = 80, nullable = false)
    private String office;

    @Column(name = "mode", length = 60, nullable = false)
    private String mode;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "notes", columnDefinition = "TEXT")
    private String notes;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "whatsapp_url", columnDefinition = "TEXT", nullable = false)
    private String whatsappUrl;

    @Column(name = "status", length = 30, nullable = false)
    private String status = "NEW";

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @PrePersist
    protected void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
        if (this.status == null || this.status.isBlank()) {
            this.status = "NEW";
        }
        refreshBlindIndex();
    }

    @PreUpdate
    protected void onUpdate() {
        refreshBlindIndex();
    }

    private void refreshBlindIndex() {
        PiiCryptoService crypto = PiiCryptoService.getActiveInstance();
        if (crypto != null) {
            this.phoneHmac = crypto.hmacSha256(this.clientPhone);
        }
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getBookingId() {
        return bookingId;
    }

    public void setBookingId(String bookingId) {
        this.bookingId = bookingId;
    }

    public String getClientName() {
        return clientName;
    }

    public void setClientName(String clientName) {
        this.clientName = clientName;
    }

    public String getClientPhone() {
        return clientPhone;
    }

    public void setClientPhone(String clientPhone) {
        this.clientPhone = clientPhone;
    }

    public String getPracticeArea() {
        return practiceArea;
    }

    public void setPracticeArea(String practiceArea) {
        this.practiceArea = practiceArea;
    }

    public String getOffice() {
        return office;
    }

    public void setOffice(String office) {
        this.office = office;
    }

    public String getMode() {
        return mode;
    }

    public void setMode(String mode) {
        this.mode = mode;
    }

    public String getNotes() {
        return notes;
    }

    public void setNotes(String notes) {
        this.notes = notes;
    }

    public String getWhatsappUrl() {
        return whatsappUrl;
    }

    public void setWhatsappUrl(String whatsappUrl) {
        this.whatsappUrl = whatsappUrl;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
