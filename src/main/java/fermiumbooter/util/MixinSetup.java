package fermiumbooter.util;

import fermiumbooter.compat.MixinBooterCompat;
import net.minecraft.launchwrapper.Launch;
import net.minecraftforge.fml.relauncher.CoreModManager;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

public abstract class MixinSetup {

	private static final Logger LOGGER = LogManager.getLogger("FermiumMixinSetup");

	private static final String MIXIN_BOOTSTRAP = "org/spongepowered/asm/launch/MixinBootstrap.class";
	//Mixin and MixinExtras, bundled to give other copies priority
	private static final String BUNDLED_MIXIN = "META-INF/fermiumbooter/mixin.jar";

	/**
	 * Mixin has to be loaded from the app classloader. Earlier loading coremods or the loader may already have put it there.
	 * If MixinBooter gets constructed after us, its Mixin fork is used, otherwise our bundled Mixin is added, the same way Forge adds tweaker jars.
	 * This avoids our plugin running through the MixinTweaker (pretty late).
	 * Mixins won't work before this runs.
	 * @return false if Mixin is only available once MixinBooter is constructed
	 */
	public static boolean prepareClassLoader() {
		// without this we'd need another mod to do this, or wait until mixins MixinTweaker is constructed
		Launch.classLoader.addClassLoaderExclusion("org.spongepowered.asm.launch.");
		// In case anyone inits MixinExtras at a weird spot
		Launch.classLoader.addTransformerExclusion("com.llamalad7.mixinextras.MixinExtrasBootstrap");
		if(hasMixin()) return true;
		if(MixinBooterCompat.isMixinBooterPresent()) {
			LOGGER.log(Level.INFO, "MixinBooter will be loaded after FermiumBooter, waiting for its Mixin.");
			return false;
		}
		addBundledMixin();
		return true;
	}

	/**
	 * Adds our bundled Mixin if MixinBooter was found but didn't provide one
	 */
	public static void ensureMixin() {
		if(hasMixin()) return;
		LOGGER.log(Level.WARN, "MixinBooter didn't provide Mixin, using FermiumBooter's.");
		addBundledMixin();
	}

	private static boolean hasMixin() {
		return Launch.class.getClassLoader().getResource(MIXIN_BOOTSTRAP) != null;
	}

	private static void addBundledMixin() {
		try {
			File jar = extractBundledMixin();
			URL url = jar.toURI().toURL();
			Method addURL = URLClassLoader.class.getDeclaredMethod("addURL", URL.class);
			addURL.setAccessible(true);
			addURL.invoke(Launch.class.getClassLoader(), url);
			//MixinExtras and the parts of Mixin that aren't excluded are loaded by the LaunchClassLoader itself
			Launch.classLoader.addURL(url);
			//Keeps FML from examining it as a mod candidate
			CoreModManager.getIgnoredMods().add(jar.getName());
		}
		catch(Exception ex) {
			throw new RuntimeException("Unable to add FermiumBooter's Mixin to the classpath", ex);
		}
	}

	/**
	 * Named after its content, so concurrently running instances and FermiumBooter versions never overwrite a jar in use
	 */
	private static File extractBundledMixin() throws Exception {
		byte[] bytes;
		try(JarFile jar = new JarFile(getFermiumBooterSourceFile())) {
			JarEntry entry = jar.getJarEntry(BUNDLED_MIXIN);
			if(entry == null) throw new FileNotFoundException(BUNDLED_MIXIN);
			try(InputStream in = jar.getInputStream(entry)) {
				bytes = readAll(in);
			}
		}
		StringBuilder hash = new StringBuilder();
		for(byte b : MessageDigest.getInstance("SHA-1").digest(bytes)) hash.append(String.format("%02x", b));
		File target = new File(System.getProperty("java.io.tmpdir"), "fermiumbooter-mixin-" + hash.substring(0, 16) + ".jar");
		if(target.length() == bytes.length) return target;

		Path temp = Files.createTempFile(target.getParentFile().toPath(), "fermiumbooter-mixin-", ".tmp");
		try {
			Files.write(temp, bytes);
			Files.move(temp, target.toPath(), StandardCopyOption.ATOMIC_MOVE);
		}
		catch(IOException ex) {
			//Another instance extracted it at the same time
			if(target.length() != bytes.length) throw ex;
		}
		finally {
			Files.deleteIfExists(temp);
		}
		return target;
	}

	private static byte[] readAll(InputStream in) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		byte[] buffer = new byte[8192];
		for(int read; (read = in.read(buffer)) != -1;) out.write(buffer, 0, read);
		return out.toByteArray();
	}

	/**
	 * @return FermiumBooter's jar, or its classes directory in dev
	 */
	public static File getFermiumBooterSourceFile() throws Exception {
		return sourceOf(MixinSetup.class);
	}

	public static File sourceOf(Class<?> clazz) throws Exception {
		String location = clazz.getProtectionDomain().getCodeSource().getLocation().toString();
		// LaunchClassLoader gives the location of the class inside the jar
		if(location.startsWith("jar:")) location = location.substring("jar:".length(), location.indexOf("!/"));
		return new File(new URI(location));
	}
}
