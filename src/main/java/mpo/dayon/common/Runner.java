package mpo.dayon.common;

import mpo.dayon.assistant.AssistantRunner;
import mpo.dayon.assisted.AssistedRunner;
import mpo.dayon.common.error.FatalErrorHandler;
import mpo.dayon.common.log.Log;
import mpo.dayon.common.utils.Language;

import javax.swing.*;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static java.lang.String.format;
import static java.nio.file.attribute.PosixFilePermission.*;
import static mpo.dayon.common.utils.SystemUtilities.*;

public interface Runner {

    AtomicReference<CompletableFuture<Void>> KEYSTORE_PREPARATION =
            new AtomicReference<>(CompletableFuture.completedFuture(null));

    static void main(String[] args) {
        Runner.setDebug(args);
        final File appHomeDir = Runner.getOrCreateAppHomeDir();
        Map<String, String> programArgs = Runner.extractProgramArgs(args);
        String language = Runner.overrideLocale(programArgs.get("lang"));
        Runner.prepareKeystoreAsync(appHomeDir);
        SwingUtilities.invokeLater(() -> {
            Runner.logAppInfo(hasAssistant(args) ? "dayon_assistant" : "dayon_assisted");
            try {
                if (hasAssistant(args)) {
                    AssistantRunner.launchAssistant(language);
                } else {
                    AssistedRunner.launchAssisted(programArgs.get("ah"), programArgs.get("ap"));
                }
            } catch (Exception ex) {
                FatalErrorHandler.bye(hasAssistant(args) ? "The assistant is dead!" : "The assisted is dead!", ex);
            }
        });
    }

    static void logAppInfo(String appName) {
        System.setProperty("dayon.application.name", appName);
        Log.info("============================================================================================");
        getSystemProperties().forEach(Log::info);
        Log.info("============================================================================================");
    }

    static Map<String, String> extractProgramArgs(String[] args) {
        return Arrays.stream(args)
                .map(arg -> arg
                .replace(",", "")
                .replace("-", "")
                .trim()
                .split("="))
                .filter(pair -> pair.length == 2)
                .collect(Collectors.toMap(pair -> pair[0], pair -> pair[1], (a, b) -> b));
    }

    static String overrideLocale(String arg) {
        if (arg != null && Arrays.stream(Language.values()).map(Language::getShortName).anyMatch(e -> e.equalsIgnoreCase(arg))) {
            Locale.setDefault(Locale.forLanguageTag(arg));
            return arg;
        }
        return null;
    }

    static void setDebug(String[] args) {
        if (Arrays.stream(args).anyMatch(a -> a.replace("-", "").equalsIgnoreCase("debug"))) {
            System.setProperty("dayon.debug", "true");
        }
    }

    static boolean hasAssistant(String[] args) {
        return Arrays.stream(args).anyMatch(a -> a.equalsIgnoreCase("assistant"));
    }

    static File getOrCreateAppHomeDir() {
        final String homeDir = System.getProperty("user.home");
        if (homeDir == null) {
            Log.warn("Home directory [user.home] is null!");
            return null;
        }
        File appHomeDir = new File(isSnapped() ? homeDir + System.getProperty(JAVA_CLASS_PATH).substring(0, System.getProperty(JAVA_CLASS_PATH).indexOf("/jar/dayon.jar")) : homeDir, ".dayon");
        if (!appHomeDir.exists()) {
            try {
                Files.createDirectories(appHomeDir.toPath());
                Files.setPosixFilePermissions(appHomeDir.toPath(), Set.of(OWNER_READ, OWNER_WRITE, OWNER_EXECUTE));
            } catch (UnsupportedOperationException ex) {
                // ignore, not a posix file system
            } catch (IOException e) {
                Log.warn(format("Could not create the application directory [%s]!", appHomeDir.getAbsolutePath()));
                return new File(homeDir);
            }
        }
        System.setProperty("dayon.home", appHomeDir.getAbsolutePath());
        return appHomeDir;
    }

    static void prepareKeystoreAsync(File appHomeDir) {
        KEYSTORE_PREPARATION.set(CompletableFuture.runAsync(() -> prepareKeystore(appHomeDir)));
    }

    static void awaitKeystorePrepared() {
        KEYSTORE_PREPARATION.get().join();
    }

