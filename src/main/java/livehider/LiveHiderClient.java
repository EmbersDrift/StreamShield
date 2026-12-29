package livehider;

import livehider.client.LiveHiderConfigWatcher;
import livehider.client.LiveHiderKeybinds;
import livehider.skin.RandomSkinManager;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;

public class LiveHiderClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        LiveHider.LOGGER.info("Live Hider initializing");
        LiveHider.init();
        LiveHiderKeybinds.register();
        LiveHiderConfigWatcher.start();
        RandomSkinManager.start();
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> LiveHider.closeRender());
    }
}
