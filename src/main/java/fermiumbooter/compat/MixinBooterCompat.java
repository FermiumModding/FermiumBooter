package fermiumbooter.compat;

import fermiumbooter.util.ClasspathModHandler;
import fermiumbooter.util.FermiumJarScanner;
import fermiumbooter.util.MixinConfigBlocker;
import fermiumbooter.util.MixinSetup;
import net.minecraft.launchwrapper.Launch;
import net.minecraftforge.fml.relauncher.FMLInjectionData;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.launch.GlobalProperties;
import org.spongepowered.asm.mixin.transformer.Config;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import java.util.stream.Stream;

/**
 * MixinBooter 12+ and Cleanroom ship their own copy of part of FermiumBooter's API, along with a fermiumbooter mod container
 * Since that crashes some mods depending on FermiumBooter, we have to stop that
 */
public abstract class MixinBooterCompat {

	private static final Logger LOGGER = LogManager.getLogger("FermiumMixinBooterCompat");

	private static final String FB_MOD = "zone/rong/mixinbooter/fb/FBMod.class";
	private static final String FB_MOD_CONTAINER = "zone.rong.mixinbooter.fb.FBModContainer";
	// Set of config names MixinBooter 10 and 11 skip when creating configs
	private static final String DISABLED_CONFIGS = "mixin.cleanroom.disablemixinconfigs";
	private static final String MIXIN_BOOTER_PLUGIN = "zone.rong.mixinbooter.MixinBooterPlugin";
	// Implementation-Title of mixinbooter2fermiumbooter
	private static final String POLITICIZATION_TITLE = "MixinBooterPoliticization";

	private static Method cleanMixBlacklist = null;
	private static boolean cleanMixChecked = false;

	public static boolean hasFermiumSupport() {
		return Launch.classLoader.getResource(FB_MOD) != null;
	}

	public static void removeModContainer() {
		if(FMLInjectionData.containers.remove(FB_MOD_CONTAINER))
			LOGGER.log(Level.INFO, "Removed MixinBooter's fermiumbooter mod container, FermiumBooter is present.");
	}

	/**
	 * MixinBooter and Cleanroom add the mixins of @MixinToggles themselves, but don't know all of their options
	 * @param addedByFermium configs FermiumBooter added itself, these are kept
	 */
	public static void removeToggledOffConfigs(Set<String> addedByFermium) {
		if(!hasFermiumSupport()) return;
		for(String json : FermiumJarScanner.getToggledOffJsons()) {
			if(!addedByFermium.contains(json) && MixinConfigBlocker.removeQueued(json))
				LOGGER.log(Level.INFO, "FermiumBooter removed \"{}\" added by MixinBooter, its mixin toggle is off.", json);
		}
	}

	/**
	 * Keeps a mixin config from being created using MixinBooter's or Cleanroom's own blocking, Mixin has to be bootstrapped
	 * @return false if neither is present
	 */
	public static boolean blockConfig(String name) {
		return blockWithCleanMix(name) || blockWithMixinBooter(name);
	}

	// CleanMix, used by MixinBooter 12+ and Cleanroom
	private static boolean blockWithCleanMix(String name) {
		if(!cleanMixChecked) {
			cleanMixChecked = true;
			try {
				cleanMixBlacklist = Config.class.getMethod("blacklist", String.class);
			}
			catch(NoSuchMethodException ignored) {}
		}
		if(cleanMixBlacklist == null) return false;
		try {
			cleanMixBlacklist.invoke(null, name);
			return true;
		}
		catch(ReflectiveOperationException ex) {
			LOGGER.log(Level.WARN, "Failed to blacklist mixin config {}.", name, ex);
			return false;
		}
	}

	@SuppressWarnings("unchecked")
	private static boolean blockWithMixinBooter(String name) {
		Object disabled = GlobalProperties.get(GlobalProperties.Keys.of(DISABLED_CONFIGS));
		if(!(disabled instanceof Collection)) return false;
		((Collection<String>)disabled).add(name);
		return true;
	}