    static void prepareKeystore(File appHomeDir) {
        if (appHomeDir == null) {
            Log.error("Skipping keystore creation, application directory is missing!");
            return;
        }
        Path keystore = Paths.get(format("%s%skeystore.jks", appHomeDir.getAbsolutePath(), File.separator));
        if (!Files.exists(keystore)) {
            Log.info(format("Creating new keystore [%s]", keystore));
            String keytool = Paths.get(format("%s%sbin%skeytool", System.getProperty("java.home"), File.separator, File.separator)).toString();
            Path tmpKeystore = keystore.resolveSibling("keystore.jks.tmp");
            ProcessBuilder builder = new ProcessBuilder(keytool, "-genkeypair", "-dname", "cn=Dayon!, ou=Dayon!, o=Dayon!, c=Dayon!, l=Dayon!", "-keyalg", "RSA", "-keysize", "4096", "-alias", "genkey",  "-validity", "3210", "-keystore", tmpKeystore.toString(), "-storepass", "spasspass");
            try {
                Files.deleteIfExists(tmpKeystore);
                int exitCode = builder.directory(appHomeDir).start().waitFor();
                if (exitCode != 0) {
                    Log.error(format("Failed to create keystore [%s], keytool exited with code [%d]", keystore, exitCode));
                    Files.deleteIfExists(tmpKeystore);
                    return;
                }
                Files.move(tmpKeystore, keystore, StandardCopyOption.ATOMIC_MOVE);
                Files.setPosixFilePermissions(keystore, Set.of(OWNER_READ));
            } catch (IOException e) {
                Log.error(format("Failed to create keystore [%s]", keystore), e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                Log.error(format("Interrupted while creating keystore [%s]", keystore), e);
            } catch (UnsupportedOperationException ex) {
                // ignore, not a posix file system
            }
        }
    }

    static Map<String, String> readPresetFile(String presetFile) {
        final List<String> paths = Arrays.asList(System.getProperty("dayon.home"), System.getProperty("user.home"), getJarDir());
        return paths.stream().map(path -> new File(path, presetFile)).filter(Runner::isReadableFile).map(Runner::parsePresetFileContent).filter(content -> !content.isEmpty()).findFirst().orElse(Collections.emptyMap());
    }

    static boolean isReadableFile(File presetFile) {
        return presetFile.isFile() && presetFile.canRead();
    }

    static Map<String, String> parsePresetFileContent(File presetFile) {
        try (Stream<String> lines = Files.lines(presetFile.toPath())) {
            final Map<String, String> content = lines.filter(line -> !line.startsWith("#"))
                    .map(line -> line.split(":"))
                    .filter(s -> s.length > 1)
                    .collect(Collectors.toMap(s -> s[0].trim(), Runner::parseValue));
            if (hasConnectionSettings(content)) {
                Log.info(format("Using connection settings from [%s]", presetFile.getPath()));
                return content;
            }
        } catch (IOException e) {
            Log.warn(e.getMessage());
        }
        return Collections.emptyMap();
    }

    static boolean hasConnectionSettings(Map<String, String> content) {
        return (content.containsKey("host") && content.containsKey("port"))
                || content.containsKey("tokenServerUrl")
                || content.containsKey("backupTokenServerUrls");
    }

    static String parseValue(String[] s) {
        return String.join(":", Arrays.stream(s)
                .skip(1)
                .map(str -> str.trim().replaceAll("(^\\[)|(\\]$|[\"' ])", ""))
                .toArray(String[]::new));
    }

    static String getCustomTokenServerUrls(Map<String, String> config) {
        String tokenServerUrls = config.get("tokenServerUrl");
        String backupTokenServerUrls = config.get("backupTokenServerUrls");
        Set<String> urls = new LinkedHashSet<>();
        Stream.of(tokenServerUrls, backupTokenServerUrls)
                .filter(Objects::nonNull)
                .flatMap(value -> Arrays.stream(value.split(",")))
                .map(String::trim)
                .filter(url -> !url.isEmpty())
                .forEach(urls::add);
        return urls.isEmpty() ? null : String.join(",", urls);
    }

    static boolean isAutoConnect(Map<String, String> config) {
        return !config.containsKey("autoConnect") || !config.get("autoConnect").equalsIgnoreCase("false");
    }
}
