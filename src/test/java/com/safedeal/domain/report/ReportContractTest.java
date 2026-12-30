package com.safedeal.domain.report;

import com.safedeal.domain.notification.entity.NotificationTargetType;
import com.safedeal.domain.report.entity.Report;
import com.safedeal.domain.report.entity.ReportReason;
import com.safedeal.domain.report.entity.ReportTargetType;
import jakarta.persistence.Column;
import jakarta.persistence.Id;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ReportContractTest {

    @Test
    @DisplayName("신고의 식별자, 신고자, 대상, 피신고자, 사유는 접수한 뒤 고칠 수 없다")
    void reportIdentityIsNotUpdatable() {
        assertThat(updatableColumns()).doesNotContain("publicId", "reporterId", "targetType", "targetId",
                "targetPublicId", "accusedUserId", "reasonCode");
    }

    @Test
    @DisplayName("신고 엔티티에는 값을 바꾸는 메서드가 없다. 상태는 저장소의 조건부 UPDATE로만 바꾼다")
    void reportHasNoMutator() {
        assertThat(Arrays.stream(Report.class.getDeclaredMethods())
                .filter(method -> !Modifier.isStatic(method.getModifiers()) && !method.isSynthetic())
                .filter(method -> method.getReturnType() == void.class)
                .map(Method::getName))
                .isEmpty();
    }

    @Test
    @DisplayName("신고 대상 종류의 이름은 알림 대상 종류에도 있다")
    void targetTypeNamesExistInNotification() {
        assertThat(names(NotificationTargetType.values())).containsAll(names(ReportTargetType.values()));
    }

    @Test
    @DisplayName("신고 사유는 정책의 6종이다. 사유가 중복 판정 기준이라 이름을 바꾸면 기존 신고의 뜻이 달라진다")
    void reasonsAreFixed() {
        assertThat(names(ReportReason.values())).containsExactlyInAnyOrder(
                "FRAUD", "PROHIBITED", "SPAM", "ABUSE", "IMPERSONATION", "ETC");
    }

    private static List<String> names(Enum<?>[] values) {
        return Arrays.stream(values).map(Enum::name).toList();
    }

    private static List<String> updatableColumns() {
        List<Field> columns = Arrays.stream(Report.class.getDeclaredFields())
                .filter(field -> !Modifier.isStatic(field.getModifiers()) && !field.isAnnotationPresent(Id.class))
                .toList();
        assertThat(columns).isNotEmpty();
        return columns.stream()
                .filter(ReportContractTest::isUpdatable)
                .map(Field::getName)
                .toList();
    }

    private static boolean isUpdatable(Field field) {
        Column column = field.getAnnotation(Column.class);
        return column == null || column.updatable();
    }
}
