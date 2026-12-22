package fermiumbooter.util;

import fermiumbooter.annotations.MixinConfig;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.service.MixinService;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Decides whether mixin classes annotated with @MixinConfig.ConfigToggle and @MixinConfig.CompatHandling should be applied, used by FermiumMixinPlugin
 */
public abstract class MixinConditionHandler {

	private static final Logger LOGGER = LogManager.getLogger("FermiumMixinPlugin");
	private static final Map<String, Boolean> results = new HashMap<>();

	private static class ToggleInfo {
		final String file;
		final String category;
		final String name;
		final boolean defaultEnabled;
		final String condition;
		final String toCompare;

		ToggleInfo(ASMClassVisitor.ASMAnnotationVisitor visitor) {
			this.file = visitor.getString("file");
			this.category = visitor.getString("category");
			this.name = visitor.getString("name");
			this.defaultEnabled = visitor.getBoolean("defaultEnabled", true);
			String condition = visitor.getString("condition");
			this.condition = condition == null ? MixinConfig.Condition.TRUE.name() : condition;
			String toCompare = visitor.getString("toCompare");
			this.toCompare = toCompare == null ? "" : toCompare;
		}

		String describe() {
			return "\"" + (this.category == null ? "" : this.category + "/") + this.name + "\" in config " + this.file;
		}
	}

	public static synchronized boolean shouldApply(String mixinClassName) {
		return results.computeIfAbsent(mixinClassName, MixinConditionHandler::evaluate);
	}

	private static boolean evaluate(String mixinClassName) {
		ClassNode node;
		try {
			node = MixinService.getService().getBytecodeProvider().getClassNode(mixinClassName);
		}
		catch(Exception ex) {
			LOGGER.log(Level.ERROR, "FermiumMixinPlugin failed to read annotations of mixin {}, applying it.", mixinClassName, ex);
			return true;
		}
		return evaluate(mixinClassName, node);
	}

	static boolean evaluate(String mixinClassName, ClassNode node) {
		List<ASMClassVisitor.ASMAnnotationVisitor> toggleVisitors = new ArrayList<>();
		List<ASMClassVisitor.ASMAnnotationVisitor> compatVisitors = new ArrayList<>();
		List<AnnotationNode> annotations = new ArrayList<>();
		if(node.visibleAnnotations != null) annotations.addAll(node.visibleAnnotations);
		if(node.invisibleAnnotations != null) annotations.addAll(node.invisibleAnnotations);
		for(AnnotationNode annotation : annotations) {
			if(ASMClassVisitor.toggleDesc.equals(annotation.desc) || ASMClassVisitor.compatHandlingDesc.equals(annotation.desc)) {
				ASMClassVisitor.ASMAnnotationVisitor visitor = new ASMClassVisitor.ASMAnnotationVisitor();
				annotation.accept(visitor);
				(ASMClassVisitor.toggleDesc.equals(annotation.desc) ? toggleVisitors : compatVisitors).add(visitor);
			}
			else if(ASMClassVisitor.toggleContainerDesc.equals(annotation.desc))
				annotation.accept(new ASMClassVisitor.ASMAnnotationVisitor(toggleVisitors, ASMClassVisitor.toggleDesc));
			else if(ASMClassVisitor.compatHandlingContainerDesc.equals(annotation.desc))
				annotation.accept(new ASMClassVisitor.ASMAnnotationVisitor(compatVisitors, ASMClassVisitor.compatHandlingDesc));
		}

		for(ASMClassVisitor.ASMAnnotationVisitor toggleVisitor : toggleVisitors) {
			ToggleInfo toggle = new ToggleInfo(toggleVisitor);
			if(toggle.file == null || toggle.name == null) {
				LOGGER.log(Level.ERROR, "FermiumMixinPlugin mixin {} has a toggle without file or name, ignoring it.", mixinClassName);
				continue;
			}
			if(!isToggledOn(mixinClassName, toggle)) return false;
		}

		List<MixinConfigInfo.CompatInfo> compatInfos = new ArrayList<>();
		for(ASMClassVisitor.ASMAnnotationVisitor compatVisitor : compatVisitors) {
			MixinConfigInfo.CompatInfo compatInfo = compatVisitor.toCompatInfo();
			if(compatInfo != null) compatInfos.add(compatInfo);
		}
		return FermiumJarScanner.passesCompatChecks("mixin " + mixinClassName, compatInfos);
	}

