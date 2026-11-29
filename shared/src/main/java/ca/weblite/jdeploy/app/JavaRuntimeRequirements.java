package ca.weblite.jdeploy.app;

import java.util.regex.Pattern;

/**
 * Validation of the {@code jdeploy.minJavaVersion} and {@code jdeploy.javaUpdatePolicy} package.json
 * fields ({@code rfc/min-java-version.md}). Shared by the CLI (package/publish) and the GUI.
 */
public final class JavaRuntimeRequirements {

    public static final String MIN_JAVA_VERSION_KEY = "minJavaVersion";
    public static final String JAVA_UPDATE_POLICY_KEY = "javaUpdatePolicy";

    public static final String POLICY_MINIMUM = "minimum";
    public static final String POLICY_LATEST_PATCH_ON_APP_UPDATE = "latest-patch-on-app-update";

    /** JEP 322: FEATURE[.INTERIM[.UPDATE[.PATCH[.N...]]]][+BUILD], all numeric. */
    private static final Pattern JEP322_FORMAT = Pattern.compile("^\\d+(\\.\\d+)*(\\+\\d+)?$");

    /** Legacy Java 8 forms: 1.8.0, 1.8.0_NNN, 8uNNN. */
    private static final Pattern LEGACY_8_FORMAT = Pattern.compile("^(1\\.8\\.0(_\\d+)?|8u\\d+)$");

    public static final String MIN_JAVA_VERSION_FORMAT =
            "FEATURE[.INTERIM[.UPDATE[.PATCH]]][+BUILD] (JEP 322, all numeric, e.g. \"27.0.1\" or \"21.0.5+11\"; "
                    + "for Java 8 also \"1.8.0_402\" or \"8u402\")";

    private JavaRuntimeRequirements() {
    }

    /**
     * Validates {@code minJavaVersion} against {@code javaVersion}.
     *
     * @param javaVersion    the major version ({@code jdeploy.javaVersion}), e.g. "27". Used only for its
     *                       feature version.
     * @param minJavaVersion the value of {@code jdeploy.minJavaVersion}; null or blank means unset.
     * @return an error message naming the field and the expected format, or null when valid.
     */
    public static String validateMinJavaVersion(String javaVersion, String minJavaVersion) {
        if (minJavaVersion == null || minJavaVersion.trim().isEmpty()) {
            return null;
        }
        String min = minJavaVersion.trim();
        boolean jep322 = JEP322_FORMAT.matcher(min).matches();
        boolean legacy8 = LEGACY_8_FORMAT.matcher(min).matches();
        JavaRuntimeVersion parsed = JavaRuntimeVersion.parse(min);
        if ((!jep322 && !legacy8) || parsed == null) {
            return "Invalid jdeploy.minJavaVersion \"" + min + "\": expected " + MIN_JAVA_VERSION_FORMAT + ".";
        }
        if (!legacy8 && min.startsWith("1.")) {
            // "1.8" or "1.8.1" would parse as legacy Java 8 forms that the RFC does not list.
            return "Invalid jdeploy.minJavaVersion \"" + min + "\": expected " + MIN_JAVA_VERSION_FORMAT + ".";
        }
        JavaRuntimeVersion major = JavaRuntimeVersion.parse(javaVersion);
        if (major == null) {
            return "Cannot check jdeploy.minJavaVersion \"" + min + "\": jdeploy.javaVersion \"" + javaVersion
                    + "\" is not a Java major version.";
        }
        if (major.getFeature() != parsed.getFeature()) {
            return "jdeploy.minJavaVersion \"" + min + "\" (Java " + parsed.getFeature()
                    + ") must have the same major version as jdeploy.javaVersion \"" + javaVersion
                    + "\" (Java " + major.getFeature() + "). Expected a version of the form "
                    + major.getFeature() + "[.INTERIM[.UPDATE[.PATCH]]][+BUILD], e.g. \""
                    + major.getFeature() + ".0.1\".";
        }
        return null;
    }

    /**
     * Validates {@code javaUpdatePolicy}.
     *
     * @param policy the value of {@code jdeploy.javaUpdatePolicy}; null means unset (= "minimum").
     * @return an error message, or null when valid.
     */
    public static String validateJavaUpdatePolicy(String policy) {
        if (policy == null) {
            return null;
        }
        if (POLICY_MINIMUM.equals(policy) || POLICY_LATEST_PATCH_ON_APP_UPDATE.equals(policy)) {
            return null;
        }
        return "Invalid jdeploy.javaUpdatePolicy \"" + policy + "\": expected \"" + POLICY_MINIMUM
                + "\" or \"" + POLICY_LATEST_PATCH_ON_APP_UPDATE + "\".";
    }

    /**
     * Validates both fields. Returns the first error message, or null when both are valid.
     */
    public static String validate(String javaVersion, String minJavaVersion, String policy) {
        String err = validateMinJavaVersion(javaVersion, minJavaVersion);
        if (err != null) {
            return err;
        }
        return validateJavaUpdatePolicy(policy);
    }

    /**
     * Validates the fields as they appear in a package.json {@code jdeploy} object. Values that are not
     * strings are rejected (the fields are strings by spec).
     *
     * @param defaultJavaVersion the javaVersion to assume when {@code jdeploy.javaVersion} is absent.
     */
    public static String validate(java.util.Map<?, ?> jdeploy, String defaultJavaVersion) {
        if (jdeploy == null) {
            return null;
        }
        Object jv = jdeploy.get("javaVersion");
        String javaVersion = jv == null ? defaultJavaVersion : String.valueOf(jv);
        Object min = jdeploy.get(MIN_JAVA_VERSION_KEY);
        if (min != null && !(min instanceof String)) {
            return "Invalid jdeploy.minJavaVersion " + min + ": must be a string of the form "
                    + MIN_JAVA_VERSION_FORMAT + ".";
        }
        Object policy = jdeploy.get(JAVA_UPDATE_POLICY_KEY);
        if (policy != null && !(policy instanceof String)) {
            return "Invalid jdeploy.javaUpdatePolicy " + policy + ": expected \"" + POLICY_MINIMUM
                    + "\" or \"" + POLICY_LATEST_PATCH_ON_APP_UPDATE + "\".";
        }
        return validate(javaVersion, (String) min, (String) policy);
    }
}
