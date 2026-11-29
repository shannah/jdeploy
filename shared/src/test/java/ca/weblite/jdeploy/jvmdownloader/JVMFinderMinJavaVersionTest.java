package ca.weblite.jdeploy.jvmdownloader;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * JVMFinder selection among multiple versioned bundler JVMs (rfc/min-java-version.md).
 */
class JVMFinderMinJavaVersionTest {

    @TempDir
    Path tmp;

    private final JVMKit kit = new JVMKit();
    private FakeDownloader downloader;
    private File basedir;

    @BeforeEach
    void setUp() {
        downloader = new FakeDownloader();
        basedir = kit.getJVMParentDir(tmp.toString(), "27", "jre", true, "macos", "arm", "64");
    }

    private JVMFinder finder(boolean download) {
        return new JVMFinder(kit, downloader, download);
    }

    private File find(String min) throws IOException {
        return finder(true).findJVM(tmp.toString(), "27", "jre", true, "macos", "arm", "64", min);
    }

    @Test
    void picksNewestCachedThatSatisfiesMinimum() throws IOException {
        zip(new File(basedir, "jre27fx.zip"), "27");
        zip(new File(basedir, "jre27fx-27.0.1.zip"), "27.0.1");
        zip(new File(basedir, "jre27fx-27.0.2.zip"), "27.0.2");

        assertEquals("jre27fx-27.0.2.zip", find("27.0.1").getName());
        assertEquals(0, downloader.calls.size());
    }

    @Test
    void cachedLegacyEntrySatisfyingMinimumIsUsed() throws IOException {
        zip(new File(basedir, "jre27fx.zip"), "27.0.3");
        assertEquals("jre27fx.zip", find("27.0.1").getName());
        assertEquals(0, downloader.calls.size());
    }

    @Test
    void downloadsIntoVersionedEntryWhenCacheIsTooOld() throws IOException {
        File legacy = new File(basedir, "jre27fx.zip");
        zip(legacy, "27");
        byte[] legacyBytes = Files.readAllBytes(legacy.toPath());
        downloader.nextVersion = "27.0.1.1+3";

        File result = find("27.0.1");

        assertEquals("jre27fx-27.0.1.1.zip", result.getName());
        assertEquals(basedir, result.getParentFile());
        assertEquals(1, downloader.calls.size());
        // The legacy entry is untouched, and no staging file is left behind.
        assertArrayEquals(legacyBytes, Files.readAllBytes(legacy.toPath()));
        assertEquals(Arrays.asList("jre27fx-27.0.1.1.zip", "jre27fx.zip"), names(basedir));

        // A second build reuses the versioned entry without downloading.
        assertEquals("jre27fx-27.0.1.1.zip", find("27.0.1").getName());
        assertEquals(1, downloader.calls.size());
    }

    @Test
    void failsWhenLatestIsStillBelowMinimum() throws IOException {
        zip(new File(basedir, "jre27fx.zip"), "27");
        downloader.nextVersion = "27.0.1";

        IOException ex = assertThrows(IOException.class, () -> find("27.0.2"));
        assertTrue(ex.getMessage().contains("minJavaVersion is 27.0.2"), ex.getMessage());
        assertTrue(ex.getMessage().contains("27.0.1"), ex.getMessage());
    }

    @Test
    void failsWhenDownloadFails() throws IOException {
        zip(new File(basedir, "jre27fx.zip"), "27");
        downloader.nextVersion = null; // provider has nothing

        IOException ex = assertThrows(IOException.class, () -> find("27.0.2"));
        assertTrue(ex.getMessage().contains("27.0.2"), ex.getMessage());
    }

    @Test
    void unknownVersionNeverSatisfies() throws IOException {
        File unknown = new File(basedir, "jre27fx.zip");
        basedir.mkdirs();
        Files.write(unknown.toPath(), "not a zip".getBytes(StandardCharsets.UTF_8));
        downloader.nextVersion = "27.0.1";

        assertEquals("jre27fx-27.0.1.zip", find("27.0.1").getName());
        assertEquals(1, downloader.calls.size());
    }

