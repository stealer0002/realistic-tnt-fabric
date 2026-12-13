package dev.realistictnt.port.client.mixin;

import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/** Applies optional Iris integration mixins only when Iris is loaded. */
public final class IrisMixinPlugin implements IMixinConfigPlugin {
	private static final Set<String> IRIS_MIXINS = Set.of(
		"dev.realistictnt.port.client.mixin.IrisCommonUniformsMixin",
		"dev.realistictnt.port.client.mixin.IrisTransformPatcherMixin"
	);

	@Override
	public void onLoad(String mixinPackage) {}

	@Override
	public String getRefMapperConfig() {
		return null;
	}

	@Override
	public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
		if (IRIS_MIXINS.contains(mixinClassName)) {
			return FabricLoader.getInstance().isModLoaded("iris");
		}
		return true;
	}

	@Override
	public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}

	@Override
	public List<String> getMixins() {
		return null;
	}

	@Override
	public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

	@Override
	public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
