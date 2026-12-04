package fermiumbooter;

import fermiumbooter.util.MixinConditionHandler;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * Mixin config plugin applying mixin classes depending on their @MixinConfig.ConfigToggle and @MixinConfig.CompatHandling annotations
 * Use it by adding "plugin": "fermiumbooter.FermiumMixinPlugin" to your mixin json
 * Mods with their own plugin can extend this class or call shouldApply from their own shouldApplyMixin instead
 */
public class FermiumMixinPlugin implements IMixinConfigPlugin {

	/**
	 * Checks the @MixinConfig.ConfigToggle and @MixinConfig.CompatHandling annotations of the given mixin class, the result is cached per mixin class
	 */
	public static boolean shouldApply(String mixinClassName) {
		return MixinConditionHandler.shouldApply(mixinClassName);
	}

	@Override
	public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
		return shouldApply(mixinClassName);
	}

	@Override
	public void onLoad(String mixinPackage) {
	}

	@Override
	public String getRefMapperConfig() {
		return null;
	}

	@Override
	public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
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
