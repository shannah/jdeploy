package ca.weblite.jdeploy.cli.nodelauncher;

import org.apache.commons.io.FileUtils;
import org.apache.commons.io.IOUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Runs the jdeploy.js shim under node against fake cached runtimes to check minJavaVersion handling
 * (rfc/min-java-version.md). The modules the shim requires are stubbed: node-fetch records that it was
 * called and fails (so no test touches the network), and shelljs/global provides the {@code env} and
 * {@code exec} globals the shim uses, on top of child_process.
 *
 * Skipped when node is unavailable, and on Windows.
 */
class JDeployJsMinJavaVersionTest {

    @TempDir
    File tmp;

    private String template;
    private File stubModules;
    private File jdeployHome;
    private File fetchMarker;
    private String fakeDownloadVersion;

    @BeforeEach
    void setUp() throws Exception {
        assumeTrue(!System.getProperty("os.name").toLowerCase().contains("win"), "POSIX only");
        assumeTrue(commandWorks("node", "--version"), "node is not available");

        try (InputStream in = getClass().getResourceAsStream("/ca/weblite/jdeploy/jdeploy.js")) {
            template = IOUtils.toString(in, StandardCharsets.UTF_8);
        }

        stubModules = new File(tmp, "stubs/node_modules");
        fetchMarker = new File(tmp, "fetch-called");
        write(new File(stubModules, "node-fetch/index.js"),
                "module.exports = function(url) {\n" +
                "  require('fs').writeFileSync(process.env.FETCH_MARKER, String(url));\n" +
                "  if (!process.env.FAKE_DOWNLOAD_VERSION) {\n" +
                "    return Promise.reject(new Error('offline (test stub)'));\n" +
                "  }\n" +
                "  const body = require('stream').Readable.from([Buffer.from('fake archive')]);\n" +
                "  return Promise.resolve({ok: true, status: 200, statusText: 'OK', body: body});\n" +
                "};\n");
        write(new File(stubModules, "yauzl/index.js"), "module.exports = {};\n");
        // tar.x "extracts" a fake runtime whose release file reports FAKE_DOWNLOAD_VERSION.
        write(new File(stubModules, "tar/index.js"),
                "const fs = require('fs'), path = require('path');\n" +
                "module.exports = {x: function(opts) {\n" +
                "  const home = path.join(opts.cwd, 'zulu-C');\n" +
                "  fs.mkdirSync(path.join(home, 'bin'), {recursive: true});\n" +
                "  fs.writeFileSync(path.join(home, 'release'), 'JAVA_VERSION=\"' + process.env.FAKE_DOWNLOAD_VERSION + '\"\\n');\n" +
                "  fs.writeFileSync(path.join(home, 'bin', 'java'), '#!/bin/sh\\necho RAN-C\\n', {mode: 0o755});\n" +
                "  return Promise.resolve();\n" +
                "}};\n");
        write(new File(stubModules, "shelljs/global.js"),
                "const cp = require('child_process');\n" +
                "global.env = process.env;\n" +
                "global.exec = function(cmd, opts) {\n" +
                "  opts = opts || {};\n" +
                "  if (opts.async) {\n" +
                "    return cp.spawn(cmd, {shell: true, stdio: ['pipe', 'inherit', 'inherit']});\n" +
                "  }\n" +
                "  const r = cp.spawnSync(cmd, {shell: true, encoding: 'utf-8'});\n" +
                "  return {code: r.status, stdout: r.stdout, stderr: r.stderr};\n" +
                "};\n");
        jdeployHome = new File(tmp, "home");
    }

    // ------------------------------------------------------------------ pure functions

