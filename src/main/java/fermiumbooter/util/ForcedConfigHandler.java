package fermiumbooter.util;

import fermiumbooter.FermiumLoadingPlugin;
import fermiumbooter.FermiumRegistryAPI;
import org.apache.logging.log4j.Level;

import java.util.Arrays;
import java.util.stream.Collectors;

public abstract class ForcedConfigHandler {
	
	private static int removedMixinConfigCount = 0;
	
	public static void handleForcedMixinConfigs() {
		FermiumLoadingPlugin.LOGGER.log(Level.INFO, "FermiumBooter beginning forced mixin config handling.");
		parseForcedMixinConfig();
		FermiumLoadingPlugin.LOGGER.log(Level.INFO, "FermiumBooter finished forced mixin config handling, removed {} mixin configs.", removedMixinConfigCount);
	}
	
	private static void parseForcedMixinConfig() {
		//Read config file
		String[] forcedRemovals = FermiumLoadingPlugin.CONFIG.get("general", "Forced Early Mixin Config Removals", new String[0]).getStringList();
		if(forcedRemovals == null) {
			FermiumLoadingPlugin.LOGGER.log(Level.ERROR, "FermiumBooter failed to read FermiumBooter config");
			return;
		}

		for(String remove : Arrays.stream(forcedRemovals).filter(s -> s.endsWith(".json")).collect(Collectors.toList())) {
			removedMixinConfigCount++;
			FermiumRegistryAPI.removeMixin(remove);
		}
	}
}