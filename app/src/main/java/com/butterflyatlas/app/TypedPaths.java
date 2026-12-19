package com.butterflyatlas.app;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/**
 * The text of a path the user typed, pasted or chose. Spaces around a pasted path are dropped, but a name can end with
 * a space (Google Drive allows it, and folders made on its website often do), so a path that is there as given is kept
 * as it is.
 */
public final class TypedPaths {

    /** {@code raw} as given when it names something on disk, else without the spaces around it. */
    public static String text(String raw) {
        String stripped = raw.strip();
        if (stripped.equals(raw)) {
            return raw;
        }
        try {
            Path exact = Path.of(raw);
            if (exact.isAbsolute() && Files.exists(exact, LinkOption.NOFOLLOW_LINKS)) {
                return raw;
            }
        } catch (InvalidPathException e) {
            // Windows refuses a name ending with a space: the trimmed path is the only one there can be
        }
        return stripped;
    }

    private TypedPaths() {
    }
}