    @Test
    void parseAndCompareMatchJavaRules() throws Exception {
        int start = template.indexOf("function parseRuntimeVersion(");
        int end = template.indexOf("// Reads the parsed version of a Java home");
        assertTrue(start > 0 && end > start);
        String functions = template.substring(start, end);
        String js = functions +
                "var assert = require('assert');\n" +
                "function p(s) { var v = parseRuntimeVersion(s); return v ? v.parts.join('.') + (v.build !== null ? '+' + v.build : '') : null; }\n" +
                "function c(a, b) { return compareRuntimeVersions(parseRuntimeVersion(a), parseRuntimeVersion(b)); }\n" +
                "function s(a, b) { return satisfiesMinimumVersion(parseRuntimeVersion(a), parseRuntimeVersion(b)); }\n" +
                "assert.strictEqual(p('27'), '27');\n" +
                "assert.strictEqual(p('27.0.1.1'), '27.0.1.1');\n" +
                "assert.strictEqual(p('21.0.5+11'), '21.0.5+11');\n" +
                "assert.strictEqual(p('21.0.5+11-LTS'), '21.0.5+11');\n" +
                "assert.strictEqual(p('27-ea'), '27');\n" +
                "assert.strictEqual(p('17.0.9-LTS'), '17.0.9');\n" +
                "assert.strictEqual(p('1.8.0_402'), '8.0.402');\n" +
                "assert.strictEqual(p('1.8.0'), '8.0');\n" +
                "assert.strictEqual(p('1.8'), '8');\n" +
                "assert.strictEqual(p('8u402'), '8.0.402');\n" +
                "assert.strictEqual(p('\"27.0.1\"'), '27.0.1');\n" +
                "assert.strictEqual(p(' 27.0.1 '), '27.0.1');\n" +
                "assert.strictEqual(p('abc'), null);\n" +
                "assert.strictEqual(p(''), null);\n" +
                "assert.strictEqual(c('27', '27.0.0'), 0);\n" +
                "assert.strictEqual(c('1.8.0_402', '8u402'), 0);\n" +
                "assert.strictEqual(c('27.0.10', '27.0.9'), 1);\n" +
                "assert.strictEqual(c('21.0.5+11', '21.0.5+7'), 1);\n" +
                "assert.strictEqual(c('21.0.5+11', '21.0.5'), 0);\n" +
                "assert.strictEqual(s('27.0.1.1', '27.0.1'), true);\n" +
                "assert.strictEqual(s('27', '27.0.1'), false);\n" +
                "assert.strictEqual(s('28', '27.0.1'), false);\n" +
                "assert.strictEqual(s(null, '27'), false);\n" +
                "assert.strictEqual(readVersionFromReleaseContent('JAVA_VERSION=\"27.0.1\"\\nJAVA_RUNTIME_VERSION=\"27.0.1.1+3\"\\n'), '27.0.1.1+3');\n" +
                "assert.strictEqual(readVersionFromReleaseContent('JAVA_VERSION=\"1.8.0_402\"\\r\\nIMPLEMENTOR_VERSION=\"8.76\"\\r\\n'), '1.8.0_402');\n" +
                "assert.strictEqual(readVersionFromReleaseContent('IMPLEMENTOR_VERSION=\"27.30.201\"\\n'), null);\n" +
                "console.log('JS-OK');\n";
        File script = new File(tmp, "fns.js");
        write(script, js);
        Result r = runNode(script, null);
        assertEquals(0, r.exitCode, r.output);
        assertTrue(r.output.contains("JS-OK"), r.output);
    }

    // ------------------------------------------------------------------ shim end to end

    @Test
    void picksVersionedRuntimeThatSatisfiesMinimumWithoutNetwork() throws Exception {
        fakeRuntime("jre", "21.0.1", "A");
        fakeRuntime("jre-21.0.5", "21.0.5", "B");

        Result r = runShim("21.0.3");

        assertEquals(0, r.exitCode, r.output);
        assertTrue(r.output.contains("RAN-B"), r.output);
        assertFalse(fetchMarker.exists(), "no download expected");
    }

    @Test
    void legacyRuntimeIsUsedWhenItSatisfiesMinimum() throws Exception {
        fakeRuntime("jre", "21.0.5", "A");

        Result r = runShim("21.0.5");

        assertEquals(0, r.exitCode, r.output);
        assertTrue(r.output.contains("RAN-A"), r.output);
        assertFalse(fetchMarker.exists(), "no download expected");
    }

    @Test
    void tooOldRuntimeTriggersDownloadAndFallsBackWithWarning() throws Exception {
        fakeRuntime("jre", "21.0.1", "A");

        Result r = runShim("21.0.3");

        assertTrue(fetchMarker.exists(), "a download of the latest of the major is attempted");
        String url = FileUtils.readFileToString(fetchMarker, StandardCharsets.UTF_8);
        assertTrue(url.contains("java_version=21&"), url);
        assertEquals(0, r.exitCode, r.output);
        assertTrue(r.output.contains("Warning"), r.output);
        assertTrue(r.output.contains("RAN-A"), "still runs on the best installed runtime: " + r.output);
        // No staging or versioned directory is left behind after a failed download.
        assertArrayEquals(new String[]{"jre"}, new File(jdeployHome, "jre/21").list());
    }

    @Test
    void downloadsLatestIntoNewVersionedDirectory() throws Exception {
        assumeTrue(System.getProperty("os.name").toLowerCase().contains("linux"), "tar.gz path (Linux)");
        fakeRuntime("jre", "21.0.1", "A");
        fakeDownloadVersion = "21.0.6";

        Result r = runShim("21.0.3");

        assertEquals(0, r.exitCode, r.output);
        assertTrue(r.output.contains("RAN-C"), r.output);
        assertFalse(r.output.contains("Warning"), r.output);
        // A new versioned sibling; the legacy directory is untouched, and no staging directory remains.
        String[] entries = new File(jdeployHome, "jre/21").list();
        java.util.Arrays.sort(entries);
        assertArrayEquals(new String[]{"jre", "jre-21.0.6"}, entries);
        assertTrue(new File(jdeployHome, "jre/21/jre/zulu-A/release").isFile());

        // The next launch selects it without the network.
        fetchMarker.delete();
        fakeDownloadVersion = null;
        r = runShim("21.0.3");
        assertTrue(r.output.contains("RAN-C"), r.output);
        assertFalse(fetchMarker.exists());
    }