	/**
	 * Absolute jank: Replace MB's fake FB API with the actual one
	 */
	public static void preferOwnClasses() {
		if(!hasFermiumSupport()) return;
		try {
			Map<String, byte[]> resourceCache = getClassLoaderField("resourceCache");
			Map<String, Class<?>> cachedClasses = getClassLoaderField("cachedClasses");
			File ownSource = MixinSetup.getFermiumBooterSourceFile();
			for(Map.Entry<String, byte[]> entry : readOwnClasses(ownSource).entrySet()) {
				Class<?> loaded = cachedClasses.get(entry.getKey());
				if(loaded == null)
					resourceCache.put(entry.getKey(), entry.getValue());
				else if(!ownSource.equals(MixinSetup.sourceOf(loaded)))
					LOGGER.log(Level.ERROR, "{} was already loaded from {}, mods using it may not work.", entry.getKey(), loaded.getProtectionDomain().getCodeSource().getLocation());
			}
		}
		catch(Exception ex) {
			LOGGER.log(Level.ERROR, "Failed to prefer FermiumBooter's API classes over MixinBooter's, mods using them may not work.", ex);
		}
	}

	// Cleanroom's LaunchClassLoader declares unused fields of the same name over the ones of its superclass that are actually used
	@SuppressWarnings("unchecked")
	private static <T> T getClassLoaderField(String name) throws ReflectiveOperationException {
		Field field = null;
		for(Class<?> clazz = Launch.classLoader.getClass(); clazz != null; clazz = clazz.getSuperclass()) {
			try {
				field = clazz.getDeclaredField(name);
			}
			catch(NoSuchFieldException ignored) {}
		}
		if(field == null) throw new NoSuchFieldException(name);
		field.setAccessible(true);
		return (T)field.get(Launch.classLoader);
	}

	private static Map<String, byte[]> readOwnClasses(File source) throws IOException {
		Map<String, byte[]> classes = new HashMap<>();
		if(source.isDirectory()) {
			Path root = source.toPath();
			try(Stream<Path> files = Files.walk(root.resolve("fermiumbooter"))) {
				for(Path file : (Iterable<Path>)files::iterator) {
					String path = root.relativize(file).toString().replace(File.separatorChar, '/');
					if(path.endsWith(".class")) classes.put(toClassName(path), Files.readAllBytes(file));
				}
			}
		}
		else try(JarFile jar = new JarFile(source)) {
			Enumeration<JarEntry> entries = jar.entries();
			while(entries.hasMoreElements()) {
				JarEntry entry = entries.nextElement();
				if(!entry.getName().startsWith("fermiumbooter/") || !entry.getName().endsWith(".class")) continue;
				try(InputStream in = jar.getInputStream(entry)) {
					classes.put(toClassName(entry.getName()), readAll(in));
				}
			}
		}
		return classes;
	}

	// path/to/Xyz.class -> path.to.Xyz
	private static String toClassName(String path) {
		return path.substring(0, path.length() - ".class".length()).replace('/', '.');
	}

	private static byte[] readAll(InputStream in) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		byte[] buffer = new byte[8192];
		for(int read; (read = in.read(buffer)) != -1;) out.write(buffer, 0, read);
		return out.toByteArray();
	}

	/**
	 * MixinBooter needs its own Mixin fork, while MixinBooterPoliticization uses the same plugin name but works with any Mixin
	 */
	public static boolean isMixinBooterPresent() {
		for(File file : ClasspathModHandler.gatherModFileCandidates()) {
			if(!file.isFile()) continue;
			try(JarFile jar = new JarFile(file)) {
				Manifest manifest = jar.getManifest();
				if(manifest == null) continue;
				Attributes attributes = manifest.getMainAttributes();
				if(MIXIN_BOOTER_PLUGIN.equals(attributes.getValue("FMLCorePlugin")) && !POLITICIZATION_TITLE.equals(attributes.getValue("Implementation-Title"))) return true;
			}
			catch(IOException ignored) {}
		}
		return false;
	}
}
