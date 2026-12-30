package com.safedeal.domain.trust.repository;

import com.safedeal.domain.trust.entity.TrustReasonCode;
import com.safedeal.domain.trust.entity.TrustRefType;
import com.safedeal.domain.trust.entity.TrustScoreLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;

public interface TrustScoreLogRepository extends JpaRepository<TrustScoreLog, Long> {

    boolean existsByEventId(String eventId);

    boolean existsByUserIdAndReasonCodeAndRefTypeAndRefId(
            Long userId, TrustReasonCode reasonCode, TrustRefType refType, Long refId);

    @Query("""
            select count(l) from TrustScoreLog l
             where l.userId = :userId
               and l.counterpartyId = :counterpartyId
               and l.reasonCode = :reasonCode
               and l.delta <> 0
               and l.createdAt >= :since
            """)
    long countGrantedSince(@Param("userId") Long userId,
                           @Param("counterpartyId") Long counterpartyId,
                           @Param("reasonCode") TrustReasonCode reasonCode,
                           @Param("since") Instant since);
}
