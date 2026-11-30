package com.dbhattarai.firm.publicsite.entity;

import com.dbhattarai.firm.security.EncryptedStringConverter;
import com.dbhattarai.firm.security.PiiCryptoService;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * Persistent quick callback request submitted from the hero lead card
 * with AES-256-GCM encryption at rest on client PII columns.
 */
@Entity
@Table(name = "quick_callbacks")
public class QuickCallback {

    @Id
    @Column(name = "id", length = 64, nullable = false)
    private String id;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "name", columnDefinition = "TEXT", nullable = false)
    private String name;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "phone", columnDefinition = "TEXT", nullable = false)
    private String phone;

    @Column(name = "phone_hmac", length = 64)
    private String phoneHmac;

    @Column(name = "topic", length = 80, nullable = false)
    private String topic;

    @Column(name = "is_priority", nullable = false)
    private boolean isPriority = false;

    @Column(name = "status", length = 30, nullable = false)
    private String status = "queued";

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @PrePersist
    protected void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
        if (this.status == null || this.status.isBlank()) {
            this.status = "queued";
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
            this.phoneHmac = crypto.hmacSha256(this.phone);
        }
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getPhone() {
        return phone;
    }

    public void setPhone(String phone) {
        this.phone = phone;
    }

    public String getTopic() {
        return topic;
    }

    public void setTopic(String topic) {
        this.topic = topic;
    }

    public boolean isPriority() {
        return isPriority;
    }

    public void setPriority(boolean priority) {
        isPriority = priority;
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
