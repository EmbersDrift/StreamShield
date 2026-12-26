package livehider.smoke;

import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** NeoForge entrypoint for the isolated overlay smoke fixture. */
@Mod(value = "streamshield_overlay_smoke", dist = Dist.CLIENT)
public final class OverlaySmokeNeoForge {
    public OverlaySmokeNeoForge() {
        OverlaySmoke.activate();
    }

    @EventBusSubscriber(value = Dist.CLIENT)
    public static final class Events {
        @SubscribeEvent
        public static void onClientTick(ClientTickEvent.Post event) {
            OverlaySmoke.onClientTick(Minecraft.getInstance());
        }
    }
}