    @Test
    void warnsButRunsWhenLatestIsStillTooOld() throws Exception {
        assumeTrue(System.getProperty("os.name").toLowerCase().contains("linux"), "tar.gz path (Linux)");
        fakeRuntime("jre", "21.0.1", "A");
        fakeDownloadVersion = "21.0.2";

        Result r = runShim("21.0.3");

        assertEquals(0, r.exitCode, r.output);
        assertTrue(r.output.contains("Warning"), r.output);
        assertTrue(r.output.contains("RAN-C"), "runs on the newest runtime: " + r.output);
        assertTrue(new File(jdeployHome, "jre/21/jre-21.0.2").isDirectory());
    }

    @Test
    void withoutMinimumBehaviorIsUnchanged() throws Exception {
        // The legacy shim uses the first directory of jre/21/jre, even when a newer versioned one exists.
        fakeRuntime("jre", "21.0.1", "A");
        fakeRuntime("jre-21.0.5", "21.0.5", "B");

        Result r = runShim("");

        assertEquals(0, r.exitCode, r.output);
        assertTrue(r.output.contains("RAN-A"), r.output);
        assertFalse(fetchMarker.exists());
    }

    // ------------------------------------------------------------------ helpers

    private void fakeRuntime(String entry, String version, String id) throws IOException {
        File dir = new File(jdeployHome, "jre/21/" + entry + "/zulu-" + id);
        File home = isMac() ? new File(dir, "Contents/Home") : dir;
        write(new File(home, "release"), "JAVA_VERSION=\"" + version + "\"\n");
        File java = new File(home, "bin/java");
        write(java,
                "#!/bin/sh\n" +
                "if [ \"$1\" = \"-version\" ]; then echo 'openjdk version \"" + version + "\" 2026-10-20' >&2; exit 0; fi\n" +
                "echo RAN-" + id + "\n");
        assertTrue(java.setExecutable(true));
    }

    private Result runShim(String minJavaVersion) throws Exception {
        String js = template
                .replace("{{JAR_NAME}}", "app.jar")
                .replace("{{JAVA_VERSION}}", "21")
                .replace("{{MIN_JAVA_VERSION}}", minJavaVersion)
                .replace("{{JAVAFX}}", "false")
                .replace("{{JDK}}", "false")
                .replace("{{PORT}}", "0")
                .replace("{{WAR_PATH}}", "")
                .replace("{{JAVA_ARGS}}", "[]");
        File script = new File(tmp, "app/jdeploy-bundle/jdeploy.js");
        write(script, js);
        return runNode(script, jdeployHome);
    }

    private Result runNode(File script, File home) throws Exception {
        ProcessBuilder pb = new ProcessBuilder("node", script.getAbsolutePath());
        pb.directory(tmp);
        pb.redirectErrorStream(true);
        pb.redirectInput(ProcessBuilder.Redirect.from(new File("/dev/null")));
        pb.environment().put("NODE_PATH", stubModules.getAbsolutePath());
        pb.environment().put("FETCH_MARKER", fetchMarker.getAbsolutePath());
        pb.environment().remove("JDEPLOY_JAVA_HOME_OVERRIDE");
        if (home != null) {
            pb.environment().put("JDEPLOY_HOME", home.getAbsolutePath());
        }
        pb.environment().remove("FAKE_DOWNLOAD_VERSION");
        if (fakeDownloadVersion != null) {
            pb.environment().put("FAKE_DOWNLOAD_VERSION", fakeDownloadVersion);
        }
        Process p = pb.start();
        String output;
        try (InputStream in = p.getInputStream()) {
            output = IOUtils.toString(in, StandardCharsets.UTF_8);
        }
        if (!p.waitFor(60, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            fail("node timed out: " + output);
        }
        return new Result(p.exitValue(), output);
    }

    private static boolean commandWorks(String... cmd) {
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            IOUtils.toString(p.getInputStream(), StandardCharsets.UTF_8);
            return p.waitFor(30, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isMac() {
        return System.getProperty("os.name").toLowerCase().contains("mac");
    }

    private static void write(File f, String content) throws IOException {
        FileUtils.write(f, content, StandardCharsets.UTF_8);
    }

    private static final class Result {
        final int exitCode;
        final String output;

        Result(int exitCode, String output) {
            this.exitCode = exitCode;
            this.output = output;
        }
    }
}
