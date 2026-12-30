package com.safedeal.testsupport;

import com.safedeal.domain.auth.client.KakaoOauthClient;
import com.safedeal.domain.auth.client.KakaoOauthProperties;
import com.safedeal.domain.auth.client.KakaoProfile;
import com.safedeal.domain.auth.exception.AuthErrorCode;
import com.safedeal.global.exception.BusinessException;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

@Primary
@Component
public class FakeKakaoOauthClient extends KakaoOauthClient {

    public static final String BOOM = "boom";

    private final Map<String, KakaoProfile> profiles = new ConcurrentHashMap<>();
    private final AtomicInteger fetchCount = new AtomicInteger();
    private volatile boolean calledInTransaction;

    public FakeKakaoOauthClient(KakaoOauthProperties properties) {
        super(properties);
    }

    @Override
    public KakaoProfile fetchProfile(String code) {
        fetchCount.incrementAndGet();
        calledInTransaction = TransactionSynchronizationManager.isActualTransactionActive();
        if (BOOM.equals(code)) {
            throw new IllegalStateException("예상하지 못한 장애 흉내");
        }
        KakaoProfile profile = profiles.get(code);
        if (profile == null) {
            throw new BusinessException(AuthErrorCode.OAUTH_PROVIDER_FAILED);
        }
        return profile;
    }

    public void register(String code, KakaoProfile profile) {
        profiles.put(code, profile);
    }

    public int fetchCount() {
        return fetchCount.get();
    }

    public boolean calledInTransaction() {
        return calledInTransaction;
    }

    public void reset() {
        profiles.clear();
        fetchCount.set(0);
    }

    public static KakaoProfile verified(long id, String email) {
        return new KakaoProfile(id, new KakaoProfile.Account(false, true, true, email));
    }

    public static KakaoProfile account(long id, Boolean needsAgreement, Boolean valid, Boolean verified, String email) {
        return new KakaoProfile(id, new KakaoProfile.Account(needsAgreement, valid, verified, email));
    }
}
