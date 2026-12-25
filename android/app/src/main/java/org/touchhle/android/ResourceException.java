package org.touchhle.android;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Typed resource failure so the launcher can offer a concrete recovery path. */
final class ResourceException extends IOException {
    enum Kind { GAME_MISSING, GAME_CORRUPT, TEXTURES_MISSING, TEXTURES_CORRUPT, INVALID_SOURCE, SPACE, CANCELLED }

    final Kind kind;
    final List<String> affected;

    ResourceException(Kind kind, String message) {
        this(kind, message, Collections.<String>emptyList(), null);
    }

    ResourceException(Kind kind, String message, Throwable cause) {
        this(kind, message, Collections.<String>emptyList(), cause);
    }

    ResourceException(Kind kind, String message, List<String> affected) {
        this(kind, message, affected, null);
    }

    ResourceException(Kind kind, String message, List<String> affected, Throwable cause) {
        super(message, cause);
        this.kind = kind;
        this.affected = Collections.unmodifiableList(new ArrayList<>(affected));
    }

    boolean isTextureFailure() {
        return kind == Kind.TEXTURES_MISSING || kind == Kind.TEXTURES_CORRUPT;
    }
}
