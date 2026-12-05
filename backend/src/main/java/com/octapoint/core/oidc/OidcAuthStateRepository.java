package com.octapoint.core.oidc;

import org.springframework.data.jpa.repository.JpaRepository;

public interface OidcAuthStateRepository extends JpaRepository<OidcAuthState, String> {
}
