package com.safedeal.domain.auth.repository;

import com.safedeal.domain.auth.entity.OauthAccount;
import com.safedeal.domain.auth.entity.OauthProvider;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface OauthAccountRepository extends JpaRepository<OauthAccount, Long> {

    Optional<OauthAccount> findByProviderAndProviderUserId(OauthProvider provider, String providerUserId);

    boolean existsByUserIdAndProvider(Long userId, OauthProvider provider);
}
