package com.safedeal.domain.trust;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class TrustScoreTest {

    @Test
    @DisplayName("표시값은 내부값을 10으로 나눈 소수 1자리다")
    void displayKeepsOneDecimal() {
        assertThat(TrustScore.display(500)).isEqualTo(new BigDecimal("50.0"));
        assertThat(TrustScore.display(1000)).isEqualTo(new BigDecimal("100.0"));
        assertThat(TrustScore.display(0)).isEqualTo(new BigDecimal("0.0"));
        assertThat(TrustScore.display(500).scale()).isEqualTo(1);
    }

    @Test
    @DisplayName("가입 시작값은 표시 50.0이다")
    void initialScore() {
        assertThat(TrustScore.INITIAL).isEqualTo(500);
        assertThat(TrustScore.display(TrustScore.INITIAL)).isEqualTo(new BigDecimal("50.0"));
    }

    @ParameterizedTest(name = "raw={0} 보호해제={1} -> {2}")
    @DisplayName("하한은 보호 상태에 따라 300 또는 0이고, 상한은 항상 1000이다")
    @CsvSource({
            "200,  false, 300",
            "-500, false, 300",
            "299,  false, 300",
            "200,  true,  200",
            "-500, true,  0",
            "1200, false, 1000",
            "1200, true,  1000",
            "500,  false, 500",
    })
    void clampAppliesFloorAndCeiling(int raw, boolean floorReleased, int expected) {
        assertThat(TrustScore.clamp(raw, floorReleased)).isEqualTo(expected);
    }
}
