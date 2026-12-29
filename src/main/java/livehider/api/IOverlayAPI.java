package livehider.api;

import livehider.LiveHider;
import livehider.LiveHiderConfig;
import livehider.component.IOverlayComponent;
import livehider.overlay.DummyGuiGraphics;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Public API for the overlay layer (so other mods can redirect their own components,
 * query active overlay state, or register lightweight direct-draw vector callbacks).
 * Ported from obs-overlay (MIT, author zziger) and extended for StreamShield 26.4+.
 */
public interface IOverlayAPI {
    default GuiGraphicsExtractor getGuiGraphics(IOverlayComponent component, GuiGraphicsExtractor original) {
        LiveHiderConfig config = LiveHiderConfig.get();
        return config != null && config.hideHudWhenOverlayUnavailable && component.isOverlayEnabled()
            ? DummyGuiGraphics.INSTANCE : original;
    }

    default GuiGraphicsExtractor getOverlayGuiGraphics() {
        return DummyGuiGraphics.INSTANCE;
    }

    /**
     * Low-overhead query indicating whether any StreamShield privacy overlay component, screen
     * redirect, configuration shield, or direct-draw overlay is currently enabled.
     */
    default boolean hasAnyActiveOverlay() {
        return LiveHider.hasAnyActiveOverlay();
    }

    /**
     * Registers a lightweight CPU/vector painter that renders directly onto a capture-excluded
     * Windows layered window (up to 240 Hz), bypassing Vulkan GPU readback latency.
     */
    default void registerDirectOverlay(String id, DirectOverlayPainter painter) {
        LiveHider.registerDirectOverlay(id, painter);
    }

    /** Removes a previously registered direct-draw overlay painter. */
    default void unregisterDirectOverlay(String id) {
        LiveHider.unregisterDirectOverlay(id);
    }
}
