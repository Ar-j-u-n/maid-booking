package com.example.maidbooking;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Keeps the layers honest by reading the imports of the main sources. */
class ArchitectureTest {

    private static final Path ROOT = Path.of("src/main/java/com/example/maidbooking");

    private static List<String> importsViolating(String layer, List<String> forbidden) throws IOException {
        try (Stream<Path> files = Files.walk(ROOT.resolve(layer))) {
            return files.filter(path -> path.toString().endsWith(".java"))
                    .flatMap(path -> {
                        try {
                            return Files.readAllLines(path).stream()
                                    .filter(line -> line.startsWith("import "))
                                    .filter(line -> forbidden.stream().anyMatch(line::contains))
                                    .map(line -> path.getFileName() + ": " + line);
                        } catch (IOException e) {
                            throw new UncheckedIOException(e);
                        }
                    })
                    .toList();
        }
    }

    @Test
    void domainKnowsNothingOfSpringHttpPersistenceOrOuterLayers() throws IOException {
        assertThat(importsViolating("domain", List.of("org.springframework", "jakarta.", "com.fasterxml",
                "com.example.maidbooking.api", "com.example.maidbooking.application",
                "com.example.maidbooking.infrastructure"))).isEmpty();
    }

    @Test
    void applicationDependsOnlyOnTheDomainAndItsOwnPorts() throws IOException {
        assertThat(importsViolating("application", List.of("org.springframework", "jakarta.",
                "com.example.maidbooking.api", "com.example.maidbooking.infrastructure"))).isEmpty();
    }
}
