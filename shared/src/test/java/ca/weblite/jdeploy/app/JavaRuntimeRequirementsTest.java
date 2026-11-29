package ca.weblite.jdeploy.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class JavaRuntimeRequirementsTest {

    @ParameterizedTest
    @CsvSource({
            "27, 27",
            "27, 27.0.1",
            "27, 27.0.1.1",
            "21, 21.0.5+11",
            "8, 1.8.0",
            "8, 1.8.0_402",
            "8, 8u402",
            "8, 8.0.402",
            "1.8, 1.8.0_402",
    })
    void validMinimums(String javaVersion, String min) {
        assertNull(JavaRuntimeRequirements.validateMinJavaVersion(javaVersion, min));
    }

    @ParameterizedTest
    @ValueSource(strings = {"27-ea", "27.0.1-ea", "[27,28)", ">=27", "27.x", "abc", "27.", ".27", "27+", "27.0.1+b3",
            "21.0.5+11-LTS"})
    void unparseableMinimum(String min) {
        String err = JavaRuntimeRequirements.validateMinJavaVersion("27", min);
        assertNotNull(err, min);
        assertTrue(err.contains("jdeploy.minJavaVersion"), err);
        assertTrue(err.contains("JEP 322"), err);
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.8", "1.8.1", "1.8.0_402-b06", "7u80", "1.7.0_80"})
    void legacyFormsOnlyForJava8(String min) {
        assertNotNull(JavaRuntimeRequirements.validateMinJavaVersion("8", min), min);
    }

    @Test
    void majorMismatch() {
        String err = JavaRuntimeRequirements.validateMinJavaVersion("27", "28.0.1");
        assertNotNull(err);
        assertTrue(err.contains("jdeploy.minJavaVersion"), err);
        assertTrue(err.contains("jdeploy.javaVersion"), err);
        assertTrue(err.contains("27[.INTERIM"), err);
        assertNotNull(JavaRuntimeRequirements.validateMinJavaVersion("27", "26.0.5"));
        assertNotNull(JavaRuntimeRequirements.validateMinJavaVersion("11", "1.8.0_402"));
    }

    @Test
    void unsetMinimum() {
        assertNull(JavaRuntimeRequirements.validateMinJavaVersion("27", null));
        assertNull(JavaRuntimeRequirements.validateMinJavaVersion("27", ""));
        assertNull(JavaRuntimeRequirements.validateMinJavaVersion("27", "  "));
    }

    @Test
    void policies() {
        assertNull(JavaRuntimeRequirements.validateJavaUpdatePolicy(null));
        assertNull(JavaRuntimeRequirements.validateJavaUpdatePolicy("minimum"));
        assertNull(JavaRuntimeRequirements.validateJavaUpdatePolicy("latest-patch-on-app-update"));
        for (String bad : new String[]{"", "latest", "Minimum", "auto", "latest-patch"}) {
            String err = JavaRuntimeRequirements.validateJavaUpdatePolicy(bad);
            assertNotNull(err, bad);
            assertTrue(err.contains("jdeploy.javaUpdatePolicy"), err);
            assertTrue(err.contains("\"minimum\"") && err.contains("\"latest-patch-on-app-update\""), err);
        }
    }

    @Test
    void validateMap() {
        Map<String, Object> jdeploy = new HashMap<>();
        assertNull(JavaRuntimeRequirements.validate(jdeploy, "11"));

        jdeploy.put("minJavaVersion", "11.0.25");
        assertNull(JavaRuntimeRequirements.validate(jdeploy, "11"), "javaVersion defaults to 11");

        jdeploy.put("javaVersion", "21");
        assertNotNull(JavaRuntimeRequirements.validate(jdeploy, "11"));

        jdeploy.put("javaVersion", 11); // numeric javaVersion is accepted as before
        assertNull(JavaRuntimeRequirements.validate(jdeploy, "11"));

        jdeploy.put("minJavaVersion", 11); // must be a string
        assertNotNull(JavaRuntimeRequirements.validate(jdeploy, "11"));

        jdeploy.put("minJavaVersion", "11.0.25");
        jdeploy.put("javaUpdatePolicy", "sometimes");
        assertTrue(JavaRuntimeRequirements.validate(jdeploy, "11").contains("javaUpdatePolicy"));
        jdeploy.put("javaUpdatePolicy", "latest-patch-on-app-update");
        assertNull(JavaRuntimeRequirements.validate(jdeploy, "11"));
    }
}
