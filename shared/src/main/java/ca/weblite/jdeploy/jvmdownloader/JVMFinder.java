package ca.weblite.jdeploy.jvmdownloader;

import ca.weblite.jdeploy.app.JavaRuntimeVersion;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

public class JVMFinder {

    private JVMDownloader downloader;

    private JVMKit kit;

    private boolean download;

    public JVMFinder(
            JVMKit jvmConfig,
            JVMDownloader downloader,
            boolean download
    ){
        this.kit = jvmConfig;
        this.downloader = downloader;
        this.download = download;
    }

    public File findJVM(
            String basePath,
            String version,
            String bundleType,
            boolean javafx,
            String overridePlatform,
            String overrideArch,
            String overrideBitness
    ) throws IOException {
        return findJVM(basePath, version, bundleType, javafx, overridePlatform, overrideArch, overrideBitness, null);
    }

    /**
     * Finds (and if allowed, downloads) a JVM of the given major version.
     *
     * @param minJavaVersion the oldest acceptable runtime version ({@code jdeploy.minJavaVersion}), or
     *                       null/blank for no minimum. When set, cached JVMs are selected by the version in their
     *                       {@code release} file, and when none satisfies it, the latest build of the major is
     *                       downloaded into a new versioned entry ({@code <versionStr>-<version>.<ext>}). If the
     *                       result still does not satisfy the minimum, an IOException is thrown.
     *                       See rfc/min-java-version.md.
     */
    public File findJVM(
            String basePath,
            String version,
            String bundleType,
            boolean javafx,
            String overridePlatform,
            String overrideArch,
            String overrideBitness,
            String minJavaVersion
    ) throws IOException {
        String versionStr = bundleType + version + (javafx ? "fx" : "");
        File basedir = kit.getJVMParentDir(
                basePath,
                version,
                bundleType,
                javafx,
                overridePlatform,
                overrideArch,
                overrideBitness
        );

        if (minJavaVersion != null && !minJavaVersion.trim().isEmpty()) {
            return findJVMWithMinimum(
                    basedir,
                    versionStr,
                    minJavaVersion.trim(),
                    version,
                    bundleType,
                    javafx,
                    overridePlatform,
                    overrideArch,
                    overrideBitness
            );
        }

        if (!basedir.exists() && download) {
            downloader.downloadJVM(
                    basePath,
                    version,
                    bundleType,
                    javafx,
                    overridePlatform,
                    overrideArch,
                    overrideBitness
            );

        }

        File found = findFirstCandidate(basedir, versionStr);
        if (found != null) {
            return found;
        }

        if (download) {
            downloader.downloadJVM(
                    basePath,
                    version,
                    bundleType,
                    javafx,
                    overridePlatform,
                    overrideArch,
                    overrideBitness
            );
        }

        found = findFirstCandidate(basedir, versionStr);
        if (found != null) {
            return found;
        }

        throw new IOException("Failed to find JVM");
    }

    /**
     * Whether a cache entry name belongs to {@code versionStr} (e.g. "jre27fx"): the legacy entry
     * ({@code jre27fx} or {@code jre27fx.<ext>}) or a versioned one ({@code jre27fx-<version>[.<ext>]}).
     * A bare prefix match is not enough: "jre2" must not match "jre27.zip".
     */
    static boolean isCandidateName(String name, String versionStr) {
        return name.equals(versionStr)
                || name.startsWith(versionStr + ".")
                || name.startsWith(versionStr + "-");
    }

    private static boolean isLegacyName(String name, String versionStr) {
        return name.equals(versionStr) || name.startsWith(versionStr + ".");
    }

    private static List<File> listCandidates(File basedir, String versionStr) {
        List<File> out = new ArrayList<>();
        if (!basedir.isDirectory()) {
            return out;
        }
        File[] children = basedir.listFiles();
        if (children == null) {
            return out;
        }
        Arrays.sort(children);
        for (File child : children) {
            if (isCandidateName(child.getName(), versionStr)) {
                out.add(child);
            }
        }
        return out;
    }

    /**
     * Without a minimum: the legacy entry (what jDeploy has always used) first, else any versioned entry
     * of the same major (any runtime of the major is valid).
     */
    private static File findFirstCandidate(File basedir, String versionStr) {
        List<File> candidates = listCandidates(basedir, versionStr);
        for (File child : candidates) {
            if (isLegacyName(child.getName(), versionStr)) {
                return child;
            }
        }
        File best = null;
        String bestVersion = null;
        for (File child : candidates) {
            String v = JavaRuntimeVersion.readVersionFromRuntime(child);
            if (best == null || JavaRuntimeVersion.compare(v, bestVersion) > 0) {
                best = child;
                bestVersion = v;
            }
        }
        return best;
    }

