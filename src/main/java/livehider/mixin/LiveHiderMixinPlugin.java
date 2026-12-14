package livehider.mixin;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/** Gates optional third-party compatibility mixins so StreamShield works with or without optional mods. */
public final class LiveHiderMixinPlugin implements IMixinConfigPlugin {
    @Override public void onLoad(String mixinPackage) {}
    @Override public String getRefMapperConfig() { return null; }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (mixinClassName.endsWith(".CustomHitboxesRoutingMixin")) {
            try {
                Class<?> loader = Class.forName("net.fabricmc.loader.api.FabricLoader");
                Object instance = loader.getMethod("getInstance").invoke(null);
                return Boolean.TRUE.equals(loader.getMethod("isModLoaded", String.class).invoke(instance, "hitboxchanger"));
            } catch (ReflectiveOperationException | LinkageError ignored) {
                return false;
            }
        }
        return true;
    }

    @Override public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
    @Override public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
