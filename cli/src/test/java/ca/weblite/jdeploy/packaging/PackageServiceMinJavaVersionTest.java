package ca.weblite.jdeploy.packaging;

import ca.weblite.jdeploy.JDeploy;
import ca.weblite.jdeploy.app.permissions.PermissionRequestService;
import ca.weblite.jdeploy.environment.Environment;
import ca.weblite.jdeploy.services.BundleCodeService;
import ca.weblite.jdeploy.services.ProjectBuilderService;
import ca.weblite.jdeploy.services.WindowsSigningConfigFactory;
import ca.weblite.jdeploy.services.WindowsSigningService;
import org.apache.commons.io.FileUtils;
import org.apache.commons.io.IOUtils;
import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Package-time validation of jdeploy.minJavaVersion / jdeploy.javaUpdatePolicy and the jdeploy.js
 * {{MIN_JAVA_VERSION}} substitution (rfc/min-java-version.md).
 */
class PackageServiceMinJavaVersionTest {

    @TempDir
    File tempDir;

    private File jarFile;
    private PackageService packageService;

    @BeforeEach
    void setUp() throws Exception {
        jarFile = new File(tempDir, "target/app.jar");
        jarFile.getParentFile().mkdirs();
        FileUtils.writeByteArrayToFile(jarFile, new byte[]{0});
        JarFinder jarFinder = mock(JarFinder.class);
        when(jarFinder.findJarFile(any())).thenReturn(jarFile);
        packageService = new PackageService(
                mock(Environment.class),
                jarFinder,
                mock(ClassPathFinder.class),
                mock(CompressionService.class),
                mock(BundleCodeService.class),
                mock(CopyJarRuleBuilder.class),
                mock(ProjectBuilderService.class),
                mock(PackagingConfig.class),
                mock(PermissionRequestService.class),
                mock(WindowsSigningService.class),
                mock(WindowsSigningConfigFactory.class)
        );
    }

    private PackagingContext context(JSONObject jdeploy) throws Exception {
        JSONObject packageJSON = new JSONObject();
        packageJSON.put("name", "test-app");
        packageJSON.put("version", "1.0.0");
        jdeploy.put("jar", "target/app.jar");
        packageJSON.put("jdeploy", jdeploy);
        File packageJsonFile = new File(tempDir, "package.json");
        FileUtils.write(packageJsonFile, packageJSON.toString(), "UTF-8");
        return new PackagingContext.Builder()
                .directory(tempDir)
                .packageJsonFile(packageJsonFile)
                .out(System.out)
                .err(System.err)
                .exitOnFail(false)
                .build();
    }

    private static JSONObject jdeploy(String javaVersion, String min, String policy) {
        JSONObject j = new JSONObject();
        if (javaVersion != null) j.put("javaVersion", javaVersion);
        if (min != null) j.put("minJavaVersion", min);
        if (policy != null) j.put("javaUpdatePolicy", policy);
        return j;
    }

    @Test
    void validConfigurations() throws Exception {
        assertNull(PackageService.validateJavaRuntimeRequirements(context(jdeploy("27", null, null))));
        assertNull(PackageService.validateJavaRuntimeRequirements(context(jdeploy("27", "27.0.1", null))));
        assertNull(PackageService.validateJavaRuntimeRequirements(context(jdeploy("27", "27.0.1.1", "minimum"))));
        assertNull(PackageService.validateJavaRuntimeRequirements(
                context(jdeploy("21", "21.0.5+11", "latest-patch-on-app-update"))));
        assertNull(PackageService.validateJavaRuntimeRequirements(context(jdeploy("8", "1.8.0_402", null))));
        // javaVersion absent: the CLI default (11).
        assertNull(PackageService.validateJavaRuntimeRequirements(context(jdeploy(null, "11.0.25", null))));
    }

    @Test
    void unparseableMinimumIsRejected() throws Exception {
        String err = PackageService.validateJavaRuntimeRequirements(context(jdeploy("27", "27.0.1-ea", null)));
        assertNotNull(err);
        assertTrue(err.contains("jdeploy.minJavaVersion"), err);
        assertTrue(err.contains("FEATURE[.INTERIM"), err);
    }

