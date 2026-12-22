package fermiumbooter.annotations;

import java.lang.annotation.*;

/**
 * Utility annotation system for dynamically registering and enabling mixins based on Forge's @Config annotations
 * This is specifically designed for configs using the Forge @Config annotation system
 * This was primarily made for my own use and sanity but provided for others to use
 * Please report any issues to the Github
 *
 * Any classes containing @MixinToggle fields must also annotate the class with @MixinConfig, including inner classes
 *
 * Mixin classes can instead be annotated directly with @ConfigToggle and @CompatHandling, if their mixin json uses FermiumMixinPlugin as its plugin
 *
 * name: Config file name, this should match the name you provide to @Config, or the modid if name is not provided
 * classloadEarly: If set to true, will load this class after scanning it, running its static{} block. Use this for more complex enqueues if you don't want to use a coremod
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface MixinConfig {
	
	String name();

	boolean classloadEarly() default false;
	
	/**
	 * Annotates a config field annotated with @Config.Name that toggles if mixins should attempt to be loaded
	 * The name (@Config.Name, or the field name if not present) must be unique within the config file, regardless of category.
	 * For the same reason, the containing class should only be instantiated once in the config
	 * mixinJson: Name of the mixin json to be loaded. Can target any class, vanilla or modded.
	 * earlyMixin: Deprecated since 1.6.0, now an alias for mixinJson
	 * lateMixin: Deprecated since 1.6.0, mixin json to be loaded late, so right before mods are constructed
	 * defaultValue: If the mixin should attempt to be loaded by default (First launch)
	 * condition: Optional, condition the value in the file has to meet for the mixins to be loaded, works like in @ConfigToggle.
	 *            By default the field has to be a boolean set to true. Avoid FALSE, it can lead to compat issues
	 * toCompare: Value to compare against, for conditions that need one
	 */
	@Retention(RetentionPolicy.RUNTIME)
	@Target(ElementType.FIELD)
	@interface MixinToggle {
		String mixinJson() default "";
		@Deprecated String earlyMixin() default "";
		@Deprecated String lateMixin() default "";
		boolean defaultValue();
		Condition condition() default Condition.TRUE;
		String toCompare() default "";
	}
	
	/**
	 * Provides additional modID-based compatibility handling for fields annotated by @MixinToggle,
	 * or for mixin classes if their mixin json uses FermiumMixinPlugin as its plugin
	 * If checks fail a specific warning will be logged and a general warning will display on screen
	 * modid: ModID of the target mod
	 * modName: Additionally check for specific name of the target mod, to distinguish between forks
	 * targetVersionRange: Additionally check for version of target mod to be in the given range, using the same system as @Mod(dependencies=...)
	 * desired: Whether the target mod is desired - true is treated as a dependency, false is treated as an incompatibility
	 * disableMixin: If the check fails, true will disable the annotated mixin(s), false will only log a warning
	 * warnIngame: If the check fails, true will render a warning ingame, false will only log a warning
	 * reason: Reasoning to print to the log to give additional context to the relation if the check fails
	 */
	@Retention(RetentionPolicy.RUNTIME)
	@Target({ElementType.FIELD, ElementType.TYPE})
	@Repeatable(CompatHandlingContainer.class)
	@interface CompatHandling {
		String modid();
		String modName() default "";
		String targetVersionRange() default "";
		boolean desired();
		boolean disableMixin() default true;
		boolean warnIngame() default true;
		String reason() default "Undefined";
	}
	
	/**
	 * Internal use only
	 */
	@Retention(RetentionPolicy.RUNTIME)
	@Target({ElementType.FIELD, ElementType.TYPE})
	@interface CompatHandlingContainer {
		CompatHandling[] value();
	}

	/**
	 * Toggles the annotated mixin class depending on a value in a config file, read without loading the config class
	 * Requires the mixin json to use FermiumMixinPlugin as its plugin (or a plugin calling FermiumMixinPlugin.shouldApply)
	 * Works with config files written by Forge's @Config and by BetterConfig
	 * Can be repeated, the mixin is only applied if all toggles are on
	 * file: Config file name relative to the config folder without .cfg, so the name given to @Config/@BetterConfig, or the modid if none was given
	 * category: Category path of the value, separated by ".", case-insensitive
	 *           If empty, the name is looked up in the whole file and has to be unique within it
	 * name: Name of the value (@Config.Name, or the field name if not present)
	 *       For EMPTY and NOT_EMPTY this can also be the name of a category or map.
	 * defaultEnabled: Whether the toggle is on if the value isn't in the file yet (first launch). Should match what the default value of the config field gives for the condition
	 * condition: Condition the value in the file has to meet for the toggle to be on
	 * toCompare: Value to compare against, for conditions that need one
	 */
	@Retention(RetentionPolicy.RUNTIME)
	@Target(ElementType.TYPE)
	@Repeatable(ConfigToggleContainer.class)
	@interface ConfigToggle {
		String file();
		String category() default "";
		String name();
		boolean defaultEnabled();
		Condition condition() default Condition.TRUE;
		String toCompare() default "";
	}

	/**
	 * Internal use only
	 */
	@Retention(RetentionPolicy.RUNTIME)
	@Target(ElementType.TYPE)
	@interface ConfigToggleContainer {
		ConfigToggle[] value();
	}

	/**
	 * Conditions for @ConfigToggle and @MixinToggle. Comparisons are case-sensitive
	 * If a condition doesn't fit the type of the value (e.g. GREATER on text), an error is logged and the toggle is off
	 */
	enum Condition {
		/** Boolean value is true */
		TRUE,
		/** Boolean value is false */
		FALSE,
		/** Value equals the given value, compared as numbers if both are numbers */
		EQUALS,
		/** Value doesn't equal the given value, compared as numbers if both are numbers */
		NOT_EQUALS,
		/** Number is greater than the given number */
		GREATER,
		/** Number is greater than or equal to the given number */
		GREATER_OR_EQUAL,
		/** Number is less than the given number */
		LESS,
		/** Number is less than or equal to the given number */
		LESS_OR_EQUAL,
		/** List, text or category (including maps) is empty */
		EMPTY,
		/** List, text or category (including maps) is not empty */
		NOT_EMPTY,
		/** List of values (no categories, maps or lists) contains the given value as an entry */
		CONTAINS
	}
}