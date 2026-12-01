package art.arcane.optics.gravity;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * Registers this copy with the shared runtime when its mixin config loads, and applies the gravity hooks only in the
 * elected owner. The first {@link #shouldApplyMixin} seals the election.
 */
public final class GravityMixinPlugin implements IMixinConfigPlugin {
    private static final String SUFFIX = ".optics.gravity.mixin";

    @Override
    public void onLoad(String mixinPackage) {
        GravityElection.register(mixinPackage.endsWith(SUFFIX) ? mixinPackage.substring(0, mixinPackage.length() - SUFFIX.length()) : mixinPackage);
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return GravityElection.owns();
    }

    @Override
    public void acceptTargets(Set<String> ownTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }
}
