package com.safedeal.domain.user.entity;

import com.safedeal.domain.trust.TrustScore;
import com.safedeal.global.entity.MutableEntity;
import com.safedeal.global.util.PublicId;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import org.hibernate.annotations.DynamicUpdate;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Entity
@DynamicUpdate
@Table(name = "users")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class User extends MutableEntity {

    public static final int INITIAL_TRUST_SCORE = TrustScore.INITIAL;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = PublicId.LENGTH, updatable = false)
    private String publicId;

    @Column(nullable = false, unique = true, length = 255)
    private String email;

    @Column(length = 60)
    private String passwordHash;

    @Column(nullable = false, unique = true, length = 20)
    private String nickname;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private UserRole role;

    @Column(nullable = false)
    private boolean emailVerified;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private UserStatus status;

    @Column(nullable = false)
    private int trustScore;

    @Column(nullable = false)
    private boolean reportedFlag;

    private Instant lastLoginAt;

    private Instant deletedAt;

    private User(String email, String passwordHash, String nickname) {
        this.publicId = PublicId.generate();
        this.email = email;
        this.passwordHash = passwordHash;
        this.nickname = nickname;
        this.role = UserRole.USER;
        this.emailVerified = false;
        this.status = UserStatus.ACTIVE;
        this.trustScore = INITIAL_TRUST_SCORE;
        this.reportedFlag = false;
    }

    public static User createLocal(String email, String encodedPassword, String nickname) {
        return new User(email, encodedPassword, nickname);
    }

    public static User createOauth(String email, String nickname) {
        User user = new User(email, null, nickname);
        user.verifyEmail();
        return user;
    }

    public void markLoggedIn(Instant at) {
        this.lastLoginAt = at;
    }

    public void verifyEmail() {
        this.emailVerified = true;
    }

    public boolean isLoginAllowed() {
        return status == UserStatus.ACTIVE && deletedAt == null;
    }

    public void changePassword(String encodedPassword) {
        this.passwordHash = encodedPassword;
    }

    public void applyTrustScore(int newScore, boolean floorReleased) {
        this.trustScore = newScore;
        this.reportedFlag = floorReleased;
    }

    public boolean hasPassword() {
        return passwordHash != null;
    }
}