	private static boolean isToggledOn(String mixinClassName, ToggleInfo toggle) {
		RawConfigFile config = RawConfigFile.get(toggle.file);
		RawConfigFile.Entry entry = config.find(toggle.category, toggle.name, null);
		if(entry == null && isEmptyCondition(toggle.condition))
			entry = config.findCategory(toggle.category, toggle.name);
		if(entry == null) {
			if(!toggle.defaultEnabled)
				CustomLogger.info(LOGGER, "FermiumMixinPlugin skipping mixin {}, {} isn't in the file yet and is off by default.", mixinClassName, toggle.describe());
			return toggle.defaultEnabled;
		}

		Boolean result = checkCondition(entry, toggle.condition, toggle.toCompare);
		if(result == null) {
			LOGGER.log(Level.ERROR, "FermiumMixinPlugin skipping mixin {}, condition {} doesn't fit the value of {}.", mixinClassName, toggle.condition, toggle.describe());
			return false;
		}
		if(!result) {
			String value = entry.value != null ? "\"" + entry.value + "\"" : String.valueOf(entry.list);
			String condition = toggle.toCompare.isEmpty() ? toggle.condition : toggle.condition + " " + toggle.toCompare;
			CustomLogger.info(LOGGER, "FermiumMixinPlugin skipping mixin {}, {} is {} which doesn't meet {}.", mixinClassName, toggle.describe(), value, condition);
		}
		return result;
	}

	static boolean isBooleanCondition(String condition) {
		return MixinConfig.Condition.TRUE.name().equals(condition) || MixinConfig.Condition.FALSE.name().equals(condition);
	}

	static boolean isEmptyCondition(String condition) {
		return MixinConfig.Condition.EMPTY.name().equals(condition) || MixinConfig.Condition.NOT_EMPTY.name().equals(condition);
	}

	/**
	 * @return null if the condition doesn't fit the type of the value
	 */
	static Boolean checkCondition(RawConfigFile.Entry entry, String conditionName, String value) {
		MixinConfig.Condition condition;
		try {
			condition = MixinConfig.Condition.valueOf(conditionName);
		}
		catch(IllegalArgumentException ex) {
			return null;
		}

		switch(condition) {
			case TRUE: case FALSE:
				if(entry.value == null || !(entry.value.equalsIgnoreCase("true") || entry.value.equalsIgnoreCase("false"))) return null;
				return Boolean.parseBoolean(entry.value) == (condition == MixinConfig.Condition.TRUE);
			case EQUALS: case NOT_EQUALS: {
				if(entry.value == null) return null;
				BigDecimal number = parseNumber(entry.value);
				BigDecimal other = parseNumber(value);
				boolean equal = number != null && other != null ? number.compareTo(other) == 0 : entry.value.equals(value);
				return equal == (condition == MixinConfig.Condition.EQUALS);
			}
			case GREATER: case GREATER_OR_EQUAL: case LESS: case LESS_OR_EQUAL: {
				if(entry.value == null) return null;
				BigDecimal number = parseNumber(entry.value);
				BigDecimal other = parseNumber(value);
				if(number == null || other == null) return null;
				int comparison = number.compareTo(other);
				switch(condition) {
					case GREATER: return comparison > 0;
					case GREATER_OR_EQUAL: return comparison >= 0;
					case LESS: return comparison < 0;
					default: return comparison <= 0;
				}
			}
			case EMPTY: case NOT_EMPTY: {
				boolean empty;
				if(entry.list != null) empty = entry.list.isEmpty();
				else if("S".equals(entry.type)) empty = entry.value.isEmpty();
				else return null;
				return empty == (condition == MixinConfig.Condition.EMPTY);
			}
			case CONTAINS:
				if(entry.list == null || !entry.primitiveList) return null;
				return entry.list.contains(value.trim());
			default:
				return null;
		}
	}

	// BigDecimal so longs (BetterConfig) compare exactly
	private static BigDecimal parseNumber(String value) {
		try {
			return new BigDecimal(value.trim());
		}
		catch(NumberFormatException ex) {
			return null;
		}
	}
}
