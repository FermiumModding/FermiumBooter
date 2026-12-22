package fermiumbooter.util;

import net.minecraft.launchwrapper.Launch;
import net.minecraftforge.fml.relauncher.CoreModManager;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.libraries.Artifact;
import net.minecraftforge.fml.relauncher.libraries.LibraryManager;
import net.minecraftforge.fml.relauncher.libraries.Repository;
import org.apache.logging.log4j.Level;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.util.*;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

/**
 * Handles which mod jars are on the LaunchClassLoader before mod construction and how Forge's mod discovery treats them
 * Forge only puts coremod jars on the classpath early, every other mod jar is only added right before mods get constructed
 */
public abstract class ClasspathModHandler {

	private static List<File> modFileCandidates = null;

	/**
	 * Same candidates Forge's Loader searches for mods: mods folder, mods/version folder, --mods and extracted contained dependencies
	 * @return jar/zip files, cached until clearCaches
	 */
	public static List<File> getModFileCandidates() {
		if(modFileCandidates == null) modFileCandidates = gatherModFileCandidates();
		return modFileCandidates;
	}

	/**
	 * Uncached version of getModFileCandidates, for checks running before Mod Director installed its mods
	 */
	public static List<File> gatherModFileCandidates() {
		//Always feels wrong but it works
		File mcDir = new File(".");

		List<File> candidates = LibraryManager.gatherLegacyCanidates(mcDir);
		for(Artifact artifact : LibraryManager.flattenLists(mcDir)) {
			artifact = Repository.resolveAll(artifact);
			if(artifact != null && !candidates.contains(artifact.getFile())) {
				candidates.add(artifact.getFile());
			}
		}
		candidates.removeIf(ClasspathModHandler::isForOtherSide);
		return candidates;
	}

	/**
	 * Mirrors Forge's ModSide manifest check in CoreModManager.discoverCoreMods
	 * Forge only adds those jars to the ignored mods once its coremod discovery reaches them, which can be after jar scanning ran (e.g. isModPresent called from an earlier coremod)
	 * If they were put on the classpath anyway, crashes could happen
	 */
	private static boolean isForOtherSide(File file) {
		if(!file.isFile()) return false;
		String modSide;
		try(JarFile jar = new JarFile(file)) {
			Manifest manifest = jar.getManifest();
			if(manifest == null) return false;
			modSide = manifest.getMainAttributes().getValue(LibraryManager.MODSIDE);
		}
		catch(IOException ex) {
			return false;
		}
		Side side = FMLLaunchHandler.side();
		if(modSide == null || "BOTH".equals(modSide) || side.name().equals(modSide)) return false;
		FermiumJarScanner.LOGGER.log(Level.INFO, "FermiumJarScanner skipping {}, it has ModSide {} and we're {}.", file.getName(), modSide, side.name());
		return true;
	}

	public static void clearCaches() {
		modFileCandidates = null;
	}

	/**
	 * Adds jars to the classpath early so their classes and resources can be read before mod construction.
	 * Added jars are put on the reparseable coremod list, which makes Forge skip them in its classpath mod discovery.
	 * They are then still discovered as mods in the normal mods folder pass, keeping mod load order and behavior unchanged.
	 * Jars whose @Mod class is already provided by another classpath entry are skipped.
	 * @param modClassesByJar @Mod class names per jar, keyed by canonical path
	 */
	static void addJarsToClasspath(Collection<File> jars, Map<String, List<String>> modClassesByJar) {
		Set<String> existingPaths = new HashSet<>();
		for(URL url : Launch.classLoader.getURLs()) {
			try {
				existingPaths.add(new File(url.toURI()).getCanonicalPath());
			}
			catch(Exception ignored) { }
		}

		List<String> ignoredMods = CoreModManager.getIgnoredMods();
		List<String> reparseableMods = CoreModManager.getReparseableCoremods();
		int added = 0;
		for(File jar : jars) {
			String name = jar.getName();
			if(!jar.isFile() || (!name.endsWith(".jar") && !name.endsWith(".zip"))) continue;
			//Ignored jars are either already on the classpath (coremods/tweakers) or deliberately left off by Forge (wrong ModSide, non-FML ModType)
			if(ignoredMods.contains(name)) continue;
			try {
				File canonicalJar = jar.getCanonicalFile();
				//Also skips duplicates in the given jars
				if(!existingPaths.add(canonicalJar.getPath())) continue;

				URL providedBy = findProvidedModClass(modClassesByJar.get(canonicalJar.getPath()));
				if(providedBy != null) {
					FermiumJarScanner.LOGGER.log(Level.INFO, "FermiumJarScanner not adding {} to the classpath early, its mod class is already provided by {}.", name, providedBy);
					continue;
				}

				Launch.classLoader.addURL(canonicalJar.toURI().toURL());
				if(!reparseableMods.contains(name)) {
					reparseableMods.add(name);
				}
				added++;
				FermiumJarScanner.LOGGER.log(Level.DEBUG, "FermiumJarScanner added {} to the classpath early.", name);
			}
			catch(IOException ex) {
				FermiumJarScanner.LOGGER.log(Level.ERROR, "FermiumJarScanner failed to add {} to the classpath.", name, ex);
			}
		}
		FermiumJarScanner.LOGGER.log(Level.INFO, "FermiumJarScanner added {} jars to the classpath early.", added);
	}

	/**
	 * @return location of the first given class that can already be loaded, null if none can
	 */
	private static URL findProvidedModClass(List<String> classNames) {
		if(classNames == null) return null;
		for(String className : classNames) {
			//getResource also asks the parent class loader, where loader-provided classes may live
			URL url = Launch.classLoader.getResource(className.replace('.', '/') + ".class");
			if(url != null) return url;
		}
		return null;
	}

	/**
	 * Indev, Mixin puts jars using 'ForceLoadAsMod' on Forge's reparseable coremod list, which Forge's classpath mod discovery skips
	 * Mixin only exempts ForgeGradle 2 dependencies ("deobfedDeps"), so with ForgeGradle 3+ those dependencies run their coremod and mixins but never load as mods
	 * This takes such jars back off that list if they are on the launch classpath and not in the mods folder
	 * Based on PR #10 by fresh-Glitch
	 */
	public static void fixIndevForceLoadAsModDependencies() {
		if(!FMLLaunchHandler.isDeobfuscatedEnvironment()) return;

		Set<String> classpathJars = new HashSet<>();
		for(String path : System.getProperty("java.class.path", "").split(File.pathSeparator)) {
			File file = new File(path);
			if(file.isFile()) classpathJars.add(file.getName());
		}

		Set<String> modFolderJars = new HashSet<>();
		for(File file : getModFileCandidates()) {
			modFolderJars.add(file.getName());
		}

		List<String> ignoredMods = CoreModManager.getIgnoredMods();
		Iterator<String> iterator = CoreModManager.getReparseableCoremods().iterator();
		while(iterator.hasNext()) {
			String name = iterator.next();
			if(classpathJars.contains(name) && !modFolderJars.contains(name) && !ignoredMods.contains(name)) {
				iterator.remove();
				FermiumJarScanner.LOGGER.log(Level.INFO, "FermiumJarScanner taking indev dependency {} off the reparseable coremod list so it can load as a mod.", name);
			}
		}
	}
}
