package ca.weblite.jdeploy.app;

public class JVMSpecification {
    public int javaVersion;
    public boolean jdk;
    public boolean javafx;

    /**
     * The oldest runtime of {@link #javaVersion} the app accepts ({@code jdeploy.minJavaVersion}), or null
     * when unset. See {@code rfc/min-java-version.md}.
     */
    public String minJavaVersion;
}
