package livehider.mixin.components;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import livehider.LiveHider;
import livehider.component.AllDefaultOverlayComponents;
import livehider.overlay.OverlayRenderer;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.SubmitNodeCollector;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Routes Custom Hitboxes (HitboxChanger) submissions into StreamShield's private HitboxOverlay
 * whenever hitbox hiding is enabled, since HitboxChanger disables vanilla EntityHitboxDebugRenderer.
 */
@Pseudo
@Mixin(targets = "walksy.customhitboxes.render.vertex.HitboxRenderer", remap = false)
public abstract class CustomHitboxesRoutingMixin {
    @WrapOperation(method = "*", at = @At(value = "INVOKE",
            target = "Lnet/fabricmc/fabric/api/client/rendering/v1/world/WorldRenderContext;commandQueue()Lnet/minecraft/class_11659;"),
            require = 0)
    private SubmitNodeCollector liveHider$routeCustomHitboxesQueue(WorldRenderContext context,
                                                                   Operation<SubmitNodeCollector> original) {
        OverlayRenderer renderer = LiveHider.getRenderer();
        if (renderer != null && AllDefaultOverlayComponents.hitboxes.isOverlayEnabled()) {
            return renderer.getHitboxOverlay().customCollector();
        }
        return original.call(context);
    }

    @WrapOperation(method = "*", at = @At(value = "INVOKE",
            target = "Lnet/fabricmc/fabric/api/client/rendering/v1/world/WorldRenderContext;consumers()Lnet/minecraft/class_4597;"),
            require = 0)
    private MultiBufferSource liveHider$routeCustomHitboxesBuffers(WorldRenderContext context,
                                                                   Operation<MultiBufferSource> original) {
        OverlayRenderer renderer = LiveHider.getRenderer();
        if (renderer != null && AllDefaultOverlayComponents.hitboxes.isOverlayEnabled()) {
            return renderer.getHitboxOverlay().customBuffers();
        }
        return original.call(context);
    }
}
