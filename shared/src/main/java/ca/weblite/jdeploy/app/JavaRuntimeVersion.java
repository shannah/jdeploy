package ca.weblite.jdeploy.app;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * A Java runtime version, parsed and compared as specified in
 * {@code rfc/min-java-version.md} ("Version parsing and comparison"). The same rules are implemented
 * in the {@code jdeploy.js} shim and in the native launcher (client4jgo); keep them identical.
 *
 * <ul>
 *     <li>Legacy Java 8: {@code 1.8.0_NNN} -> [8, 0, NNN]; {@code 1.8.0} -> [8, 0]; {@code 1.8} -> [8];
 *     {@code 8uNNN} -> [8, 0, NNN]. Generally {@code 1.N...} treats N as the feature version.</li>
 *     <li>Otherwise JEP 322: the leading {@code \d+(\.\d+)*}, then an optional {@code +NN} build.
 *     Any other suffix ({@code -ea}, {@code -LTS}, vendor text after the build) is ignored.</li>
 *     <li>Comparison is component-wise with zero padding ({@code 27 == 27.0 == 27.0.0}); when equal and
 *     both have a build, the higher build is newer; a missing build compares equal.</li>
 * </ul>
 */
public final class JavaRuntimeVersion implements Comparable<JavaRuntimeVersion> {

    private static final Pattern LEGACY_ONE_DOT = Pattern.compile("^1\\.(\\d+(?:\\.\\d+)*)(?:_(\\d+))?");
    private static final Pattern LEGACY_U = Pattern.compile("^(\\d+)u(\\d+)");
    private static final Pattern JEP322 = Pattern.compile("^(\\d+(?:\\.\\d+)*)(?:\\+(\\d+))?");

    private final List<Long> components;
    private final Long build;

    private JavaRuntimeVersion(List<Long> components, Long build) {
        this.components = Collections.unmodifiableList(components);
        this.build = build;
    }

    /**
     * Parses a version string. Returns null when the string has no leading version number.
     */
    public static JavaRuntimeVersion parse(String version) {
        if (version == null) {
            return null;
        }
        String s = stripQuotes(version.trim()).trim();
        if (s.isEmpty()) {
            return null;
        }
        try {
            Matcher m = LEGACY_ONE_DOT.matcher(s);
            if (m.find()) {
                List<Long> parts = splitComponents(m.group(1));
                if (m.group(2) != null) {
                    parts.add(Long.parseLong(m.group(2)));
                }
                return new JavaRuntimeVersion(parts, null);
            }
            m = LEGACY_U.matcher(s);
            if (m.find()) {
                List<Long> parts = new ArrayList<>();
                parts.add(Long.parseLong(m.group(1)));
                parts.add(0L);
                parts.add(Long.parseLong(m.group(2)));
                return new JavaRuntimeVersion(parts, null);
            }
            m = JEP322.matcher(s);
            if (m.find()) {
                List<Long> parts = splitComponents(m.group(1));
                Long build = m.group(2) != null ? Long.parseLong(m.group(2)) : null;
                return new JavaRuntimeVersion(parts, build);
            }
        } catch (NumberFormatException ex) {
            // A component too large for a long: treat as unparseable.
            return null;
        }
        return null;
    }

    private static List<Long> splitComponents(String dotted) {
        List<Long> out = new ArrayList<>();
        for (String part : dotted.split("\\.")) {
            out.add(Long.parseLong(part));
        }
        return out;
    }