    @Test
    void noDownloadWithoutPermission() throws IOException {
        zip(new File(basedir, "jre27fx.zip"), "27");
        assertThrows(IOException.class, () ->
                finder(false).findJVM(tmp.toString(), "27", "jre", true, "macos", "arm", "64", "27.0.1"));
        assertEquals(0, downloader.calls.size());
    }

    @Test
    void withoutMinimumLegacyEntryIsPreferred() throws IOException {
        zip(new File(basedir, "jre27fx.zip"), "27");
        zip(new File(basedir, "jre27fx-27.0.2.zip"), "27.0.2");

        File f = finder(true).findJVM(tmp.toString(), "27", "jre", true, "macos", "arm", "64");
        assertEquals("jre27fx.zip", f.getName());
        assertEquals(0, downloader.calls.size());

        // Blank minimum behaves like no minimum.
        assertEquals("jre27fx.zip", find("  ").getName());
    }

    @Test
    void withoutMinimumVersionedEntryIsUsedWhenItIsTheOnlyOne() throws IOException {
        zip(new File(basedir, "jre27fx-27.0.1.zip"), "27.0.1");
        zip(new File(basedir, "jre27fx-27.0.2.zip"), "27.0.2");
        File f = finder(false).findJVM(tmp.toString(), "27", "jre", true, "macos", "arm", "64");
        assertEquals("jre27fx-27.0.2.zip", f.getName());
    }

    @Test
    void prefixOfAnotherMajorIsNotMatched() throws IOException {
        // "jre2" must not pick up "jre27..." entries even if they share a directory.
        File dir2 = kit.getJVMParentDir(tmp.toString(), "2", "jre", false, "macos", "arm", "64");
        zip(new File(dir2, "jre27.zip"), "27");
        zip(new File(dir2, "jre27-27.0.1.zip"), "27.0.1");
        assertThrows(IOException.class, () ->
                finder(false).findJVM(tmp.toString(), "2", "jre", false, "macos", "arm", "64"));

        assertTrue(JVMFinder.isCandidateName("jre2", "jre2"));
        assertTrue(JVMFinder.isCandidateName("jre2.zip", "jre2"));
        assertTrue(JVMFinder.isCandidateName("jre2-2.0.1.tar.gz", "jre2"));
        assertFalse(JVMFinder.isCandidateName("jre27.zip", "jre2"));
        assertFalse(JVMFinder.isCandidateName("jre27-27.0.1.zip", "jre2"));
        assertFalse(JVMFinder.isCandidateName("jre27fx.zip", "jre27"));
        assertFalse(JVMFinder.isCandidateName(".staging-x-jre27.zip", "jre27"));
    }

    private static List<String> names(File dir) {
        String[] n = dir.list();
        Arrays.sort(n);
        return Arrays.asList(n);
    }

    static void zip(File f, String version) throws IOException {
        f.getParentFile().mkdirs();
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(f))) {
            out.putNextEntry(new ZipEntry("zulu-macosx_aarch64/zulu-27.jre/Contents/Home/release"));
            out.write(("JAVA_VERSION=\"" + version + "\"\n").getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
    }

    private static class FakeDownloader implements JVMDownloader {
        final List<String> calls = new ArrayList<>();
        String nextVersion = "27.0.1";

        @Override
        public void downloadJVM(String basePath, String version, String bundleType, boolean javafx,
                                String overridePlatform, String overrideArch, String overrideBitness) {
            fail("legacy download must not be used when a minimum is set");
        }

        @Override
        public File downloadLatestJVMTo(File destDir, String fileNameStem, String version, String bundleType,
                                        boolean javafx, String overridePlatform, String overrideArch,
                                        String overrideBitness) throws IOException {
            calls.add(version);
            if (nextVersion == null) {
                return null;
            }
            File f = new File(destDir, fileNameStem + ".zip");
            zip(f, nextVersion);
            return f;
        }
    }
}
