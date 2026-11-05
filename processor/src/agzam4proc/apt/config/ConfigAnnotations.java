package agzam4proc.apt.config;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

public class ConfigAnnotations {

	/**
	 * Marks a class as a config specification.
	 */
	@Retention(RetentionPolicy.SOURCE)
	@Target(ElementType.TYPE)
	public @interface Config {
		/** Name of the config file without extension (e.g. "geo" -> "config/geo.hjson") */
		String value();
	}

	/**
	 * Restricts a numeric field to a range [min..max].
	 * Syntax: "min..max", "min..", "..max" (e.g. "1..20", "0..", "0.5..1.0").
	 */
	@Retention(RetentionPolicy.SOURCE)
	@Target(ElementType.FIELD)
	public @interface Range {
		String value() default "";
		double min() default -Double.MAX_VALUE;
		double max() default Double.MAX_VALUE;
	}

	/**
	 * Shorthand restriction for numeric field: value must be > 0.
	 */
	@Retention(RetentionPolicy.SOURCE)
	@Target(ElementType.FIELD)
	public @interface Positive {
	}

	/**
	 * Shorthand restriction for numeric field: value must be >= 0.
	 */
	@Retention(RetentionPolicy.SOURCE)
	@Target(ElementType.FIELD)
	public @interface PositiveOrZero {
	}

	/**
	 * Restricts a String field: value cannot be null or empty/whitespace.
	 */
	@Retention(RetentionPolicy.SOURCE)
	@Target(ElementType.FIELD)
	public @interface NotBlank {
	}

	/**
	 * Restricts a String or Seq field: value cannot be empty.
	 */
	@Retention(RetentionPolicy.SOURCE)
	@Target(ElementType.FIELD)
	public @interface NotEmpty {
	}

	/**
	 * Restricts a String field to a specific set of allowed values.
	 */
	@Retention(RetentionPolicy.SOURCE)
	@Target(ElementType.FIELD)
	public @interface OneOf {
		String[] value();
		boolean ignoreCase() default true;
	}

	/**
	 * Specifies a unit of measurement for documentation (e.g. "minutes", "seconds", "ticks", "MB").
	 */
	@Retention(RetentionPolicy.SOURCE)
	@Target(ElementType.FIELD)
	public @interface Unit {
		String value();
	}

	/**
	 * Inserts a visual section header before this field in the generated HJSON file.
	 */
	@Retention(RetentionPolicy.SOURCE)
	@Target(ElementType.FIELD)
	public @interface Section {
		String value();
	}

	/**
	 * Custom key name in JSON/HJSON instead of the field name.
	 */
	@Retention(RetentionPolicy.SOURCE)
	@Target(ElementType.FIELD)
	public @interface Key {
		String value();
	}

	/**
	 * Marks a field as read-only (cannot be changed at runtime via PConfig / in-game /config command).
	 */
	@Retention(RetentionPolicy.SOURCE)
	@Target(ElementType.FIELD)
	public @interface ReadOnly {
	}

	/**
	 * Marks a field as secret/sensitive (masked as "***" in PConfig.get() / console / web inspection).
	 */
	@Retention(RetentionPolicy.SOURCE)
	@Target(ElementType.FIELD)
	public @interface Secret {
	}

	/**
	 * Excludes a field from config serialization (equivalent to transient).
	 */
	@Retention(RetentionPolicy.SOURCE)
	@Target(ElementType.FIELD)
	public @interface Ignore {
	}

	/**
	 * Explicit documentation comment for a field (in addition to or instead of Javadoc).
	 */
	@Retention(RetentionPolicy.SOURCE)
	@Target(ElementType.FIELD)
	public @interface Comment {
		String value();
	}
}
