package livehider.smoke;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

/** Fabric entrypoint for the isolated overlay smoke fixture. */
public final class OverlaySmokeFabric implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        if (!OverlaySmoke.activate()) return;
        ClientTickEvents.END_CLIENT_TICK.register(OverlaySmoke::onClientTick);
    }
}
