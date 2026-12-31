package mpo.dayon;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guards the sources shared with the Android port of the assistant (see src/main/shared-sources.txt):
 * they must compile on Android, i.e. neither use JDK APIs missing there nor desktop-only sources.
 */
class SharedSourcesTest {

    private static final Path SOURCES = Paths.get("src", "main", "java");
    private static final Path DEFINITION = Paths.get("src", "main", "shared-sources.txt");

    // JDK APIs and libraries not available on Android
    private static final List<Pattern> FORBIDDEN_APIS = List.of(
            Pattern.compile("\\bjava\\.awt\\b"),
            Pattern.compile("\\bjavax\\.swing\\b"),
            Pattern.compile("\\bjavax\\.imageio\\b"),
            Pattern.compile("\\bjava\\.net\\.http\\b"),
            Pattern.compile("\\bjava\\.util\\.prefs\\b"),
            Pattern.compile("\\bjava\\.lang\\.management\\b"),
            Pattern.compile("\\bObjectInputFilter\\b"),
            Pattern.compile("\\bProcessHandle\\b"),
            Pattern.compile("\\borg\\.tukaani\\b"));

    private static final Pattern IMPORT = Pattern.compile("^\\s*import\\s+(static\\s+)?([\\w.]+?)(\\.\\*)?\\s*;", Pattern.MULTILINE);
    private static final Pattern QUALIFIED_REFERENCE = Pattern.compile("\\bmpo\\.dayon(?:\\.\\w+)+");

    private static final List<Pattern> includes = new ArrayList<>();
    private static final List<Pattern> excludes = new ArrayList<>();
    private static final List<Pattern> replaces = new ArrayList<>();
    private static final List<String> excludePatterns = new ArrayList<>();
    // relative path -> fully qualified class name
    private static final Map<String, String> allSources = new TreeMap<>();

    @BeforeAll
    static void readDefinition() throws IOException {
        for (String line : Files.readAllLines(DEFINITION, UTF_8)) {
            final String entry = line.trim();
            if (entry.isEmpty() || entry.startsWith("#")) {
                continue;
            }
            final String[] parts = entry.split("\\s+", 2);
            final Pattern pattern = globToRegex(parts[1]);
            switch (parts[0]) {
                case "include":
                    includes.add(pattern);
                    break;
                case "exclude":
                    excludes.add(pattern);
                    excludePatterns.add(parts[1]);
                    break;
                case "replace":
                    replaces.add(pattern);
                    excludePatterns.add(parts[1]);
                    break;
                default:
                    throw new IllegalStateException("Unknown directive: " + line);
            }
        }
        try (Stream<Path> walk = Files.walk(SOURCES)) {
            walk.filter(path -> path.toString().endsWith(".java") && !path.endsWith("module-info.java")).forEach(path -> {
                final String relative = SOURCES.relativize(path).toString().replace('\\', '/');
                allSources.put(relative, relative.substring(0, relative.length() - ".java".length()).replace('/', '.'));
            });
        }
    }

    @Test
    void theCoreOfTheAssistantIsShared() {
        final Set<String> shared = sharedSources();
        for (String core : List.of(
                "mpo/dayon/assistant/network/NetworkAssistantEngine.java",
                "mpo/dayon/assistant/decompressor/DeCompressorEngine.java",
                "mpo/dayon/assistant/control/ControlEngine.java",
                "mpo/dayon/common/network/NetworkEngine.java",
                "mpo/dayon/common/squeeze/Compressor.java")) {
            assertTrue(shared.contains(core), core + " is not shared");
        }
    }

    @Test
    void everyExcludePatternMatchesASource() {
        for (String pattern : excludePatterns) {
            final Pattern regex = globToRegex(pattern);
            assertTrue(allSources.keySet().stream().anyMatch(path -> regex.matcher(path).matches()), "Stale pattern: " + pattern);
        }
    }

    @Test
    void sharedSourcesDoNotUseApisMissingOnAndroid() throws IOException {
        final List<String> violations = new ArrayList<>();
        for (String path : sharedSources()) {
            final String code = stripCommentsAndLiterals(read(path));
            for (Pattern api : FORBIDDEN_APIS) {
                final Matcher matcher = api.matcher(code);
                if (matcher.find()) {
                    violations.add(path + " uses " + matcher.group());
                }
            }
        }
        assertEquals(List.of(), violations);
    }

