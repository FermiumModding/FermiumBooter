package fermiumbooter.compat;

import fermiumbooter.util.MixinSetup;
import net.minecraft.launchwrapper.Launch;
import net.minecraftforge.fml.relauncher.FMLInjectionData;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

/**
 * MixinBooter 12+ and Cleanroom ship their own copy of part of FermiumBooter's API, along with a fermiumbooter mod container
 * Since that crashes some mods depending on FermiumBooter, we have to stop that
 */
public abstract class MixinBooterCompat {

	private static final Logger LOGGER = LogManager.getLogger("FermiumMixinBooterCompat");

	private static final String FB_MOD = "zone/rong/mixinbooter/fb/FBMod.class";
	private static final String FB_MOD_CONTAINER = "zone.rong.mixinbooter.fb.FBModContainer";

	public static boolean hasFermiumSupport() {
		return Launch.classLoader.getResource(FB_MOD) != null;
	}

	public static void removeModContainer() {
		if(FMLInjectionData.containers.remove(FB_MOD_CONTAINER))
			LOGGER.log(Level.INFO, "Removed MixinBooter's fermiumbooter mod container, FermiumBooter is present.");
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
}
