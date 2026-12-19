package com.butterflyatlas.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

class TypedPathsTest {

    @TempDir
    Path dir;

    @Test
    void aFolderWhoseNameEndsWithASpaceKeepsItsSpace() throws IOException {
        assumeThat(System.getProperty("os.name")).as("Windows has no names ending in a space").doesNotStartWith("Windows");
        Path spaced = Files.createDirectories(dir.resolve("Butterflies "));

        assertThat(TypedPaths.text(spaced.toString())).isEqualTo(spaced.toString());
        assertThat(TypedPaths.text(spaced.resolve("Inner") + " ")).as("a path that isn't there is trimmed")
                .isEqualTo(spaced.resolve("Inner").toString());
    }

    @Test
    void spacesAroundAPathThatIsNotThereAreDropped() throws IOException {
        Path plain = Files.createDirectories(dir.resolve("Butterflies"));

        assertThat(TypedPaths.text("  " + plain + "  ")).isEqualTo(plain.toString());
        assertThat(TypedPaths.text(plain + " ")).isEqualTo(plain.toString());
        assertThat(TypedPaths.text(" ~/Pictures ")).isEqualTo("~/Pictures");
        assertThat(TypedPaths.text(plain.toString())).isEqualTo(plain.toString());
    }
}
