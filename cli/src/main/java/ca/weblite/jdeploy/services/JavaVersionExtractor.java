package ca.weblite.jdeploy.services;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class JavaVersionExtractor {

    /**
     * A major Java version, optionally in the legacy "1.N" form (e.g. "1.8" for Java 8).
     */
    private static final Pattern MAJOR_VERSION_PATTERN = Pattern.compile("^(?:1\\.)?([1-9][0-9]*)$");

    /**
     * Parses the value of a {@code javaVersion} setting (e.g. {@code jdeploy.javaVersion} in package.json)
     * into a major Java version.
     *
     * <p>Accepts a major version as a String or a JSON number (e.g. "21" or 21). The legacy "1.N" form
     * is normalized to N, so "1.8" yields 8. Anything else (e.g. "17-ea", "27.0.1") is rejected.</p>
     *
     * @param propertyName the name of the setting, used in the error message
     * @param value the raw value (String or Number)
     * @return the major Java version
     * @throws IllegalArgumentException if the value is not a valid major version
     */
    public int parseMajorJavaVersion(final String propertyName, final Object value) {
        String str = null;
        if (value instanceof Number) {
            final Number num = (Number) value;
            final double d = num.doubleValue();
            if (d == Math.rint(d) && !Double.isInfinite(d)) {
                str = String.valueOf(num.longValue());
            } else {
                str = String.valueOf(num);
            }
        } else if (value instanceof String) {
            str = ((String) value).trim();
        }
        if (str != null) {
            final Matcher m = MAJOR_VERSION_PATTERN.matcher(str);
            if (m.matches()) {
                try {
                    return Integer.parseInt(m.group(1));
                } catch (NumberFormatException ex) {
                    // fall through to the validation error
                }
            }
        }
        throw new IllegalArgumentException(
                "Invalid " + propertyName + " value: " + (value instanceof String ? "\"" + value + "\"" : value)
                        + ". Expected a major Java version as a string, such as \"21\""
                        + " (the legacy \"1.8\" form is also accepted for Java 8)."
        );
    }

    private int extractJavaVersionFromString(final String javaVersionString, final int defaultValue) {
        if (javaVersionString == null || javaVersionString.isEmpty()) {
            return defaultValue;
        }
        if (javaVersionString.startsWith("1.")) {
            return extractJavaVersionFromString(javaVersionString.substring(2), defaultValue);
        }
        final int dotPos = javaVersionString.indexOf('.');
        final String javaMajorVersionString = (dotPos > 0
                ? javaVersionString.substring(0, dotPos)
                : javaVersionString
        ).trim().replaceAll("[^\\d]", "");

        try {
            return Integer.parseInt(javaMajorVersionString);
        } catch (NumberFormatException ex) {
            return defaultValue;
        }
    }

    public int extractJavaVersionFromSystemProperties(final int defaultValue) {
        return extractJavaVersionFromString(System.getProperty("java.version"), defaultValue);
    }
}
