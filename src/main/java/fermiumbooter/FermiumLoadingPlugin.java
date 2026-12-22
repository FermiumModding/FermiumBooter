package fermiumbooter;

import java.io.File;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import com.llamalad7.mixinextras.MixinExtrasBootstrap;
import fermiumbooter.util.ClasspathModHandler;
import fermiumbooter.util.CustomLogger;
import fermiumbooter.util.FermiumJarScanner;
import fermiumbooter.util.ForcedConfigHandler;
import fermiumbooter.compat.MixinBooterCompat;
import fermiumbooter.util.MixinConfigBlocker;
import fermiumbooter.util.MixinSetup;
import net.minecraftforge.common.config.Configuration;
import net.minecraftforge.fml.relauncher.IFMLLoadingPlugin;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.launch.MixinBootstrap;
import org.spongepowered.asm.mixin.Mixins;

@IFMLLoadingPlugin.Name("FermiumBooter")
@IFMLLoadingPlugin.MCVersion("1.12.2")
@IFMLLoadingPlugin.SortingIndex(990)
public class FermiumLoadingPlugin implements IFMLLoadingPlugin {

	public static final Logger LOGGER = LogManager.getLogger("FermiumBooter");
	public static Configuration CONFIG;
	//false while waiting for other mods to load Mixins
	private static final boolean MIXIN_READY;
	private static boolean mixinInitialized = false;
	
	static {
		//Before anything loads FermiumBooter's API classes or Mixin
		MixinBooterCompat.preferOwnClasses();
		MIXIN_READY = MixinSetup.prepareClassLoader();

		//Handle forced mixins reasonably early to catch crashes
		CONFIG = new Configuration(new File("config", "fermiumbooter.cfg"));
		ForcedConfigHandler.handleForcedMixinConfigs();
	}

	public FermiumLoadingPlugin() {
		if(MIXIN_READY) initMixin();
	}

	private static void initMixin() {
		if(mixinInitialized) return;
		mixinInitialized = true;
		MixinSetup.ensureMixin();
		MixinBootstrap.init();
		MixinExtrasBootstrap.init();
		MixinConfigBlocker.init();
		Mixins.addConfiguration("mixins.fermiumbooter.init.json");
	}

	@Override
	public String[] getASMTransformerClass()
	{
		return new String[0];
	}
	
	@Override
	public String getModContainerClass()
	{
		return null;
	}
	
	@Override
	public String getSetupClass()
	{
		return null;
	}

	/**
	 * Handle actually parsing and adding the early configurations here, as it gets called after all other plugins are initialized
	 */
	@Override
	public void injectData(Map<String, Object> data) {
		initMixin();
		MixinBooterCompat.removeModContainer();

		//Runs after every coremod is constructed but before mod discovery. Still needed even though handleCaching also runs it:
		//caching can happen before Mixin puts ForceLoadAsMod jars on the reparseable list, and handleCaching won't run again
		ClasspathModHandler.fixIndevForceLoadAsModDependencies();

		//Handle caching now if it hasn't already
		FermiumJarScanner.handleCaching();
		//Clear larger cached jar scanner fields cause why not
		FermiumJarScanner.clearCaches();
		
		Set<String> addedEarly = new HashSet<>();
		for(Map.Entry<String, List<Supplier<Boolean>>> entry : FermiumRegistryAPI.getEarlyMixins().entrySet()) {
			//Check for removals
			if(FermiumRegistryAPI.getRejectMixins().contains(entry.getKey())) {
				LOGGER.log(Level.INFO, "FermiumBooter received removal of \"{}\" for early mixin application, rejecting.", entry.getKey());
				continue;
			}
			//Check for enabled
			boolean enabled = false;
			for(Supplier<Boolean> supplier : entry.getValue()) {
				Boolean supplied = supplier.get();
				if(supplied == null) {
					LOGGER.log(Level.WARN, "FermiumBooter received null value from early application supplier for \"{}\".", entry.getKey());
				}
				else enabled |= supplied;
			}
			//Add configuration
			if(enabled) {
				CustomLogger.info(LOGGER, "FermiumBooter adding \"{}\" for early mixin application.", entry.getKey());
				Mixins.addConfiguration(entry.getKey());
				addedEarly.add(entry.getKey());
			}
		}

		MixinBooterCompat.removeToggledOffConfigs(addedEarly);
	}
	
	@Override
	public String getAccessTransformerClass() {
		return null;
	}
}