    /**
     * The newest cached entry that satisfies {@code minimum} by its release-file version, or null.
     * Entries without a readable release file have an unknown version and never satisfy a minimum.
     */
    static File findBestSatisfying(File basedir, String versionStr, JavaRuntimeVersion minimum) {
        File best = null;
        JavaRuntimeVersion bestVersion = null;
        for (File child : listCandidates(basedir, versionStr)) {
            JavaRuntimeVersion v = JavaRuntimeVersion.parse(JavaRuntimeVersion.readVersionFromRuntime(child));
            if (v == null || !v.satisfies(minimum)) {
                continue;
            }
            if (bestVersion == null || v.compareTo(bestVersion) > 0) {
                best = child;
                bestVersion = v;
            }
        }
        return best;
    }

    private File findJVMWithMinimum(
            File basedir,
            String versionStr,
            String minJavaVersion,
            String version,
            String bundleType,
            boolean javafx,
            String overridePlatform,
            String overrideArch,
            String overrideBitness
    ) throws IOException {
        JavaRuntimeVersion minimum = JavaRuntimeVersion.parse(minJavaVersion);
        if (minimum == null) {
            throw new IOException("Invalid minJavaVersion \"" + minJavaVersion + "\"");
        }

        File cached = findBestSatisfying(basedir, versionStr, minimum);
        if (cached != null) {
            return cached;
        }

        if (!download) {
            throw new IOException("No cached " + versionStr + " JVM in " + basedir
                    + " satisfies minJavaVersion " + minJavaVersion + ", and downloading is disabled.");
        }

        // Download into a staging name in the same directory (same filesystem), then rename it to a
        // versioned name so the legacy entry is never overwritten.
        String stem = ".staging-" + UUID.randomUUID() + "-" + versionStr;
        File downloaded;
        try {
            downloaded = downloader.downloadLatestJVMTo(
                    basedir,
                    stem,
                    version,
                    bundleType,
                    javafx,
                    overridePlatform,
                    overrideArch,
                    overrideBitness
            );
        } catch (IOException ex) {
            deleteStaging(basedir, stem);
            throw new IOException("bundleJVM: no cached " + versionStr + " JVM satisfies minJavaVersion "
                    + minJavaVersion + ", and downloading the latest Java " + version + " failed: "
                    + ex.getMessage(), ex);
        }
        if (downloaded == null || !downloaded.exists()) {
            throw new IOException("bundleJVM: no cached " + versionStr + " JVM satisfies minJavaVersion "
                    + minJavaVersion + ", and downloading the latest Java " + version + " failed.");
        }

        String downloadedVersionStr = JavaRuntimeVersion.readVersionFromRuntime(downloaded);
        JavaRuntimeVersion downloadedVersion = JavaRuntimeVersion.parse(downloadedVersionStr);
        if (downloadedVersion == null) {
            Files.deleteIfExists(downloaded.toPath());
            throw new IOException("bundleJVM: the downloaded Java " + version
                    + " runtime has no readable release file, so it cannot be checked against minJavaVersion "
                    + minJavaVersion + ".");
        }

        String ext = downloaded.getName().substring(stem.length()); // ".zip", ".tar.gz", or ""
        File target = new File(basedir, versionStr + "-" + downloadedVersion.toDottedString() + ext);
        if (target.exists()) {
            // Same version already cached (e.g. it was unreadable before, or a concurrent build): keep it.
            Files.deleteIfExists(downloaded.toPath());
            if (JavaRuntimeVersion.parse(JavaRuntimeVersion.readVersionFromRuntime(target)) == null) {
                throw new IOException("bundleJVM: " + target + " exists but has no readable release file.");
            }
        } else {
            Files.move(downloaded.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE);
        }

        if (!downloadedVersion.satisfies(minimum)) {
            throw new IOException("bundleJVM: jdeploy.minJavaVersion is " + minJavaVersion
                    + " but the latest available Java " + version + " runtime is " + downloadedVersionStr
                    + ". Lower minJavaVersion, or wait until the provider publishes a newer build.");
        }
        return target;
    }

    private static void deleteStaging(File basedir, String stem) {
        File[] children = basedir.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            if (child.getName().startsWith(stem) && child.isFile()) {
                child.delete();
            }
        }
    }
}
