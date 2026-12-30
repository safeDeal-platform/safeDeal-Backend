package com.safedeal.quality;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class PackageDirectionTest {

    private static final Path GLOBAL = Path.of("src/main/java/com/safedeal/global");
    private static final Pattern DOMAIN_IMPORT =
            Pattern.compile("\\s*import\\s+(static\\s+)?com\\.safedeal\\.domain\\.");

    @Test
    @DisplayName("공통 코드(global)는 도메인 코드(domain)를 가져다 쓰지 않는다")
    void globalDoesNotImportDomain() throws IOException {
        List<Path> sources;
        try (Stream<Path> paths = Files.walk(GLOBAL)) {
            sources = paths.filter(path -> path.toString().endsWith(".java")).toList();
        }

        assertThat(sources).isNotEmpty();
        assertThat(sources).filteredOn(PackageDirectionTest::importsDomain).as("""
                global은 모든 도메인이 함께 쓰는 코드라, 도메인을 가져다 쓰면 서로 물려 한쪽만 고칠 수 없게 됩니다.
                대신: 도메인 지식이 필요한 부분을 그 도메인 패키지로 옮기고, global에는 필요한 값만 넘기세요.""")
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "import com.safedeal.domain.user.entity.User;",
            "    import com.safedeal.domain.user.entity.User;",
            "import\tcom.safedeal.domain.user.entity.User;",
            "import static com.safedeal.domain.user.entity.UserRole.USER;",
            "\timport  static\tcom.safedeal.domain.user.entity.UserRole.USER;"})
    @DisplayName("import 앞이나 사이의 공백이 달라도 도메인 import를 찾아낸다")
    void findsDomainImportWithAnySpacing(String line) {
        assertThat(DOMAIN_IMPORT.matcher(line).lookingAt()).isTrue();
    }

    private static boolean importsDomain(Path source) {
        try {
            return Files.readString(source).lines().anyMatch(line -> DOMAIN_IMPORT.matcher(line).lookingAt());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