    @Test
    void sharedSourcesDoNotDependOnDesktopOnlySources() throws IOException {
        final Set<String> shared = sharedSources();
        final Set<String> desktopOnly = allSources.entrySet().stream()
                .filter(entry -> !shared.contains(entry.getKey()) && !matchesAny(replaces, entry.getKey()))
                .map(Map.Entry::getValue)
                .collect(Collectors.toCollection(TreeSet::new));

        final List<String> violations = new ArrayList<>();
        for (String path : shared) {
            final String code = stripCommentsAndLiterals(read(path));
            final Set<String> visiblePackages = new TreeSet<>();
            visiblePackages.add(packageOf(allSources.get(path)));

            final Matcher imports = IMPORT.matcher(code);
            while (imports.find()) {
                final boolean isStatic = imports.group(1) != null;
                final boolean isWildcard = imports.group(3) != null;
                final String name = imports.group(2);
                if (isWildcard && !isStatic) {
                    visiblePackages.add(name);
                } else {
                    final String type = isStatic && !isWildcard ? packageOf(name) : name;
                    if (startsWithDesktopOnlyType(type, desktopOnly)) {
                        violations.add(path + " imports " + type);
                    }
                }
            }
            final Matcher references = QUALIFIED_REFERENCE.matcher(IMPORT.matcher(code).replaceAll(""));
            while (references.find()) {
                if (startsWithDesktopOnlyType(references.group(), desktopOnly)) {
                    violations.add(path + " references " + references.group());
                }
            }
            for (String type : desktopOnly) {
                if (visiblePackages.contains(packageOf(type))
                        && Pattern.compile("\\b" + simpleNameOf(type) + "\\b").matcher(code).find()) {
                    violations.add(path + " uses " + type);
                }
            }
        }
        assertEquals(List.of(), violations);
    }

    private static Set<String> sharedSources() {
        return allSources.keySet().stream()
                .filter(path -> matchesAny(includes, path) && !matchesAny(excludes, path) && !matchesAny(replaces, path))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private static boolean matchesAny(List<Pattern> patterns, String path) {
        return patterns.stream().anyMatch(pattern -> pattern.matcher(path).matches());
    }

    private static boolean startsWithDesktopOnlyType(String reference, Set<String> desktopOnly) {
        String candidate = reference;
        while (candidate.contains(".")) {
            if (desktopOnly.contains(candidate)) {
                return true;
            }
            candidate = packageOf(candidate);
        }
        return false;
    }

    private static String packageOf(String name) {
        return name.substring(0, name.lastIndexOf('.'));
    }

    private static String simpleNameOf(String type) {
        return type.substring(type.lastIndexOf('.') + 1);
    }

    private static String read(String path) throws IOException {
        return Files.readString(SOURCES.resolve(path), UTF_8);
    }

    // ** any directories, * any characters within a name
    static Pattern globToRegex(String glob) {
        final StringBuilder regex = new StringBuilder();
        for (int i = 0; i < glob.length(); i++) {
            final char c = glob.charAt(i);
            if (glob.startsWith("**/", i)) {
                regex.append("(?:.*/)?");
                i += 2;
            } else if (glob.startsWith("**", i)) {
                regex.append(".*");
                i++;
            } else if (c == '*') {
                regex.append("[^/]*");
            } else {
                regex.append(Pattern.quote(String.valueOf(c)));
            }
        }
        return Pattern.compile(regex.toString());
    }

    // keeps the line structure, so that only code is checked
    static String stripCommentsAndLiterals(String source) {
        final StringBuilder code = new StringBuilder(source.length());
        int i = 0;
        while (i < source.length()) {
            final char c = source.charAt(i);
            if (source.startsWith("//", i)) {
                while (i < source.length() && source.charAt(i) != '\n') {
                    i++;
                }
            } else if (source.startsWith("/*", i)) {
                final int end = source.indexOf("*/", i + 2);
                final int stop = end < 0 ? source.length() : end + 2;
                source.substring(i, stop).chars().filter(ch -> ch == '\n').forEach(ch -> code.append('\n'));
                i = stop;
            } else if (c == '"' || c == '\'') {
                i++;
                while (i < source.length() && source.charAt(i) != c) {
                    i += source.charAt(i) == '\\' ? 2 : 1;
                }
                i++;
                code.append(c).append(c);
            } else {
                code.append(c);
                i++;
            }
        }
        return code.toString();
    }

    @Test
    void strippingKeepsCodeOnly() {
        assertEquals("int a = 1; \n\n\nString b = \"\"; char c = '';\n",
                stripCommentsAndLiterals("int a = 1; // java.awt\n/* javax.swing\n */\nString b = \"java.awt \\\" x\"; char c = '\\'';\n"));
    }

    @Test
    void globsMatchLikeAntPatterns() {
        assertTrue(globToRegex("mpo/dayon/common/**").matcher("mpo/dayon/common/a/B.java").matches());
        assertTrue(globToRegex("mpo/**/B.java").matcher("mpo/B.java").matches());
        assertTrue(globToRegex("mpo/dayon/*.java").matcher("mpo/dayon/B.java").matches());
        assertTrue(!globToRegex("mpo/dayon/*.java").matcher("mpo/dayon/a/B.java").matches());
    }
}
