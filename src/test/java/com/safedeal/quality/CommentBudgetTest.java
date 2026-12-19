package com.safedeal.quality;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class CommentBudgetTest {

    static Stream<Arguments> javaSources() {
        return Stream.of(
                arguments("한 줄 주석", "int a; // 설명\nint b;\n", 1),
                arguments("여러 줄 주석은 줄마다 센다", "/**\n * 설명\n *\n */\nclass A {}\n", 4),
                arguments("한 줄에 주석이 둘이어도 한 줄", "/* a */ int x; // b\n", 1),
                arguments("문자열 속 주소는 주석이 아니다", "String u = \"https://a.b/c\";\n", 0),
                arguments("따옴표를 이스케이프한 문자열", "String s = \"\\\" // 아님\";\n", 0),
                arguments("글자 상수의 따옴표", "char c = '\"'; // 주석\n", 1),
                arguments("텍스트 블록 속 표시는 주석이 아니다", "String s = \"\"\"\n  // 아님\n  /* 아님 */\n  \"\"\";\n", 0),
                arguments("텍스트 블록 속 따옴표 뒤에도 이어진다", "String s = \"\"\"\n  \"a\" // 아님\n  \"\"\"; // 주석\n", 1),
                arguments("윈도우 줄바꿈", "// a\r\n// b\r\nint c;\r\n", 2),
                arguments("주석 없음", "int a = 4 / 2;\n", 0));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("javaSources")
    @DisplayName("자바 파일의 주석 줄을 센다")
    void countsJavaComments(String name, String source, int expected) {
        assertThat(CommentBudget.countCommentLines("A.java", source)).isEqualTo(expected);
    }

    @Test
    @DisplayName("yml은 #으로 시작하는 줄과 값 뒤의 # 주석을 세고, 값 속 #은 세지 않는다")
    void countsYamlComments() {
        String source = "# 설명\na: 1 # 값 뒤\nb: \"x # y\"\nc: a#b\n  # 들여쓴 주석\n";

        assertThat(CommentBudget.countCommentLines("application.yml", source)).isEqualTo(3);
    }

    @Test
    @DisplayName("기준보다 늘어난 파일과 기준표에 없는 새 파일의 주석만 위반이다")
    void reportsOnlyIncreases() {
        Map<String, Integer> budget = Map.of("Same.java", 3, "Less.java", 5, "More.java", 2);
        Map<String, Integer> actual = Map.of("Same.java", 3, "Less.java", 1, "More.java", 4, "New.java", 1, "Clean.java", 0);

        assertThat(CommentBudget.violations(budget, actual))
                .containsExactly("More.java: 기준 2줄, 지금 4줄", "New.java: 기준 0줄, 지금 1줄");
    }

    @Test
    @DisplayName("기준표를 다시 만들면 줄어들기만 하고, 사라진 파일과 0줄 파일은 빠진다")
    void loweringNeverRaisesBudget() {
        Map<String, Integer> budget = Map.of("Less.java", 5, "More.java", 2, "Zero.java", 4, "Gone.java", 9);
        Map<String, Integer> actual = Map.of("Less.java", 1, "More.java", 4, "Zero.java", 0, "New.java", 7);

        assertThat(CommentBudget.lowered(budget, actual, ""))
                .isEqualTo(Map.of("Less.java", 1, "More.java", 2));
    }

    @Test
    @DisplayName("기준표를 낮출 때 지정한 경로 밖의 기준은 파일이 없어도 그대로 남는다")
    void loweringKeepsBudgetOutsideScope() {
        Map<String, Integer> budget = Map.of("src/chat/Room.java", 5, "src/auth/WaitingForOpenPr.java", 9, "src/auth/Login.java", 4);
        Map<String, Integer> actual = Map.of("src/chat/Room.java", 1, "src/auth/Login.java", 2);

        assertThat(CommentBudget.lowered(budget, actual, "src/chat/"))
                .isEqualTo(Map.of("src/chat/Room.java", 1, "src/auth/WaitingForOpenPr.java", 9, "src/auth/Login.java", 4));
    }

    @Test
    @DisplayName("저장소의 주석 줄은 기준표보다 늘어나지 않는다")
    void repositoryStaysWithinBudget() {
        Map<String, Integer> actual = CommentBudget.scanRepository();

        assertThat(actual).containsKey("src/test/java/com/safedeal/quality/CommentBudgetTest.java");
        List<String> violations = CommentBudget.violations(CommentBudget.readBudget(), actual);
        assertThat(violations).as("""
                주석이 늘었습니다. 주석은 낡아서 다음 개발자와 AI를 속이므로 새로 쓰지 않습니다.
                대신: 의도는 클래스·메서드·변수 이름과 @DisplayName으로, 지켜야 할 규칙은 테스트로 남기세요.
                외부 제약의 출처처럼 꼭 필요한 주석이면 %s의 숫자를 같은 PR에서 올려 리뷰를 받으세요.
                파일을 옮겼다면 기준표의 경로도 함께 바꾸세요.""", CommentBudget.BUDGET_FILE).isEmpty();
    }
}
