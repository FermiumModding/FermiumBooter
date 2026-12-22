package fermiumbooter.util;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.annotation.Nullable;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Read-only parser for config files written by Forge's @Config and by BetterConfig, so values can be read before the config classes are loaded.
 * Never writes and never throws, lines it doesn't understand are skipped.
 */
public class RawConfigFile {

	private static final Logger LOGGER = LogManager.getLogger("FermiumRawConfig");
	private static final Map<String, RawConfigFile> CACHE = new HashMap<>();

	private static final String NAME = "(?:\"([^\"]*)\"|([^\\s\"=<{}]+))";
	private static final Pattern VALUE = Pattern.compile("\\s*(L?[A-Z]):" + NAME + "=(.*)");
	private static final Pattern LIST = Pattern.compile("\\s*(L?[A-Z]):" + NAME + "\\s*<\\s*");
	private static final Pattern CATEGORY = Pattern.compile("\\s*" + NAME + "\\s*\\{\\s*");

	public static class Entry {
		public final String category;
		public final String name;
		/** Null for categories */
		@Nullable public final String type;
		/** Null for lists and categories */
		@Nullable public final String value;
		/** Names of the contained elements for categories, null for single values */
		@Nullable public final List<String> list;
		/** False if the list contains categories, maps or lists */
		public final boolean primitiveList;

		private Entry(String category, String name, @Nullable String type, @Nullable String value, @Nullable List<String> list, boolean primitiveList) {
			this.category = category;
			this.name = name;
			this.type = type;
			this.value = value;
			this.list = list;
			this.primitiveList = primitiveList;
		}
	}

	private final String configName;
	//Keyed by lowercase category path, Forge's Configuration ignores the case of category names
	private final Map<String, Map<String, Entry>> categories = new HashMap<>();
	private final Map<String, List<Entry>> byName = new HashMap<>();
	//Categories themselves, keyed by their lowercase path
	private final Map<String, Entry> categoryEntries = new LinkedHashMap<>();
	private final Set<String> warnedAmbiguous = new HashSet<>();

	private RawConfigFile(String configName) {
		this.configName = configName;
	}

	public static synchronized RawConfigFile get(String configName) {
		return CACHE.computeIfAbsent(configName, RawConfigFile::read);
	}

	public static synchronized void clearCache() {
		CACHE.clear();
	}

	/**
	 * @param category category path separated by "." (case-insensitive), or null to look the name up in the whole file
	 * @param type only consider values of this type (e.g. "B"), or null for any type
	 */
	@Nullable
	public synchronized Entry find(@Nullable String category, String name, @Nullable String type) {
		if(category != null) {
			Map<String, Entry> entries = this.categories.get(category.toLowerCase(Locale.ENGLISH));
			Entry entry = entries == null ? null : entries.get(name);
			return entry == null || (type != null && !type.equals(entry.type)) ? null : entry;
		}
		List<Entry> candidates = this.byName.getOrDefault(name, Collections.emptyList());
		Entry found = null;
		for(Entry entry : candidates) {
			if(type != null && !type.equals(entry.type)) continue;
			if(found == null) found = entry;
			else if(this.warnedAmbiguous.add(name)) {
				LOGGER.log(Level.WARN, "Config {}.cfg contains \"{}\" in both category \"{}\" and \"{}\", using the first one.", this.configName, name, found.category, entry.category);
			}
		}
		return found;
	}

	/**
	 * @param parent path of the containing category separated by "." (empty for top level), or null to look the name up in the whole file
	 * @param name name of the category (case-insensitive)
	 */
	@Nullable
	public synchronized Entry findCategory(@Nullable String parent, String name) {
		if(parent != null) return this.categoryEntries.get((parent.isEmpty() ? name : parent + "." + name).toLowerCase(Locale.ENGLISH));
		Entry found = null;
		for(Entry entry : this.categoryEntries.values()) {
			if(!name.equalsIgnoreCase(entry.name)) continue;
			if(found == null) found = entry;
			else if(this.warnedAmbiguous.add(name)) {
				LOGGER.log(Level.WARN, "Config {}.cfg contains category \"{}\" in both category \"{}\" and \"{}\", using the first one.", this.configName, name, found.category, entry.category);
			}
		}
		return found;
	}

	private static RawConfigFile read(String configName) {
		RawConfigFile config = new RawConfigFile(configName);
		File file = new File("config", configName + ".cfg");
		List<String> lines = null;
		if(file.isFile()) {
			try {
				lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
			}
			catch(Exception ex) {
				LOGGER.log(Level.ERROR, "FermiumMixinConfig failed to read config {}.cfg: {}.", configName, ex);
			}
		}
		if(lines == null) LOGGER.log(Level.WARN, "FermiumMixinConfig config {}.cfg missing or failed to read, using default values.", configName);
		else config.parse(lines);
		return config;
	}

	private void parse(List<String> lines) {
		Deque<String> path = new ArrayDeque<>();
		//Current list being read
		String listType = null;
		String listName = null;
		List<String> listItems = null;
		boolean listPrimitive = true;
		int listDepth = 0;

		for(String line : lines) {
			String trimmed = line.trim();

			if(listItems != null) {
				if(listDepth == 0 && trimmed.equals(">")) {
					this.add(new Entry(String.join(".", path), listName, listType, null, listItems, listPrimitive));
					listItems = null;
				}
				else if(trimmed.equals("{") || trimmed.equals("<") || (listDepth > 0 && (LIST.matcher(line).matches() || CATEGORY.matcher(line).matches()))) {
					//Placeholder so EMPTY/NOT_EMPTY still see the element
					if(listDepth == 0) listItems.add(trimmed);
					listDepth++;
					listPrimitive = false;
				}
				else if(listDepth > 0) {
					if(trimmed.equals("}") || trimmed.equals(">")) listDepth--;
				}
				else if(!trimmed.isEmpty()) listItems.add(trimmed);
				continue;
			}

			if(trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("~")) continue;
			if(trimmed.equals("}")) {
				path.pollLast();
				continue;
			}

			Matcher matcher;
			if((matcher = VALUE.matcher(line)).matches()) {
				this.add(new Entry(String.join(".", path), name(matcher, 2), matcher.group(1), matcher.group(4).trim(), null, false));
			}
			else if((matcher = LIST.matcher(line)).matches()) {
				listType = matcher.group(1);
				listName = name(matcher, 2);
				listItems = new ArrayList<>();
				listPrimitive = true;
				listDepth = 0;
			}
			else if((matcher = CATEGORY.matcher(line)).matches()) {
				String parent = String.join(".", path);
				String name = name(matcher, 1);
				path.addLast(name);
				this.addToParent(parent, name);
				this.categoryEntries.putIfAbsent(String.join(".", path).toLowerCase(Locale.ENGLISH), new Entry(parent, name, null, null, new ArrayList<>(), false));
			}
		}
	}

	private static String name(Matcher matcher, int quotedGroup) {
		String quoted = matcher.group(quotedGroup);
		return quoted != null ? quoted : matcher.group(quotedGroup + 1);
	}

	private void add(Entry entry) {
		this.categories.computeIfAbsent(entry.category.toLowerCase(Locale.ENGLISH), k -> new HashMap<>()).putIfAbsent(entry.name, entry);
		this.byName.computeIfAbsent(entry.name, k -> new ArrayList<>()).add(entry);
		this.addToParent(entry.category, entry.name);
	}

	private void addToParent(String parent, String name) {
		Entry category = this.categoryEntries.get(parent.toLowerCase(Locale.ENGLISH));
		if(category != null) category.list.add(name);
	}
}
