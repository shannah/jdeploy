package ca.weblite.jdeploy.publishing;

import ca.weblite.jdeploy.appbundler.BundlerSettings;
import ca.weblite.jdeploy.packaging.PackageService;
import ca.weblite.jdeploy.packaging.PackagingContext;
import ca.weblite.jdeploy.publishTargets.PublishTarget;
import ca.weblite.jdeploy.publishTargets.PublishTargetType;
import org.apache.commons.io.FileUtils;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * Publishing passes jdeploy.minJavaVersion and jdeploy.javaUpdatePolicy through unchanged
 * (rfc/min-java-version.md, package.json rule 5).
 */
class BasePublishDriverMinJavaVersionTest {

    @TempDir
    File projectDir;

    @Test
    void preparePassesFieldsThroughUnchanged() throws Exception {
        JSONObject jdeploy = new JSONObject();
        jdeploy.put("jar", "app.jar");
        jdeploy.put("javaVersion", "27");
        jdeploy.put("minJavaVersion", "27.0.1");
        jdeploy.put("javaUpdatePolicy", "latest-patch-on-app-update");
        JSONObject packageJSON = new JSONObject();
        packageJSON.put("name", "min-java-app");
        packageJSON.put("version", "1.0.0");
        packageJSON.put("jdeploy", jdeploy);
        File packageJsonFile = new File(projectDir, "package.json");
        FileUtils.write(packageJsonFile, packageJSON.toString(), "UTF-8");
        File bundleDir = new File(projectDir, "jdeploy-bundle");
        bundleDir.mkdirs();
        FileUtils.write(new File(bundleDir, "jdeploy.js"), "// shim", "UTF-8");

        PackagingContext packagingContext = new PackagingContext.Builder()
                .directory(projectDir)
                .packageJsonFile(packageJsonFile)
                .out(System.out)
                .err(System.err)
                .exitOnFail(false)
                .build();
        PublishingContext context = new PublishingContext(
                packagingContext, false, null, null, null, null, null, null);

        new BasePublishDriver(mock(PackageService.class)).prepare(
                context,
                new PublishTarget("npm", PublishTargetType.NPM, null),
                new BundlerSettings()
        );

        JSONObject published = new JSONObject(
                FileUtils.readFileToString(context.getPublishPackageJsonFile(), "UTF-8"));
        JSONObject publishedJdeploy = published.getJSONObject("jdeploy");
        assertEquals("27", publishedJdeploy.get("javaVersion"));
        assertEquals("27.0.1", publishedJdeploy.get("minJavaVersion"));
        assertEquals("latest-patch-on-app-update", publishedJdeploy.get("javaUpdatePolicy"));
    }
}
