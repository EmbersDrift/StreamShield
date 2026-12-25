package livehider.overlay;

import java.util.Locale;

/** Explicit backend selection: only native OpenGL swap compositing is supported in this build. */
public enum OverlayBackend {
    OPENGL_SWAP, VULKAN_UNSUPPORTED, UNSUPPORTED;

    public static OverlayBackend select(String name) {
        if (name == null) return UNSUPPORTED;
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "opengl" -> OPENGL_SWAP;
            case "vulkan" -> VULKAN_UNSUPPORTED;
            default -> UNSUPPORTED;
        };
    }

    public boolean isOverlaySupported() {
        return this == OPENGL_SWAP;
    }
}
