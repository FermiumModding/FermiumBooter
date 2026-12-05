package fermiumbooter.util;

import fermiumbooter.compat.MixinBooterCompat;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.launch.GlobalProperties;
import org.spongepowered.asm.mixin.transformer.Config;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Keeps mixin configs from being applied, no matter who adds them
 */
public abstract class MixinConfigBlocker {

	private static final Logger LOGGER = LogManager.getLogger("FermiumMixinConfigBlocker");

	// Configs waiting to be selected by Mixin, the same key Mixins uses
	private static final GlobalProperties.Keys QUEUE = GlobalProperties.Keys.of(GlobalProperties.Keys.CONFIGS + ".queue");

	private static final Set<String> blockedConfigs = new LinkedHashSet<>();
	private static boolean ready = false;
	private static boolean filterInstalled = false;

	public static void blockConfig(String name) {
		if(!blockedConfigs.add(name)) return;
		if(ready) apply(name);
	}

	/**
	 * Applies the blocks gathered so far, Mixin has to be bootstrapped
	 */
	public static void init() {
		if(ready) return;
		ready = true;
		for(String name : blockedConfigs) apply(name);
	}

	private static void apply(String name) {
		if(!MixinBooterCompat.blockConfig(name)) installFilteredQueue();
		if(removeQueued(name)) LOGGER.log(Level.INFO, "Removed already queued mixin config {}.", name);
	}

	/**
	 * Removes a mixin config that was added but not yet selected by Mixin, without blocking it from being added again
	 * @return whether it was queued
	 */
	public static boolean removeQueued(String name) {
		Set<Config> queued = GlobalProperties.get(QUEUE);
		return queued != null && queued.removeIf(config -> name.equals(config.getName()));
	}

	private static void installFilteredQueue() {
		if(filterInstalled) return;
		filterInstalled = true;
		Set<Config> queued = GlobalProperties.get(QUEUE);
		if(queued != null && queued.getClass() != LinkedHashSet.class) {
			LOGGER.log(Level.WARN, "Unknown mixin config queue {}, mixin configs can only be removed if they are already queued.", queued.getClass().getName());
			return;
		}
		FilteredQueue filtered = new FilteredQueue();
		if(queued != null) filtered.addAll(queued);
		GlobalProperties.put(QUEUE, filtered);
	}

	private static class FilteredQueue extends LinkedHashSet<Config> {
		@Override
		public boolean add(Config config) {
			String name = config.getName();
			if(blockedConfigs.contains(name)) {
				LOGGER.log(Level.INFO, "Blocked mixin config {}.", name);
				return false;
			}
			return super.add(config);
		}
	}
}