    @Test
    void majorMismatchIsRejected() throws Exception {
        String err = PackageService.validateJavaRuntimeRequirements(context(jdeploy("27", "28.0.1", null)));
        assertNotNull(err);
        assertTrue(err.contains("jdeploy.minJavaVersion") && err.contains("jdeploy.javaVersion"), err);
    }

    @Test
    void unknownPolicyIsRejected() throws Exception {
        String err = PackageService.validateJavaRuntimeRequirements(context(jdeploy("27", null, "always")));
        assertNotNull(err);
        assertTrue(err.contains("jdeploy.javaUpdatePolicy"), err);
        assertTrue(err.contains("latest-patch-on-app-update"), err);
    }

    @Test
    void copyToBinFailsOnInvalidMinimum() throws Exception {
        PackagingContext ctx = context(jdeploy("27", "28", null));
        JDeploy.FailException ex = assertThrows(JDeploy.FailException.class, () -> packageService.copyToBin(ctx));
        assertTrue(ex.getMessage().contains("jdeploy.minJavaVersion"), ex.getMessage());
    }

    @Test
    void createJdeployBundleFailsOnInvalidPolicy() throws Exception {
        PackagingContext ctx = context(jdeploy("27", null, "nope"));
        JDeploy.FailException ex = assertThrows(JDeploy.FailException.class,
                () -> packageService.createJdeployBundle(ctx));
        assertTrue(ex.getMessage().contains("jdeploy.javaUpdatePolicy"), ex.getMessage());
    }

    // ---------------- jdeploy.js template ----------------

    private String processTemplate(PackagingContext ctx) throws Exception {
        String template;
        try (InputStream in = JDeploy.class.getResourceAsStream("jdeploy.js")) {
            template = IOUtils.toString(in, StandardCharsets.UTF_8);
        }
        assertTrue(template.contains("\"{{MIN_JAVA_VERSION}}\""), "template must carry the placeholder");
        Method m = PackageService.class.getDeclaredMethod("processJdeployTemplate", PackagingContext.class, String.class);
        m.setAccessible(true);
        return (String) m.invoke(packageService, ctx, template);
    }

    @Test
    void templateSubstitutesMinJavaVersion() throws Exception {
        String js = processTemplate(context(jdeploy("27", " 27.0.1 ", null)));
        assertTrue(js.contains("var minJavaVersionString = \"27.0.1\";"), js.substring(0, 1200));
        assertFalse(js.contains("{{MIN_JAVA_VERSION}}"));
        assertTrue(js.contains("var javaVersionString = \"27\";"));
    }

    @Test
    void templateLeavesMinJavaVersionEmptyWhenUnset() throws Exception {
        String js = processTemplate(context(jdeploy("27", null, null)));
        assertTrue(js.contains("var minJavaVersionString = \"\";"));
        assertFalse(js.contains("{{MIN_JAVA_VERSION}}"));

        js = processTemplate(context(jdeploy("27", "   ", null)));
        assertTrue(js.contains("var minJavaVersionString = \"\";"));
    }

    @Test
    void applyMinJavaVersionEscapesForJsString() {
        assertEquals("x = \"\";", PackageService.applyMinJavaVersion("x = \"{{MIN_JAVA_VERSION}}\";", null));
        assertEquals("x = \"21.0.5+11\";", PackageService.applyMinJavaVersion("x = \"{{MIN_JAVA_VERSION}}\";", "21.0.5+11"));
        assertEquals("x = \"a\\\"b\";", PackageService.applyMinJavaVersion("x = \"{{MIN_JAVA_VERSION}}\";", "a\"b"));
    }

    @Test
    void bundleJvmSpecCarriesMinJavaVersion() throws Exception {
        assertEquals("27.0.1", PackageService.getMinJavaVersion(context(jdeploy("27", "27.0.1", null))));
        assertNull(PackageService.getMinJavaVersion(context(jdeploy("27", "", null))));
        assertNull(PackageService.getMinJavaVersion(context(jdeploy("27", null, null))));
    }
}
