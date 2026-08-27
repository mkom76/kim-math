package com.example.repository;

import com.example.entity.OAuthIdentity;
import com.example.entity.OAuthProvider;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface OAuthIdentityRepository extends JpaRepository<OAuthIdentity, Long> {
    Optional<OAuthIdentity> findByProviderAndProviderSubject(
            OAuthProvider provider,
            String providerSubject);
    Optional<OAuthIdentity> findByAccount_IdAndProvider(Long accountId, OAuthProvider provider);
}
