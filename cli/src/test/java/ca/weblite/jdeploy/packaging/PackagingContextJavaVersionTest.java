package ca.weblite.jdeploy.packaging;

import com.codename1.io.JSONParser;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class PackagingContextJavaVersionTest {

    private static PackagingContext contextFor(String packageJson) throws Exception {
        JSONParser parser = new JSONParser();
        Map map = parser.parseJSON(new StringReader(packageJson));
        return new PackagingContext(
                null, map, null, false, false, null, null, null, null,
                System.out, System.err, System.in, false, false
        );
    }

    private static PackagingContext contextWithJavaVersion(Object javaVersion) {
        Map jdeploy = new HashMap();
        jdeploy.put("javaVersion", javaVersion);
        Map map = new HashMap();
        map.put("jdeploy", jdeploy);
        return new PackagingContext(
                null, map, null, false, false, null, null, null, null,
                System.out, System.err, System.in, false, false
        );
    }

    @Test
    public void plainMajorString() throws Exception {
        assertEquals(8, contextFor("{\"jdeploy\":{\"javaVersion\":\"8\"}}").getJavaVersion(17));
        assertEquals(21, contextFor("{\"jdeploy\":{\"javaVersion\":\"21\"}}").getJavaVersion(17));
    }

    @Test
    public void legacyOneDotForm() throws Exception {
        assertEquals(8, contextFor("{\"jdeploy\":{\"javaVersion\":\"1.8\"}}").getJavaVersion(17));
    }

    @Test
    public void jsonNumber() throws Exception {
        assertEquals(8, contextFor("{\"jdeploy\":{\"javaVersion\":8}}").getJavaVersion(17));
        assertEquals(8, contextWithJavaVersion(8).getJavaVersion(17));
        assertEquals(8, contextWithJavaVersion(8.0).getJavaVersion(17));
        assertEquals(8, contextWithJavaVersion(8L).getJavaVersion(17));
    }

    @Test
    public void missingUsesDefault() throws Exception {
        assertEquals(17, contextFor("{\"jdeploy\":{}}").getJavaVersion(17));
        assertEquals(11, contextFor("{\"name\":\"foo\"}").getJavaVersion(11));
    }

    @Test
    public void earlyAccessSuffixIsRejected() throws Exception {
        assertInvalid(contextFor("{\"jdeploy\":{\"javaVersion\":\"17-ea\"}}"), "17-ea");
    }

    @Test
    public void patchVersionIsRejected() throws Exception {
        assertInvalid(contextFor("{\"jdeploy\":{\"javaVersion\":\"27.0.1\"}}"), "27.0.1");
    }

    @Test
    public void otherInvalidValuesAreRejected() {
        assertInvalid(contextWithJavaVersion(""), "\"\"");
        assertInvalid(contextWithJavaVersion("abc"), "abc");
        assertInvalid(contextWithJavaVersion("21.0"), "21.0");
        assertInvalid(contextWithJavaVersion(true), "true");
    }

    private static void assertInvalid(PackagingContext context, String expectedValueInMessage) {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> context.getJavaVersion(17));
        assertFalse(ex instanceof NumberFormatException, "Should not surface a raw NumberFormatException");
        assertTrue(ex.getMessage().contains("jdeploy.javaVersion"), ex.getMessage());
        assertTrue(ex.getMessage().contains("\"21\""), ex.getMessage());
        assertTrue(ex.getMessage().contains(expectedValueInMessage), ex.getMessage());
    }
}
