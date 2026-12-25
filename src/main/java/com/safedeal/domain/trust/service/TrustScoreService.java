package com.safedeal.domain.trust.service;

import com.safedeal.domain.trust.TrustScore;
import com.safedeal.domain.trust.dto.TrustScoreChange;
import com.safedeal.domain.trust.entity.TrustReasonCode;
import com.safedeal.domain.trust.entity.TrustScoreLog;
import com.safedeal.domain.trust.repository.TrustScoreLogRepository;
import com.safedeal.domain.user.entity.User;
import com.safedeal.domain.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;

@Slf4j
@Service
@RequiredArgsConstructor
public class TrustScoreService {

    private static final long SAME_COUNTERPARTY_MONTHLY_LIMIT = 3;

    private final TrustScoreLogRepository logRepository;
    private final UserRepository userRepository;

    @Transactional
    public void apply(TrustScoreChange change) {
        validate(change);

        User user = userRepository.findForTrustScoreUpdate(change.userId()).orElse(null);
        if (user == null) {
            log.warn("신뢰도 반영 대상 없음 - 건너뛴다. userId={} reason={}",
                    change.userId(), change.reasonCode());
            return;
        }

        if (alreadyApplied(change)) {
            log.debug("신뢰도 중복 수신 - 무시한다. eventId={}", change.eventId());
            return;
        }

        int delta = resolveDelta(change);
        boolean floorReleased = user.isReportedFlag() || change.reasonCode().releasesFloor();
        int newScore = TrustScore.clamp(user.getTrustScore() + delta, floorReleased);
        boolean floorAfter = resolveFloorState(floorReleased, delta, newScore);

        logRepository.save(TrustScoreLog.record(
                change.userId(), change.reasonCode(), change.refType(), change.refId(),
                newScore - user.getTrustScore(),
                newScore, change.counterpartyId(), change.eventId()));

        user.applyTrustScore(newScore, floorAfter);
    }

    private void validate(TrustScoreChange change) {
        if (change.reasonCode().isAbuseCapped() && change.counterpartyId() == null) {
            throw new IllegalArgumentException(
                    "거래완료 이벤트에 counterpartyId가 없습니다 - eventId=" + change.eventId());
        }
    }

    private boolean alreadyApplied(TrustScoreChange change) {
        return logRepository.existsByEventId(change.eventId())
                || logRepository.existsByUserIdAndReasonCodeAndRefTypeAndRefId(
                        change.userId(), change.reasonCode(), change.refType(), change.refId());
    }

    private int resolveDelta(TrustScoreChange change) {
        TrustReasonCode reason = change.reasonCode();
        if (!reason.isAbuseCapped()) {
            return reason.delta();
        }
        long granted = logRepository.countGrantedSince(
                change.userId(), change.counterpartyId(), reason, currentMonthStart());
        if (granted >= SAME_COUNTERPARTY_MONTHLY_LIMIT) {
            log.info("동일 상대 월 한도 초과 - 가산하지 않는다. userId={} counterpartyId={} 이번달={}",
                    change.userId(), change.counterpartyId(), granted);
            return 0;
        }
        return reason.delta();
    }

    private boolean resolveFloorState(boolean floorReleased, int delta, int newScore) {
        if (!floorReleased) {
            return false;
        }
        boolean recovered = delta > 0 && newScore >= TrustScore.PROTECTED_FLOOR;
        return !recovered;
    }

    private Instant currentMonthStart() {
        return YearMonth.now(ZoneOffset.UTC).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC);
    }
}
