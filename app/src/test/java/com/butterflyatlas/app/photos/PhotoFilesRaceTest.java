package com.butterflyatlas.app.photos;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A photo filed into a species folder while a custom species' rename or delete removes the emptied folders above its
 * own (custom species in their families, review fix): the folders it made going from under it is not a failure; the
 * move makes them again and puts the file in.
 */
class PhotoFilesRaceTest {

    @TempDir
    Path dir;

    @AfterEach
    void reset() {
        PhotoFiles.foldersMade = folder -> { };
    }

    @Test
    void aMoveWhoseNewFoldersAreRemovedMeanwhileMakesThemAgain() throws Exception {
        Path from = Files.writeString(dir.resolve("incoming.part"), "photo");
        Path to = dir.resolve("images/Pieridae/Coliadinae/Euremini/Eurema/Eurema_hecabe_[A1]/Eurema_hecabe_01.jpg");
        AtomicInteger made = new AtomicInteger();
        PhotoFiles.foldersMade = folder -> {
            if (made.incrementAndGet() == 1) { // another species' walk-up takes the empty chain away, once
                SpeciesFiles.removeEmptyWithParents(dir, "images/Pieridae/Coliadinae/Euremini/Eurema/Eurema_hecabe_[A1]/");
            }
        };

        PhotoFiles.move(from, to);

        assertThat(made.get()).as("made again").isEqualTo(2);
        assertThat(to).hasContent("photo");
        assertThat(from).doesNotExist();
    }

    @Test
    void aMissingSourceIsStillAFailureAndNotTriedForever() throws Exception {
        Path to = dir.resolve("images/Eurema/Eurema_hecabe_01.jpg");

        assertThatThrownBy(() -> PhotoFiles.move(dir.resolve("gone.part"), to)).isInstanceOf(NoSuchFileException.class);
    }

    @Test
    void foldersRemovedEveryTimeGiveUpAfterAFewTries() {
        Path from = write(dir.resolve("incoming.part"));
        Path to = dir.resolve("images/Eurema/Eurema_hecabe_01.jpg");
        PhotoFiles.foldersMade = folder -> SpeciesFiles.removeEmptyWithParents(dir, "images/Eurema/");

        assertThatThrownBy(() -> PhotoFiles.move(from, to)).isInstanceOf(NoSuchFileException.class);
        assertThat(from).as("kept where it was").exists();
    }

    private static Path write(Path file) {
        try {
            return Files.writeString(file, "photo");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
