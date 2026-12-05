package com.octapoint.core.oidc;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface UserIdentityLinkRepository extends JpaRepository<UserIdentityLink, String> {
    Optional<UserIdentityLink> findByProviderAndProviderSubject(String provider, String providerSubject);
    List<UserIdentityLink> findByUserIdOrderByLinkedAtDesc(String userId);
}
