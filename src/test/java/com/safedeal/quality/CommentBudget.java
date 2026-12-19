package com.safedeal.quality;

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.comments.CommentType;
import org.yaml.snakeyaml.events.CommentEvent;
import org.yaml.snakeyaml.events.Event;

import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

final class CommentBudget {

    static final Path BUDGET_FILE = Path.of("src/test/resources/comment-budget.txt");
    private static final Path SOURCE_ROOT = Path.of("src");

    private CommentBudget() {
    }

    public static void main(String[] args) {
        if (args.length != 1) {
            throw new IllegalArgumentException("정리한 경로를 하나 주세요. 예: src/main/java/com/safedeal/domain/chat/");
        }
        Map<String, Integer> actual = scanRepository();
        Map<String, Integer> next = Files.exists(BUDGET_FILE) ? lowered(readBudget(), actual, args[0]) : withoutZero(actual);
        writeBudget(next);
        System.out.printf("%d files, %d comment lines%n",
                next.size(), next.values().stream().mapToInt(Integer::intValue).sum());
    }

    static int countCommentLines(String path, String source) {
        String normalized = source.replace("\r\n", "\n").replace('\r', '\n');
        return path.endsWith(".java") ? countJava(normalized) : countYaml(normalized);
    }

    static List<String> violations(Map<String, Integer> budget, Map<String, Integer> actual) {
        return new TreeMap<>(actual).entrySet().stream()
                .filter(file -> file.getValue() > budget.getOrDefault(file.getKey(), 0))
                .map(file -> "%s: 기준 %d줄, 지금 %d줄".formatted(
                        file.getKey(), budget.getOrDefault(file.getKey(), 0), file.getValue()))
                .toList();
    }

    static Map<String, Integer> lowered(Map<String, Integer> budget, Map<String, Integer> actual, String scope) {
        Path cleaned = Path.of(scope).normalize();
        Map<String, Integer> next = new TreeMap<>();
        budget.forEach((path, allowed) -> next.put(path,
                Path.of(path).startsWith(cleaned) ? Math.min(allowed, actual.getOrDefault(path, 0)) : allowed));
        return withoutZero(next);
    }

    static Map<String, Integer> scanRepository() {
        try (Stream<Path> paths = Files.walk(SOURCE_ROOT)) {
            return paths.filter(Files::isRegularFile)
                    .filter(path -> path.toString().matches(".*\\.(java|ya?ml)"))
                    .collect(Collectors.toMap(CommentBudget::relativeName,
                            path -> countCommentLines(path.toString(), read(path)), (a, b) -> a, TreeMap::new));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static Map<String, Integer> readBudget() {
        return read(BUDGET_FILE).lines()
                .filter(line -> !line.isBlank())
                .map(line -> line.split(" ", 2))
                .collect(Collectors.toMap(parts -> parts[1], parts -> Integer.parseInt(parts[0])));
    }

    private static int countJava(String source) {
        Set<Integer> commentLines = new TreeSet<>();
        int line = 1;
        int start = 0;
        while (start < source.length()) {
            int end = tokenEnd(source, start);
            boolean comment = source.startsWith("//", start) || source.startsWith("/*", start);
            for (int at = start; at < end; at++) {
                if (comment) {
                    commentLines.add(line);
                }
                if (source.charAt(at) == '\n') {
                    line++;
                }
            }
            start = end;
        }
        return commentLines.size();
    }

    private static int tokenEnd(String source, int start) {
        if (source.startsWith("//", start)) {
            int newline = source.indexOf('\n', start);
            return newline < 0 ? source.length() : newline;
        }
        if (source.startsWith("/*", start)) {
            int close = source.indexOf("*/", start + 2);
            return close < 0 ? source.length() : close + 2;
        }
        if (source.startsWith("\"\"\"", start)) {
            return afterUnescaped(source, "\"\"\"", start + 3);
        }
        char first = source.charAt(start);
        if (first == '"' || first == '\'') {
            return afterUnescaped(source, String.valueOf(first), start + 1);
        }
        return start + 1;
    }

    private static int afterUnescaped(String source, String close, int from) {
        int at = from;
        while (at < source.length() && !source.startsWith(close, at)) {
            at += source.charAt(at) == '\\' ? 2 : 1;
        }
        return Math.min(source.length(), at + close.length());
    }

    private static int countYaml(String source) {
        LoaderOptions options = new LoaderOptions();
        options.setProcessComments(true);
        Set<Integer> commentLines = new TreeSet<>();
        for (Event event : new Yaml(options).parse(new StringReader(source))) {
            if (event instanceof CommentEvent comment && comment.getCommentType() != CommentType.BLANK_LINE) {
                commentLines.add(comment.getStartMark().getLine());
            }
        }
        return commentLines.size();
    }

    private static Map<String, Integer> withoutZero(Map<String, Integer> counts) {
        Map<String, Integer> kept = new TreeMap<>(counts);
        kept.values().removeIf(count -> count == 0);
        return kept;
    }

    private static void writeBudget(Map<String, Integer> budget) {
        String body = budget.entrySet().stream()
                .map(file -> file.getValue() + " " + file.getKey() + "\n")
                .collect(Collectors.joining());
        try {
            Files.createDirectories(BUDGET_FILE.getParent());
            Files.writeString(BUDGET_FILE, body);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String relativeName(Path path) {
        return path.toString().replace('\\', '/');
    }

    private static String read(Path path) {
        try {
            return Files.readString(path);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