    private static String stripQuotes(String s) {
        if (s.length() >= 2) {
            char first = s.charAt(0);
            char last = s.charAt(s.length() - 1);
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                return s.substring(1, s.length() - 1);
            }
        }
        return s;
    }

    /** The feature (major) version, e.g. 27 for "27.0.1" and 8 for "1.8.0_402". */
    public long getFeature() {
        return components.get(0);
    }

    public List<Long> getComponents() {
        return components;
    }

    /** The build number after {@code +}, or null when there is none. */
    public Long getBuild() {
        return build;
    }

    @Override
    public int compareTo(JavaRuntimeVersion o) {
        int n = Math.max(components.size(), o.components.size());
        for (int i = 0; i < n; i++) {
            long a = i < components.size() ? components.get(i) : 0L;
            long b = i < o.components.size() ? o.components.get(i) : 0L;
            if (a != b) {
                return a < b ? -1 : 1;
            }
        }
        if (build != null && o.build != null) {
            return Long.compare(build, o.build);
        }
        return 0;
    }

    /**
     * "Satisfies minimum": same feature version and not older than {@code minimum}.
     */
    public boolean satisfies(JavaRuntimeVersion minimum) {
        return minimum != null
                && getFeature() == minimum.getFeature()
                && compareTo(minimum) >= 0;
    }

    /**
     * Static form of {@link #satisfies(JavaRuntimeVersion)} on strings. An unparseable (unknown) runtime
     * version never satisfies a minimum.
     */
    public static boolean satisfiesMinimum(String runtimeVersion, String minimumVersion) {
        JavaRuntimeVersion runtime = parse(runtimeVersion);
        JavaRuntimeVersion minimum = parse(minimumVersion);
        return runtime != null && minimum != null && runtime.satisfies(minimum);
    }

    /**
     * Compares two version strings with the RFC rules. Unparseable versions sort before parseable ones.
     */
    public static int compare(String v1, String v2) {
        JavaRuntimeVersion a = parse(v1);
        JavaRuntimeVersion b = parse(v2);
        if (a == null || b == null) {
            return a == b ? 0 : (a == null ? -1 : 1);
        }
        return a.compareTo(b);
    }

    /** Dotted components without the build, e.g. "27.0.1.1". Used for versioned directory names. */
    public String toDottedString() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < components.size(); i++) {
            if (i > 0) {
                sb.append('.');
            }
            sb.append(components.get(i));
        }
        return sb.toString();
    }

    @Override
    public String toString() {
        return build == null ? toDottedString() : toDottedString() + "+" + build;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof JavaRuntimeVersion && compareTo((JavaRuntimeVersion) o) == 0;
    }

    @Override
    public int hashCode() {
        // Must be consistent with equals (zero padding; builds only compared when both present).
        int end = components.size();
        while (end > 1 && components.get(end - 1) == 0L) {
            end--;
        }
        return components.subList(0, end).hashCode();
    }

    // ------------------------------------------------------------------------------------------
    // release files
    // ------------------------------------------------------------------------------------------

    /**
     * Reads the runtime version from the contents of a {@code release} file: {@code JAVA_RUNTIME_VERSION}
     * when present, else {@code JAVA_VERSION}. Never {@code IMPLEMENTOR_VERSION}. Returns null when neither
     * key is present.
     */
    public static String readVersionFromReleaseContent(String content) {
        if (content == null) {
            return null;
        }
        String javaVersion = null;
        String runtimeVersion = null;
        try (BufferedReader reader = new BufferedReader(new StringReader(content))) {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                int eq = line.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                String key = line.substring(0, eq).trim();
                String value = stripQuotes(line.substring(eq + 1).trim()).trim();
                if ("JAVA_RUNTIME_VERSION".equals(key)) {
                    runtimeVersion = value;
                } else if ("JAVA_VERSION".equals(key)) {
                    javaVersion = value;
                }
            }
        } catch (IOException ex) {
            return null;
        }
        if (runtimeVersion != null && !runtimeVersion.isEmpty()) {
            return runtimeVersion;
        }
        if (javaVersion != null && !javaVersion.isEmpty()) {
            return javaVersion;
        }
        return null;
    }

    /**
     * Reads the version of a Java home ({@code <home>/release}, or {@code <home>/Contents/Home/release} on
     * macOS). Returns null when no readable release file is found.
     */
    public static String readVersionFromJavaHome(File javaHome) {
        if (javaHome == null) {
            return null;
        }
        File[] candidates = {
                new File(javaHome, "release"),
                new File(javaHome, "Contents" + File.separator + "Home" + File.separator + "release")
        };
        for (File f : candidates) {
            if (f.isFile()) {
                try {
                    String v = readVersionFromReleaseContent(readFile(f));
                    if (v != null) {
                        return v;
                    }
                } catch (IOException ignored) {
                    // unreadable: unknown
                }
            }
        }
        return null;
    }

    private static final int MAX_RELEASE_DEPTH = 5;

    /**
     * Reads the version of a runtime that may be a Java home, a directory wrapping one (e.g. an extracted
     * Zulu archive: {@code zulu27.../zulu-27.jre/Contents/Home/release}), or a {@code .zip} / {@code .tar.gz}
     * archive of one. The shallowest {@code release} file wins. Returns null when none is readable.
     */
    public static String readVersionFromRuntime(File runtime) {
        if (runtime == null || !runtime.exists()) {
            return null;
        }
        try {
            if (runtime.isDirectory()) {
                return readVersionFromDirectory(runtime, 0);
            }
            String name = runtime.getName().toLowerCase();
            if (name.endsWith(".zip")) {
                return readVersionFromZip(runtime);
            }
            if (name.endsWith(".tar.gz") || name.endsWith(".tgz")) {
                return readVersionFromTarGz(runtime);
            }
        } catch (IOException ex) {
            return null;
        }
        return null;
    }

    private static String readVersionFromDirectory(File dir, int depth) throws IOException {
        // Breadth-first so that the shallowest release file wins.
        List<File> level = new ArrayList<>();
        level.add(dir);
        for (int d = depth; d <= MAX_RELEASE_DEPTH && !level.isEmpty(); d++) {
            List<File> next = new ArrayList<>();
            for (File f : level) {
                File release = new File(f, "release");
                if (release.isFile()) {
                    String v = readVersionFromReleaseContent(readFile(release));
                    if (v != null) {
                        return v;
                    }
                }
                File[] children = f.listFiles();
                if (children != null) {
                    java.util.Arrays.sort(children);
                    for (File c : children) {
                        if (c.isDirectory()) {
                            next.add(c);
                        }
                    }
                }
            }
            level = next;
        }
        return null;
    }

    private static boolean isReleaseEntry(String entryName) {
        String n = entryName.replace('\\', '/');
        while (n.startsWith("./")) {
            n = n.substring(2);
        }
        return n.equals("release") || n.endsWith("/release");
    }

    private static int depthOf(String entryName) {
        String n = entryName.replace('\\', '/');
        int depth = 0;
        for (int i = 0; i < n.length(); i++) {
            if (n.charAt(i) == '/') {
                depth++;
            }
        }
        return depth;
    }

    private static String readVersionFromZip(File zip) throws IOException {
        try (ZipFile zf = new ZipFile(zip)) {
            ZipEntry best = null;
            Enumeration<? extends ZipEntry> entries = zf.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                if (e.isDirectory() || !isReleaseEntry(e.getName()) || depthOf(e.getName()) > MAX_RELEASE_DEPTH) {
                    continue;
                }
                if (best == null || depthOf(e.getName()) < depthOf(best.getName())) {
                    best = e;
                }
            }
            if (best == null) {
                return null;
            }
            try (InputStream in = zf.getInputStream(best)) {
                return readVersionFromReleaseContent(readStream(in));
            }
        }
    }

    private static String readVersionFromTarGz(File tgz) throws IOException {
        String bestContent = null;
        int bestDepth = Integer.MAX_VALUE;
        try (InputStream fin = new BufferedInputStream(new FileInputStream(tgz));
             TarArchiveInputStream tin = new TarArchiveInputStream(new GzipCompressorInputStream(fin))) {
            TarArchiveEntry e;
            while ((e = tin.getNextTarEntry()) != null) {
                if (!e.isFile() || !isReleaseEntry(e.getName())) {
                    continue;
                }
                int depth = depthOf(e.getName());
                if (depth > MAX_RELEASE_DEPTH || depth >= bestDepth) {
                    continue;
                }
                bestContent = readStream(tin);
                bestDepth = depth;
            }
        }
        return bestContent == null ? null : readVersionFromReleaseContent(bestContent);
    }

    private static String readFile(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            return readStream(in);
        }
    }

    private static String readStream(InputStream in) throws IOException {
        // release files are tiny; cap the read to guard against a mis-identified large entry.
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        int total = 0;
        while ((n = in.read(buf)) != -1) {
            total += n;
            if (total > 1024 * 1024) {
                throw new IOException("release file too large");
            }
            out.write(buf, 0, n);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
