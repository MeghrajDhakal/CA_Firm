package com.dbhattarai.firm.portal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * Firm client entity mapped to the {@code clients} table.
 */
@Entity
@Table(name = "clients")
public class Client {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "name", nullable = false, length = 150)
    private String name;

    @Column(name = "pan", length = 20)
    private String pan;

    @Column(name = "gstin", length = 25)
    private String gstin;

    @Column(name = "phone", nullable = false, length = 25)
    private String phone;

    @Column(name = "email", length = 120)
    private String email;

    @Column(name = "office_hub", nullable = false, length = 40)
    private String officeHub = "guwahati";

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

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
