package com.octapoint.core.tenant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "tenants")
public class Tenant {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 255)
    private String name;

    @Column(length = 255)
    private String email;

    @Column(length = 50)
    private String phone;

    @Column(nullable = false, length = 50)
    private String status = TenantStatus.PENDING.name();

    @Column(name = "gas_quota_mist", nullable = false)
    private Long gasQuotaMist = 500_000_000L;

    @Column(name = "gas_used_mist", nullable = false)
    private Long gasUsedMist = 0L;

    @Column(name = "webhook_url", length = 500)
    private String webhookUrl;

    @Column(name = "webhook_secret", length = 255)
    private String webhookSecret;

    @Column(name = "subscription_plan", nullable = false, length = 50)
    private String subscriptionPlan = "STARTER";

    @Column(length = 64, unique = true)
    private String slug;

    @Column(name = "brand_color", length = 16)
    private String brandColor = "#0f766e";

    @Column(name = "logo_url", length = 500)
    private String logoUrl;

    @Column(name = "created_at")
    private Instant createdAt;

    @Column(name = "updated_at")
    private Instant updatedAt;

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        if (gasQuotaMist == null) {
            gasQuotaMist = 500_000_000L;
        }
        if (gasUsedMist == null) {
            gasUsedMist = 0L;
        }
        if (subscriptionPlan == null) {
            subscriptionPlan = "STARTER";
        }
        if ((slug == null || slug.isBlank()) && id != null) {
            slug = id.toLowerCase().replaceAll("[^a-z0-9-]+", "-");
        }
        if (brandColor == null || brandColor.isBlank()) {
            brandColor = "#0f766e";
        }
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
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

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getPhone() {
        return phone;
    }

    public void setPhone(String phone) {
        this.phone = phone;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public TenantStatus getStatusEnum() {
        return TenantStatus.valueOf(status);
    }

    public Long getGasQuotaMist() {
        return gasQuotaMist;
    }

    public void setGasQuotaMist(Long gasQuotaMist) {
        this.gasQuotaMist = gasQuotaMist;
    }

    public Long getGasUsedMist() {
        return gasUsedMist;
    }

    public void setGasUsedMist(Long gasUsedMist) {
        this.gasUsedMist = gasUsedMist;
    }

    public String getWebhookUrl() {
        return webhookUrl;
    }

    public void setWebhookUrl(String webhookUrl) {
        this.webhookUrl = webhookUrl;
    }

    public String getWebhookSecret() {
        return webhookSecret;
    }

    public void setWebhookSecret(String webhookSecret) {
        this.webhookSecret = webhookSecret;
    }

    public String getSubscriptionPlan() {
        return subscriptionPlan;
    }

    public void setSubscriptionPlan(String subscriptionPlan) {
        this.subscriptionPlan = subscriptionPlan;
    }

    public String getSlug() {
        return slug;
    }

    public void setSlug(String slug) {
        this.slug = slug;
    }

    public String getBrandColor() {
        return brandColor;
    }

    public void setBrandColor(String brandColor) {
        this.brandColor = brandColor;
    }

    public String getLogoUrl() {
        return logoUrl;
    }

    public void setLogoUrl(String logoUrl) {
        this.logoUrl = logoUrl;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
