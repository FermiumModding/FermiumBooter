package fermiumbooter.util;

import net.minecraft.launchwrapper.Launch;

import java.io.File;
import java.lang.reflect.Method;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;

public abstract class MixinSetup {

	/**
	 * Mixin has to be loaded from the app classloader. Earlier loading coremods shipping Mixin may already have put it there,
	 * otherwise our fork is now added, the same way Forge adds tweaker jars. This avoids our plugin running through the MixinTweaker (pretty late).
	 * Mixins won't work before this runs.
	 */
	public static void prepareClassLoader() {
		// without this we'd need another mod to do this, or wait until mixins MixinTweaker is constructed
		Launch.classLoader.addClassLoaderExclusion("org.spongepowered.asm.launch.");
		ClassLoader appClassLoader = Launch.class.getClassLoader();
		if(appClassLoader.getResource("org/spongepowered/asm/launch/MixinBootstrap.class") != null) return;
		try {
			Method addURL = URLClassLoader.class.getDeclaredMethod("addURL", URL.class);
			addURL.setAccessible(true);
			addURL.invoke(appClassLoader, getFermiumBooterSourceFile().toURI().toURL());
		}
		catch(Exception ex) {
			throw new RuntimeException("Unable to add FermiumBooter to the app classloader", ex);
		}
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
