package livehider.overlay;

import java.util.Locale;

/** Explicit backend selection: an unknown renderer must never fall through to GL calls. */
public enum OverlayBackend {
    OPENGL_SWAP, VULKAN_WINDOW, UNSUPPORTED;

    public static OverlayBackend select(String name) {
        if (name == null) return UNSUPPORTED;
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "opengl" -> OPENGL_SWAP;
            case "vulkan" -> VULKAN_WINDOW;
            default -> UNSUPPORTED;
        };
    }

    public boolean isOverlaySupported() {
        return this == OPENGL_SWAP || this == VULKAN_WINDOW;
    }
}
