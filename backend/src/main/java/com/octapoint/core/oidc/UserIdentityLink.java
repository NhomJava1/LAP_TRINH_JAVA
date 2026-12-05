package com.octapoint.core.oidc;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "user_identity_links")
public class UserIdentityLink {

    @Id
    @Column(length = 64)
    private String id;

    @Column(name = "user_id", nullable = false, length = 64)
    private String userId;

    @Column(nullable = false, length = 32)
    private String provider;

    @Column(name = "provider_subject", nullable = false, length = 255)
    private String providerSubject;

    @Column(length = 255)
    private String email;

    @Column(name = "sui_zklogin_address", length = 128)
    private String suiZkLoginAddress;

    @Column(name = "enoki_salt_ref", length = 255)
    private String enokiSaltRef;

    @Column(name = "linked_at", nullable = false)
    private Instant linkedAt;

    @PrePersist
    void onCreate() {
        if (linkedAt == null) {
            linkedAt = Instant.now();
        }
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public String getProvider() { return provider; }
    public void setProvider(String provider) { this.provider = provider; }
    public String getProviderSubject() { return providerSubject; }
    public void setProviderSubject(String providerSubject) { this.providerSubject = providerSubject; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String getSuiZkLoginAddress() { return suiZkLoginAddress; }
    public void setSuiZkLoginAddress(String suiZkLoginAddress) { this.suiZkLoginAddress = suiZkLoginAddress; }
    public String getEnokiSaltRef() { return enokiSaltRef; }
    public void setEnokiSaltRef(String enokiSaltRef) { this.enokiSaltRef = enokiSaltRef; }
    public Instant getLinkedAt() { return linkedAt; }
    public void setLinkedAt(Instant linkedAt) { this.linkedAt = linkedAt; }
}
