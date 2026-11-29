package ca.weblite.jdeploy.app;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class JavaRuntimeVersionTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "27|27",
            "27.0.1|27.0.1",
            "27.0.1.1|27.0.1.1",
            "21.0.5+11|21.0.5+11",
            "21.0.5+11-LTS|21.0.5+11",
            "21.0.5+7-LTS|21.0.5+7",
            "27-ea|27",
            "27.0.1-ea+5|27.0.1",
            "21.0.2-internal|21.0.2",
            "17.0.9-LTS|17.0.9",
            "1.8.0_402|8.0.402",
            "1.8.0_402-b06|8.0.402",
            "1.8.0|8.0",
            "1.8|8",
            "8u402|8.0.402",
            "'\"27.0.1\"'|27.0.1",
            "'  27.0.1  '|27.0.1",
    })
    void parses(String input, String expected) {
        JavaRuntimeVersion v = JavaRuntimeVersion.parse(input);
        assertNotNull(v, input);
        assertEquals(expected, v.toString());
    }

    @Test
    void legacyComponents() {
        assertEquals(Arrays.asList(8L, 0L, 402L), JavaRuntimeVersion.parse("1.8.0_402").getComponents());
        assertEquals(Arrays.asList(8L, 0L, 402L), JavaRuntimeVersion.parse("8u402").getComponents());
        assertEquals(8L, JavaRuntimeVersion.parse("1.8").getFeature());
        assertEquals(7L, JavaRuntimeVersion.parse("1.7.0_80").getFeature());
    }

    @Test
    void unparseable() {
        assertNull(JavaRuntimeVersion.parse(null));
        assertNull(JavaRuntimeVersion.parse(""));
        assertNull(JavaRuntimeVersion.parse("   "));
        assertNull(JavaRuntimeVersion.parse("abc"));
        assertNull(JavaRuntimeVersion.parse("v27"));
        assertNull(JavaRuntimeVersion.parse("99999999999999999999"));
    }

    @Test
    void paddingEquality() {
        assertEquals(0, JavaRuntimeVersion.compare("27", "27.0"));
        assertEquals(0, JavaRuntimeVersion.compare("27", "27.0.0"));
        assertEquals(0, JavaRuntimeVersion.compare("27.0", "27.0.0.0"));
        assertEquals(JavaRuntimeVersion.parse("27"), JavaRuntimeVersion.parse("27.0.0"));
        assertEquals(JavaRuntimeVersion.parse("27").hashCode(), JavaRuntimeVersion.parse("27.0.0").hashCode());
        assertEquals(0, JavaRuntimeVersion.compare("1.8.0_402", "8u402"));
        assertEquals(0, JavaRuntimeVersion.compare("1.8.0", "8"));
    }

    @Test
    void ordering() {
        assertTrue(JavaRuntimeVersion.compare("27.0.1", "27") > 0);
        assertTrue(JavaRuntimeVersion.compare("27.0.1.1", "27.0.1") > 0);
        assertTrue(JavaRuntimeVersion.compare("27.0.10", "27.0.9") > 0);
        assertTrue(JavaRuntimeVersion.compare("28", "27.9.9") > 0);
        assertTrue(JavaRuntimeVersion.compare("1.8.0_402", "1.8.0_392") > 0);
        assertTrue(JavaRuntimeVersion.compare("8u402", "1.8.0_392") > 0);
    }

    @Test
    void builds() {
        assertTrue(JavaRuntimeVersion.compare("21.0.5+11", "21.0.5+7") > 0);
        // A missing build compares equal.
        assertEquals(0, JavaRuntimeVersion.compare("21.0.5+11", "21.0.5"));
        assertEquals(0, JavaRuntimeVersion.compare("21.0.5", "21.0.5+11"));
        // Components win over builds.
        assertTrue(JavaRuntimeVersion.compare("21.0.6+1", "21.0.5+11") > 0);
        // -ea / -LTS suffixes are ignored.
        assertEquals(0, JavaRuntimeVersion.compare("21.0.5+11-LTS", "21.0.5+11"));
        assertEquals(0, JavaRuntimeVersion.compare("27-ea", "27"));
    }

    @Test
    void satisfiesMinimum() {
        assertTrue(JavaRuntimeVersion.satisfiesMinimum("27.0.1", "27.0.1"));
        assertTrue(JavaRuntimeVersion.satisfiesMinimum("27.0.1.1", "27.0.1"));
        assertTrue(JavaRuntimeVersion.satisfiesMinimum("27.0.1", "27"));
        assertFalse(JavaRuntimeVersion.satisfiesMinimum("27", "27.0.1"));
        assertFalse(JavaRuntimeVersion.satisfiesMinimum("27.0.0", "27.0.1"));
        // Never a different major, even a newer one.
        assertFalse(JavaRuntimeVersion.satisfiesMinimum("28", "27.0.1"));
        // Unknown never satisfies.
        assertFalse(JavaRuntimeVersion.satisfiesMinimum(null, "27"));
        assertFalse(JavaRuntimeVersion.satisfiesMinimum("garbage", "27"));
        // Legacy 8.
        assertTrue(JavaRuntimeVersion.satisfiesMinimum("1.8.0_402", "8u392"));
        assertFalse(JavaRuntimeVersion.satisfiesMinimum("1.8.0_382", "1.8.0_392"));
        // Builds.
        assertTrue(JavaRuntimeVersion.satisfiesMinimum("21.0.5+11", "21.0.5+7"));
        assertFalse(JavaRuntimeVersion.satisfiesMinimum("21.0.5+7", "21.0.5+11"));
        assertTrue(JavaRuntimeVersion.satisfiesMinimum("21.0.5", "21.0.5+11"));
    }

    // ---------------- release files ----------------

    private static final String ZULU_27_RELEASE =
            "IMPLEMENTOR=\"Azul Systems, Inc.\"\n" +
            "IMPLEMENTOR_VERSION=\"Zulu27.30+11-CA\"\n" +
            "JAVA_RUNTIME_VERSION=\"27.0.1.1+3\"\n" +
            "JAVA_VERSION=\"27.0.1\"\n" +
            "JAVA_VERSION_DATE=\"2026-10-20\"\n" +
            "MODULES=\"java.base\"\n";

    @Test
    void releasePrefersRuntimeVersion() {
        assertEquals("27.0.1.1+3", JavaRuntimeVersion.readVersionFromReleaseContent(ZULU_27_RELEASE));
    }

    @Test
    void releaseFallsBackToJavaVersion() {
        assertEquals("1.8.0_402", JavaRuntimeVersion.readVersionFromReleaseContent(
                "JAVA_VERSION=\"1.8.0_402\"\nIMPLEMENTOR_VERSION=\"8.76.0.17\"\r\nOS_NAME=\"Darwin\"\n"));
        assertEquals("21.0.5", JavaRuntimeVersion.readVersionFromReleaseContent("JAVA_VERSION=21.0.5\n"));
    }

    @Test
    void releaseNeverUsesImplementorVersion() {
        assertNull(JavaRuntimeVersion.readVersionFromReleaseContent("IMPLEMENTOR_VERSION=\"27.30.201\"\n"));
        assertNull(JavaRuntimeVersion.readVersionFromReleaseContent(""));
        assertNull(JavaRuntimeVersion.readVersionFromReleaseContent(null));
    }

    @Test
    void readsJavaHome(@TempDir Path tmp) throws IOException {
        File home = tmp.resolve("home").toFile();
        write(new File(home, "release"), "JAVA_VERSION=\"21.0.5\"\n");
        assertEquals("21.0.5", JavaRuntimeVersion.readVersionFromJavaHome(home));

        File macHome = tmp.resolve("zulu-27.jre").toFile();
        write(new File(macHome, "Contents/Home/release"), ZULU_27_RELEASE);
        assertEquals("27.0.1.1+3", JavaRuntimeVersion.readVersionFromJavaHome(macHome));

        assertNull(JavaRuntimeVersion.readVersionFromJavaHome(tmp.resolve("missing").toFile()));
    }

    @Test
    void readsWrappedDirectory(@TempDir Path tmp) throws IOException {
        File dir = tmp.resolve("jre27fx-27.0.1.1").toFile();
        write(new File(dir, "zulu27.30.11-ca-fx-jre27.0.1-macosx_aarch64/zulu-27.jre/Contents/Home/release"),
                ZULU_27_RELEASE);
        assertEquals("27.0.1.1+3", JavaRuntimeVersion.readVersionFromRuntime(dir));
    }

    @Test
    void readsZip(@TempDir Path tmp) throws IOException {
        File zip = tmp.resolve("jre27fx.zip").toFile();
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip))) {
            out.putNextEntry(new ZipEntry("zulu27-macosx_aarch64/"));
            out.closeEntry();
            // A deeper "release" file must not win over the java home's.
            out.putNextEntry(new ZipEntry("zulu27-macosx_aarch64/zulu-27.jre/Contents/Home/legal/x/release"));
            out.write("JAVA_VERSION=\"1\"\n".getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
            out.putNextEntry(new ZipEntry("zulu27-macosx_aarch64/zulu-27.jre/Contents/Home/release"));
            out.write(ZULU_27_RELEASE.getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        assertEquals("27.0.1.1+3", JavaRuntimeVersion.readVersionFromRuntime(zip));
    }

    @Test
    void readsTarGz(@TempDir Path tmp) throws IOException {
        File tgz = tmp.resolve("jre21.tar.gz").toFile();
        byte[] content = "JAVA_VERSION=\"21.0.5\"\n".getBytes(StandardCharsets.UTF_8);
        try (TarArchiveOutputStream out = new TarArchiveOutputStream(
                new GzipCompressorOutputStream(new FileOutputStream(tgz)))) {
            TarArchiveEntry e = new TarArchiveEntry("zulu21-linux_x64/release");
            e.setSize(content.length);
            out.putArchiveEntry(e);
            out.write(content);
            out.closeArchiveEntry();
        }
        assertEquals("21.0.5", JavaRuntimeVersion.readVersionFromRuntime(tgz));
    }

    @Test
    void unreadableRuntimeIsUnknown(@TempDir Path tmp) throws IOException {
        File notAZip = tmp.resolve("jre27.zip").toFile();
        write(notAZip, "not a zip");
        assertNull(JavaRuntimeVersion.readVersionFromRuntime(notAZip));
        File emptyDir = tmp.resolve("jre27").toFile();
        assertTrue(emptyDir.mkdirs());
        assertNull(JavaRuntimeVersion.readVersionFromRuntime(emptyDir));
    }

    static void write(File f, String content) throws IOException {
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), content.getBytes(StandardCharsets.UTF_8));
    }
}
