package com.safedeal.domain.report;

import com.safedeal.domain.chat.entity.ChatMessage;
import com.safedeal.domain.chat.entity.ChatRoom;
import com.safedeal.domain.chat.repository.ChatMessageRepository;
import com.safedeal.domain.chat.repository.ChatRoomRepository;
import com.safedeal.domain.listing.entity.ItemCondition;
import com.safedeal.domain.listing.entity.Listing;
import com.safedeal.domain.listing.repository.CategoryRepository;
import com.safedeal.domain.listing.repository.ListingRepository;
import com.safedeal.domain.report.dto.ReportCreateRequest;
import com.safedeal.domain.report.entity.ReportReason;
import com.safedeal.domain.report.entity.ReportTargetType;
import com.safedeal.domain.report.repository.ReportRepository;
import com.safedeal.domain.user.entity.User;
import com.safedeal.domain.user.repository.UserRepository;
import com.safedeal.global.exception.BusinessException;
import com.safedeal.global.exception.ErrorCode;
import com.safedeal.global.util.PublicIdGenerator;
import com.safedeal.testsupport.IntegrationTestSupport;
import com.safedeal.testsupport.MutableClock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

public abstract class ReportCreateIntegrationSupport extends IntegrationTestSupport {

    @Autowired protected ReportRepository reportRepository;
    @Autowired protected ListingRepository listingRepository;
    @Autowired protected CategoryRepository categoryRepository;
    @Autowired protected ChatRoomRepository chatRoomRepository;
    @Autowired protected ChatMessageRepository chatMessageRepository;
    @Autowired protected UserRepository userRepository;
    @Autowired protected PublicIdGenerator publicIdGenerator;
    @Autowired protected StringRedisTemplate redisTemplate;
    @Autowired protected JdbcTemplate jdbcTemplate;
    @Autowired protected MutableClock clock;

    private final List<Long> createdUserIds = new ArrayList<>();

    @BeforeEach
    @AfterEach
    void cleanUp() {
        clock.reset();
        reportRepository.deleteAllInBatch();
        chatMessageRepository.deleteAllInBatch();
        chatRoomRepository.deleteAllInBatch();
        listingRepository.deleteAllInBatch();
        userRepository.deleteAllByIdInBatch(createdUserIds);
        createdUserIds.clear();
        Set<String> limitKeys = redisTemplate.keys("rate:v1:*:report:*");
        if (limitKeys != null && !limitKeys.isEmpty()) {
            redisTemplate.delete(limitKeys);
        }
    }

    protected User user() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        User user = userRepository.saveAndFlush(
                User.createLocal("rpt-" + suffix + "@safedeal.test", "hash", "rpt" + suffix));
        createdUserIds.add(user.getId());
        return user;
    }

    protected void changeStatus(User user, String status) {
        jdbcTemplate.update("UPDATE users SET status = ? WHERE id = ?", status, user.getId());
    }

    protected Listing activeListing(User seller) {
        return listingRepository.saveAndFlush(Listing.register(
                publicIdGenerator.generate(), seller.getId(), "신고 테스트용 매물", "설명", 500_000,
                categoryRepository.findByCode("DIGITAL_PHONE").orElseThrow(),
                ItemCondition.USED, "서울특별시", "강남구", false));
    }

    protected ChatRoom room(Listing listing, User buyer) {
        return chatRoomRepository.saveAndFlush(ChatRoom.open(
                publicIdGenerator.generate(), listing.getId(), buyer.getId(), listing.getSellerId()));
    }

    protected Long message(ChatRoom room, User sender) {
        return chatMessageRepository.saveAndFlush(ChatMessage.write(
                room.getId(), sender.getId(), "문제 발언", UUID.randomUUID().toString())).getId();
    }

    protected static ReportCreateRequest listingRequest(Listing listing, ReportReason reason, String detail) {
        return new ReportCreateRequest(ReportTargetType.LISTING, listing.getPublicId(), reason, detail, null);
    }

    protected static ReportCreateRequest chatRequest(ChatRoom room, Long evidenceMessageId, String detail) {
        return new ReportCreateRequest(ReportTargetType.CHAT, room.getPublicId(), ReportReason.ABUSE, detail,
                evidenceMessageId);
    }

    protected static ErrorCode errorCodeOf(Object outcome) {
        assertThat(outcome).isInstanceOf(BusinessException.class);
        return ((BusinessException) outcome).getErrorCode();
    }

    protected static List<Object> runConcurrently(List<Callable<?>> tasks) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(tasks.size());
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<?> task : tasks) {
                futures.add(pool.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    try {
                        return task.call();
                    } catch (Exception e) {
                        return e;
                    }
                }));
            }
            List<Object> outcomes = new ArrayList<>();
            for (Future<Object> future : futures) {
                outcomes.add(future.get(30, TimeUnit.SECONDS));
            }
            return outcomes;
        } finally {
            pool.shutdownNow();
            pool.awaitTermination(10, TimeUnit.SECONDS);
        }
    }
}
