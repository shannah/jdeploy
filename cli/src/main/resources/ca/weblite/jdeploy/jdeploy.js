#! /usr/bin/env node

var path = require('path');
var os = require('os');
var jdeployHomeDir = process.env.JDEPLOY_HOME || path.join(os.homedir(), '.jdeploy');
var jarName = "{{JAR_NAME}}";
var mainClass = "{{MAIN_CLASS}}";
var classPath = "{{CLASSPATH}}";
var port = "{{PORT}}";
var warPath = "{{WAR_PATH}}";
// JVM/program arguments declared in the "jdeploy.args" array of package.json.
// Injected at publish time as a JSON array literal (defaults to []).  These are
// processed at runtime (see processPackageArg/appendPackageArgs) so that
// platform-conditional args such as "-[mac]--add-opens ..." resolve on the
// machine the app actually runs on, mirroring the client4j launcher.
var packageArgs = {{JAVA_ARGS}};
var javaVersionString = "{{JAVA_VERSION}}";
// Optional minimum runtime version of the major ("jdeploy.minJavaVersion", rfc/min-java-version.md).
// Empty when unset, in which case runtime selection is exactly as before.
var minJavaVersionString = "{{MIN_JAVA_VERSION}}";
if (minJavaVersionString.indexOf('{' + '{') === 0) {
    // Template not processed: treat as unset.
    minJavaVersionString = '';
}
var tryJavaHomeFirst = false;
var javafx = false;
var bundleType = 'jre';
if ('{{JAVAFX}}' === 'true') {
    javafx = true;
}
if ('{{JDK}}' === 'true') {
    bundleType = 'jdk';
}

var jdk = (bundleType === 'jdk');
var jdkProvider = 'zulu';


function njreWrap() {
    'use strict'

    const fs = require('fs')
    const crypto = require('crypto')
    const fetch = require('node-fetch')
    const yauzl = require('yauzl')
    const tar = require('tar')

    function createDir (dir) {
      return new Promise((resolve, reject) => {
        fs.access(dir, err => {
          if (err && err.code === 'ENOENT') {
            fs.mkdir(dir, err => {
              if (err) reject(err)
              resolve()
            })
          } else if (!err) resolve()
          else reject(err)
        })
      })
    }

    function download (dir, url) {
        if (url.indexOf("?") > 0 || jdkProvider === 'zulu') {
            var ext = ".zip";
            switch (process.platform) {
                case 'linux':
                    ext = ".tar.gz";
                    break;
            }
            var destName = bundleType + ext;
        } else {
            destName = path.basename(url);
        }

      return new Promise((resolve, reject) => {
        createDir(dir)
          .then(() => fetch(url))
          .then(response => {
            // Validate HTTP status code before writing the file
            if (!response.ok) {
              return reject(new Error(`HTTP ${response.status}: ${response.statusText} for ${url}`))
            }
            const destFile = path.join(dir, destName)
            const destStream = fs.createWriteStream(destFile)
            response.body.pipe(destStream).on('finish', () => resolve(destFile))
          })
          .catch(err => reject(err))
      })
    }

    function downloadAll (dir, url) {
      return download(dir, url + '.sha256.txt').then(() => download(dir, url))
    }

    function genChecksum (file) {
      return new Promise((resolve, reject) => {
        fs.readFile(file, (err, data) => {
          if (err) reject(err)

          resolve(
            crypto
              .createHash('sha256')
              .update(data)
              .digest('hex')
          )
        })
      })
    }

    function verify (file) {
      return new Promise((resolve, reject) => {
        fs.readFile(file + '.sha256.txt', 'utf-8', (err, data) => {
          if (err) reject(err)

          genChecksum(file).then(checksum => {
            checksum === data.split('  ')[0]
              ? resolve(file)
              : reject(new Error('File and checksum don\'t match'))
          })
        })
      })
    }

    function move (file) {
      return new Promise((resolve, reject) => {
        const jdeployDir = jdeployHomeDir;
        if (!fs.existsSync(jdeployDir)) {
            fs.mkdirSync(jdeployDir);
        }

        var jreDir = path.join(jdeployDir, bundleType);
        if (!fs.existsSync(jreDir)) {
            fs.mkdirSync(jreDir);
        }
        var vs = javaVersionString;
        if (javafx) {
            vs += 'fx';
        }
        jreDir = path.join(jreDir, vs);
        if (!fs.existsSync(jreDir)) {
            fs.mkdirSync(jreDir);
        }
        const newFile = path.join(jreDir, file.split(path.sep).slice(-1)[0])
        //console.log("Copying file "+file+" to "+newFile);
        fs.copyFile(file, newFile, err => {
          if (err) reject(err)

          fs.unlink(file, err => {
            if (err) reject(err)
            resolve(newFile)
          })
        })
      })
    }

    function extractZip (file, dir) {
        //console.log("Extracting "+file+" to "+dir);
      return new Promise((resolve, reject) => {
        yauzl.open(file, { lazyEntries: true }, (err, zipFile) => {
          if (err) reject(err)

          zipFile.readEntry()
          zipFile.on('entry', entry => {
            const entryPath = path.join(dir, entry.fileName)

            if (/\/$/.test(entry.fileName)) {
              fs.mkdir(entryPath, { recursive: true }, err => {
                if (err && err.code !== 'EEXIST') reject(err)

                zipFile.readEntry()
              })
            } else {
              zipFile.openReadStream(entry, (err, readStream) => {
                if (err) reject(err)

                // Zip entries carry the original Unix mode in the high 16 bits
                // of externalFileAttributes. Preserve it so executables (java,
                // jspawnhelper, keytool, ...) keep their execute bit. Without
                // this, child-process spawning fails on macOS/Windows with
                // "posix_spawn failed, error: 0" because lib/jspawnhelper is
                // left non-executable.
                const mode = (entry.externalFileAttributes >>> 16) & 0o777

                readStream.on('end', () => {
                  // createWriteStream's mode is still subject to umask, so
                  // chmod explicitly to guarantee the stored mode is applied.
                  if (mode) {
                    try {
                      fs.chmodSync(entryPath, mode)
                    } catch (e) {}
                  }
                  zipFile.readEntry()
                })
                readStream.pipe(fs.createWriteStream(entryPath, mode ? { mode } : undefined))
              })
            }
          })
          zipFile.once('close', () => {
            fs.unlink(file, err => {
              if (err) reject(err)
              resolve(dir)
            })
          })
        })
      })
    }

    function extractTarGz (file, dir) {
      return tar.x({ file: file, cwd: dir }).then(() => {
        return new Promise((resolve, reject) => {
          fs.unlink(file, err => {
            if (err) reject(err)
            resolve(dir)
          })
        })
      })
    }

    function extract (file) {
        var dirString = jdk? 'jdk' : 'jre';

      const dir = path.join(path.dirname(file), dirString)
        //console.log("About to extract "+file+" to "+dir);
      return createDir(dir).then(() => {
        return path.extname(file) === '.zip'
          ? extractZip(file, dir)
          : extractTarGz(file, dir)
      })
    }

    /**
     * Installs a JRE copy for the app
     * @param {number} [version = 8] - Java Version (`8`/`9`/`10`/`11`/`12`)
     * @param {object} [options] - Installation Options
     * @param {string} [options.os] - Operating System (defaults to current) (`windows`/`mac`/`linux`/`solaris`/`aix`)
     * @param {string} [options.arch] - Architecture (defaults to current) (`x64`/`x32`/`ppc64`/`s390x`/`ppc64le`/`aarch64`/`sparcv9`)
     * @param {string} [options.openjdk_impl = hotspot] - OpenJDK Implementation (`hotspot`/`openj9`)
     * @param {string} [options.release = latest] - Release
     * @param {string} [options.type = jre] - Binary Type (`jre`/`jdk`)
     * @param {string} [options.heap_size] - Heap Size (`normal`/`large`)
     * @return Promise<string> - Resolves to the installation directory or rejects an error
     * @example
     * const njre = require('njre')
     *
     * // Use default options
     * njre.install()
     *   .then(dir => {
     *     // Do stuff
     *   })
     *   .catch(err => {
     *     // Handle the error
     *   })
     *
     * // or custom ones
     * njre.install(11, { os: 'aix', arch: 'ppc64', openjdk_impl: 'openj9' })
     *   .then(dir => {
     *     // Do stuff
     *   })
     *   .catch(err => {
     *     // Handle the error
     *   })
     */
    function install (version = 11, options = {}) {
      const { openjdk_impl = 'hotspot', release = 'latest', type = 'jre', javafx = false, provider = 'zulu' } = options
      options = { ...options, openjdk_impl, release, type }

      // Determine the architecture based on the platform and environment
      let arch = process.arch;
      if (arch === 'arm64' || arch === 'aarch64') {
        arch = 'aarch64';  // For ARM-based systems, standardize on aarch64
      } else {
        arch = 'x64';  // Default to x64 for non-ARM systems
      }

      if (provider === 'zulu') {
          return installZulu(version, options, arch);
      }

      let url = 'https://api.adoptopenjdk.net/v2/info/releases/openjdk' + version + '?'

      if (!options.os) {
        switch (process.platform) {
          case 'aix':
            options.os = 'aix'
            break
          case 'darwin':
            options.os = 'mac'
            break
          case 'linux':
            options.os = 'linux'
            break
          case 'sunos':
            options.os = 'solaris'
            break
          case 'win32':
            options.os = 'windows'
            break
          default:
            return Promise.reject(new Error('Unsupported operating system'))
        }
      }

      if (!options.arch) {
        options.arch = arch; // Use the detected architecture
      }

      Object.keys(options).forEach(key => { url += key + '=' + options[key] + '&' })

      const tmpdir = path.join(os.tmpdir(), 'njre')

      return fetch(url)
        .then(response => response.json())
        .then(json => downloadAll(tmpdir, json.binaries[0]['binary_link']))
        .then(verify)
        .then(move)
        .then(extract)
    }

    function installZulu(version = 11, options = {}, arch) {
        const { type = 'jre', javafx = false } = options;

        // Prepare the query parameters for the request
        let q = {
            java_version: version,
            ext: 'zip',
            bundle_type: type,
            javafx: '' + javafx,
            arch: arch,  // Use the detected architecture
            hw_bitness: '64',
        };

        // Base URL for the Azul API
        const zuluBaseURL = "https://api.azul.com/zulu/download/community/v1.0/bundles/latest/binary?";

        // Determine the OS
        if (!options.os) {
            switch (process.platform) {
                case 'darwin':
                    q.os = 'macos';
                    break;
                case 'linux':
                    q.os = 'linux';
                    q.ext = 'tar.gz';
                    break;
                case 'win32':
                case 'win64':
                    q.os = 'windows';
                    break;
                default:
                    return Promise.reject(new Error('Unsupported operating system'));
            }
        }

        // Construct the URL for the download request
        let url = zuluBaseURL;
        Object.keys(q).forEach(key => { url += key + '=' + q[key] + '&' });

        const tmpdir = path.join(os.tmpdir(), 'njre');

        // Function to handle the download and extraction
        const attemptDownload = (url) => {
            return download(tmpdir, url)
                .then(move)
                .then(extract);
        };

        // Attempt to download and extract the JRE/JDK
        return attemptDownload(url)
            .catch(err => {
                console.error("Download failed: ", err);
                // Exit with non-zero status code to signal failure to CI/CD systems
                process.exit(1);
            });
    }


    /**
     * Downloads the latest build of a Java major from Zulu and installs it into a new versioned directory
     * inside perMajorDir (e.g. ~/.jdeploy/jre/27fx/jre-27.0.1.1). The archive is extracted into a staging
     * directory next to it and then renamed, so a half-extracted runtime is never visible to other
     * processes, and existing runtime directories are never modified.
     * Used only when a minimum Java version is set.
     * @return Promise<string> - Resolves to the versioned directory.
     */
    function installVersioned (version, options, perMajorDir, readVersion) {
      const { type = 'jre', javafx = false } = options
      let arch = process.arch
      if (arch === 'arm64' || arch === 'aarch64') {
        arch = 'aarch64'
      } else {
        arch = 'x64'
      }
      let q = {
        java_version: version,
        ext: 'zip',
        bundle_type: type,
        javafx: '' + javafx,
        arch: arch,
        hw_bitness: '64',
      }
      switch (process.platform) {
        case 'darwin':
          q.os = 'macos'
          break
        case 'linux':
          q.os = 'linux'
          q.ext = 'tar.gz'
          break
        case 'win32':
        case 'win64':
          q.os = 'windows'
          break
        default:
          return Promise.reject(new Error('Unsupported operating system'))
      }
      let url = "https://api.azul.com/zulu/download/community/v1.0/bundles/latest/binary?"
      Object.keys(q).forEach(key => { url += key + '=' + q[key] + '&' })

      const suffix = process.pid + '-' + crypto.randomBytes(6).toString('hex')
      const tmpdir = path.join(os.tmpdir(), 'njre-' + suffix)
      const stagingDir = path.join(perMajorDir, '.staging-' + suffix)

      return download(tmpdir, url)
        .then(file => {
          fs.mkdirSync(stagingDir, { recursive: true })
          return path.extname(file) === '.zip'
            ? extractZip(file, stagingDir)
            : extractTarGz(file, stagingDir)
        })
        .then(() => {
          try { fs.rmdirSync(tmpdir) } catch (e) {}
          const v = readVersion(stagingDir)
          const name = type + '-' + (v ? v : 'unknown-' + suffix)
          const target = path.join(perMajorDir, name)
          if (fs.existsSync(target)) {
            // The same version was installed meanwhile: keep that one.
            try { fs.rmSync(stagingDir, { recursive: true, force: true }) } catch (e) {}
            return target
          }
          fs.renameSync(stagingDir, target)
          return target
        })
        .catch(err => {
          try { fs.rmSync(stagingDir, { recursive: true, force: true }) } catch (e) {}
          throw err
        })
    }

    return {install:install, installVersioned:installVersioned};
}


var fs = require('fs');
const njre = njreWrap();
const targetJavaVersion = parseInt(javaVersionString);
var shell = require("shelljs/global");

function getJavaVersion(binPath) {

    var oldPath = env['PATH'];
    if (binPath) {
        env['PATH'] = binPath + path.delimiter + env['PATH'];
    }

    try {
        var javaVersionProc = exec('java  -version', {silent:true});
        if (javaVersionProc.code !== 0) {
            return false;
        }
        var stdout = javaVersionProc.stderr;
        var regexp = /version "(.*?)"/;
        var match = regexp.exec(stdout);
        var parts = match[1].split('.');
        var join = '.';
        var versionStr = '';
        parts.forEach(function(v) {
            versionStr += v;
            if (join !== null) {
                versionStr += join;
                join = null;
            }
        });
        versionStr = versionStr.replace('_', '');
        return parseFloat(versionStr);
    } catch (e) {
        return false;
    } finally {
        env['PATH'] = oldPath;
    }
}
var getDirectories = dirPath => fs.readdirSync(dirPath).filter(
    file => fs.statSync(path.join(dirPath, file)).isDirectory()
  );

function getJavaHomeInPath(basepath) {

    var dirs = null;
    try {
        dirs = getDirectories(basepath);
    } catch (e) {
        return null;
    }
    if (dirs && dirs.length > 0) {
        basepath = path.join(basepath, dirs[0]);
        if (os.platform() != 'darwin') {
            return basepath;
        }
        if (fs.existsSync(path.join(basepath, 'Contents', 'Home'))) {
            return path.join(basepath, 'Contents', 'Home');
        }

        var adapterDirectories = getDirectories(basepath).filter(subdir => {
            return subdir.match(/^zulu/) && fs.existsSync(path.join(basepath, subdir, 'Contents', 'Home'));
        });

        if (adapterDirectories && adapterDirectories.length > 0) {
            return path.join(basepath, adapterDirectories[0], 'Contents', 'Home');
        }
    }
    return null;
}

function findSupportedRuntime(javaVersion, jdk, javafx) {
    var jdeployDir = jdeployHomeDir;
    var JAVA_HOME_OVERRIDE = env['JDEPLOY_JAVA_HOME_OVERRIDE'];

    if (JAVA_HOME_OVERRIDE && fs.existsSync(JAVA_HOME_OVERRIDE)) {
        return JAVA_HOME_OVERRIDE;
    }

    // First check for the full-meal deal
    var _javaHomePath = getJavaHomeInPath(path.join(jdeployDir, 'jdk', javaVersion+'fx', 'jdk'));
    if (_javaHomePath && fs.existsSync(_javaHomePath)) {
        return _javaHomePath;
    }
    if (!javafx) {
        var _javaHomePath = getJavaHomeInPath(path.join(jdeployDir, 'jdk', javaVersion, 'jdk'));
        if (_javaHomePath && fs.existsSync(_javaHomePath)) {
            return _javaHomePath;
        }
    }

    if (!jdk) {
        var _javaHomePath = getJavaHomeInPath(path.join(jdeployDir, 'jre', javaVersion+'fx', 'jre'));
        if (_javaHomePath && fs.existsSync(_javaHomePath)) {
            return _javaHomePath;
        }
    }

    if (!jdk && !javafx) {
        var _javaHomePath = getJavaHomeInPath(path.join(jdeployDir, 'jre', javaVersion, 'jre'));
        if (_javaHomePath && fs.existsSync(_javaHomePath)) {
            return _javaHomePath;
        }
    }
    return null;

}

function getEmbeddedJavaHome() {
    var _platform = os.platform();
    var _driver = '';
    switch (_platform) {
      case 'darwin': _platform = 'macosx'; _driver = 'Contents' + path.sep + 'Home'; break;
      case 'win32': _platform = 'windows'; _driver = ''; break;
      case 'linux': _driver = ''; break;
      default:
        fail('unsupported platform: ' + _platform);
    }
    var vs = javaVersionString;
    if (javafx) {
        vs += 'fx';
    }
    var typeDir = jdk ? 'jdk' : 'jre';

    var jreDir = path.join(jdeployHomeDir,  'jre', vs, 'jre');
    try {
        var out = jreDir + path.sep + getDirectories(jreDir)[0] + (_driver ? (path.sep + _driver) : '');
        return out;
    } catch (e) {
        return null;
    }
}

function javaVersionMatch(v1, v2) {
    if (v1 === 8) v1 = 1.8;
    if (v2 === 8) v2 = 1.8;
    if (Math.floor(v1) !== Math.floor(v2)) {

        return false;
    }
    if (v1 < 2) {
        // Up to 1.8, the version would be like 1.7, 1.8, etc..
        // So we need to check the minor version for equivalency
        return (Math.floor(v1*10) === Math.floor(v2*10));
    } else {
        // Starting with Java 9, the version is like 9, 10, 11, etc..
        // so we just compare major version.
        return (Math.floor(v1) === Math.floor(v2));
    }

}

var done = false;
if (minJavaVersionString) {
    // A minimum Java version is set: select runtimes by their release-file version.
    done = true;
    runWithMinimumJavaVersion();
}
if (tryJavaHomeFirst) {
    if (env['JAVA_HOME']) {
        var javaHomeVersion = getJavaVersion(path.join(env['JAVA_HOME'], 'bin'));
        if (javaVersionMatch(javaHomeVersion, targetJavaVersion)) {
            done = true;
            env['PATH'] = path.join(env['JAVA_HOME'], 'bin') + path.delimiter + env['PATH'];
            run(env['JAVA_HOME']);

        }
    }

    if (!done) {
        var javaVersion = getJavaVersion();
        if (javaVersionMatch(javaVersion, targetJavaVersion)) {
            done = true;
            run();
        }
    }
}


if (!done) {

    var _javaHome = findSupportedRuntime(javaVersionString, bundleType === 'jdk', javafx);
    if (_javaHome && fs.existsSync(_javaHome)) {
        var javaVersion = getJavaVersion(path.join(_javaHome, 'bin'));
        if (javaVersionMatch(javaVersion, targetJavaVersion)) {
            env['PATH'] = path.join(_javaHome, 'bin') + path.delimiter + env['PATH'];
            env['JAVA_HOME'] = _javaHome;
            done = true;
            run(_javaHome);
        }
    }

}

if (!done) {
    console.error("Downloading java runtime environment for version "+targetJavaVersion);
    njre.install(targetJavaVersion, {type: bundleType, javafx: javafx}).then(function(dir) {
        var _javaHome = getJavaHomeInPath(dir);
        if (_javaHome == null)

        if (!_javaHome || !fs.existsSync(_javaHome)) {
            throw new Error("After install, could not find java home at "+_javaHome);
        }
        env['JAVA_HOME'] = _javaHome;

        var javaBinary = path.join(_javaHome, 'bin', 'java');
        if (!fs.existsSync(javaBinary)) {
            javaBinary += '.exe';

        }
        fs.chmodSync(javaBinary, 0o755);

        env['PATH'] = path.join(env['JAVA_HOME'], 'bin') + path.delimiter + env['PATH'];

        run(env['JAVA_HOME']);
    }).catch(function(err) {
        console.error("Failed to install JRE", err);
        // Exit with non-zero status code to signal failure to CI/CD systems
        process.exit(1);
    });
}




// ---------------------------------------------------------------------------------------------------
// Minimum Java version support (rfc/min-java-version.md). Only used when minJavaVersionString is set.
// The parse/compare rules are identical to ca.weblite.jdeploy.app.JavaRuntimeVersion (Java) and the
// native launcher (Go): keep them in sync.
// ---------------------------------------------------------------------------------------------------

// Parses a version string into {parts: [non-negative ints], build: int|null}, or null if unparseable.
//   1.8.0_NNN -> [8, 0, NNN]; 1.8.0 -> [8, 0]; 1.8 -> [8]; 8uNNN -> [8, 0, NNN]; 1.N... -> feature N
//   otherwise JEP 322: the leading \d+(\.\d+)*, then an optional +NN build; other suffixes are ignored.
function parseRuntimeVersion(v) {
    if (v === null || typeof v === 'undefined') {
        return null;
    }
    var s = String(v).trim();
    if (s.length >= 2) {
        var first = s.charAt(0), last = s.charAt(s.length - 1);
        if ((first === '"' && last === '"') || (first === "'" && last === "'")) {
            s = s.substring(1, s.length - 1).trim();
        }
    }
    if (!s) {
        return null;
    }
    var toInts = function(dotted) {
        return dotted.split('.').map(function(p) { return parseInt(p, 10); });
    };
    var m = /^1\.(\d+(?:\.\d+)*)(?:_(\d+))?/.exec(s);
    if (m) {
        var parts = toInts(m[1]);
        if (typeof m[2] !== 'undefined') {
            parts.push(parseInt(m[2], 10));
        }
        return {parts: parts, build: null};
    }
    m = /^(\d+)u(\d+)/.exec(s);
    if (m) {
        return {parts: [parseInt(m[1], 10), 0, parseInt(m[2], 10)], build: null};
    }
    m = /^(\d+(?:\.\d+)*)(?:\+(\d+))?/.exec(s);
    if (m) {
        return {parts: toInts(m[1]), build: (typeof m[2] !== 'undefined') ? parseInt(m[2], 10) : null};
    }
    return null;
}

// Component-wise comparison with zero padding (27 == 27.0 == 27.0.0); when equal and both have a
// build, the higher build is newer; a missing build compares equal.
function compareRuntimeVersions(a, b) {
    var n = Math.max(a.parts.length, b.parts.length);
    for (var i = 0; i < n; i++) {
        var x = i < a.parts.length ? a.parts[i] : 0;
        var y = i < b.parts.length ? b.parts[i] : 0;
        if (x !== y) {
            return x < y ? -1 : 1;
        }
    }
    if (a.build !== null && b.build !== null && a.build !== b.build) {
        return a.build < b.build ? -1 : 1;
    }
    return 0;
}

// "Satisfies minimum": same feature version and not older than the minimum. Unknown never satisfies.
function satisfiesMinimumVersion(runtime, minimum) {
    return !!runtime && !!minimum && runtime.parts[0] === minimum.parts[0]
        && compareRuntimeVersions(runtime, minimum) >= 0;
}

function formatRuntimeVersion(v) {
    return v ? v.parts.join('.') : 'unknown';
}

// Reads the version from a release file's content: JAVA_RUNTIME_VERSION if present, else JAVA_VERSION.
function readVersionFromReleaseContent(content) {
    var javaVersion = null, runtimeVersion = null;
    String(content).split(/\r?\n/).forEach(function(line) {
        line = line.trim();
        var eq = line.indexOf('=');
        if (eq <= 0) {
            return;
        }
        var key = line.substring(0, eq).trim();
        var value = line.substring(eq + 1).trim();
        if (value.length >= 2 && ((value.charAt(0) === '"' && value.charAt(value.length - 1) === '"')
                || (value.charAt(0) === "'" && value.charAt(value.length - 1) === "'"))) {
            value = value.substring(1, value.length - 1).trim();
        }
        if (key === 'JAVA_RUNTIME_VERSION') {
            runtimeVersion = value;
        } else if (key === 'JAVA_VERSION') {
            javaVersion = value;
        }
    });
    return runtimeVersion || javaVersion || null;
}

// Reads the parsed version of a Java home (<home>/release, or <home>/Contents/Home/release), or null.
function readJavaHomeVersion(javaHome) {
    var candidates = [path.join(javaHome, 'release'), path.join(javaHome, 'Contents', 'Home', 'release')];
    for (var i = 0; i < candidates.length; i++) {
        try {
            if (fs.existsSync(candidates[i])) {
                var v = parseRuntimeVersion(readVersionFromReleaseContent(fs.readFileSync(candidates[i], 'utf-8')));
                if (v) {
                    return v;
                }
            }
        } catch (e) {}
    }
    return null;
}

// All Java homes in a directory that holds extracted runtimes (like getJavaHomeInPath, but every one).
function getJavaHomesInPath(basepath) {
    var out = [];
    var dirs;
    try {
        dirs = getDirectories(basepath);
    } catch (e) {
        return out;
    }
    dirs.forEach(function(dir) {
        var p = path.join(basepath, dir);
        try {
            if (os.platform() != 'darwin') {
                out.push(p);
                return;
            }
            if (fs.existsSync(path.join(p, 'Contents', 'Home'))) {
                out.push(path.join(p, 'Contents', 'Home'));
                return;
            }
            getDirectories(p).filter(function(subdir) {
                return subdir.match(/^zulu/) && fs.existsSync(path.join(p, subdir, 'Contents', 'Home'));
            }).forEach(function(subdir) {
                out.push(path.join(p, subdir, 'Contents', 'Home'));
            });
        } catch (e) {}
    });
    return out;
}

// The version of a freshly extracted runtime directory, formatted for a directory name, or null.
function readExtractedRuntimeVersion(dir) {
    var homes = getJavaHomesInPath(dir);
    for (var i = 0; i < homes.length; i++) {
        var v = readJavaHomeVersion(homes[i]);
        if (v) {
            return formatRuntimeVersion(v);
        }
    }
    return null;
}

// Installed runtimes acceptable for this app, in the same places (and with the same jdk/javafx rules) as
// findSupportedRuntime, plus the versioned sibling directories (<type>-<version>) next to each one.
function findInstalledRuntimes(javaVersion, jdk, javafx) {
    var bases = [['jdk', javaVersion + 'fx']];
    if (!javafx) bases.push(['jdk', javaVersion]);
    if (!jdk) bases.push(['jre', javaVersion + 'fx']);
    if (!jdk && !javafx) bases.push(['jre', javaVersion]);
    var out = [];
    bases.forEach(function(base) {
        var type = base[0];
        var perMajorDir = path.join(jdeployHomeDir, type, base[1]);
        var entries;
        try {
            entries = getDirectories(perMajorDir);
        } catch (e) {
            return;
        }
        entries.sort();
        entries.forEach(function(entry) {
            if (entry !== type && entry.indexOf(type + '-') !== 0) {
                return;
            }
            getJavaHomesInPath(path.join(perMajorDir, entry)).forEach(function(home) {
                out.push({home: home, version: readJavaHomeVersion(home)});
            });
        });
    });
    return out;
}

// The newest runtime by release version; runtimes of unknown version are never preferred over known ones.
function pickNewestRuntime(runtimes) {
    var best = null;
    runtimes.forEach(function(r) {
        if (!best) {
            best = r;
        } else if (r.version && (!best.version || compareRuntimeVersions(r.version, best.version) > 0)) {
            best = r;
        }
    });
    return best;
}

function runOnJavaHome(_javaHome) {
    env['JAVA_HOME'] = _javaHome;
    var javaBinary = path.join(_javaHome, 'bin', 'java');
    if (!fs.existsSync(javaBinary)) {
        javaBinary += '.exe';
    }
    try {
        fs.chmodSync(javaBinary, 0o755);
    } catch (e) {}
    env['PATH'] = path.join(_javaHome, 'bin') + path.delimiter + env['PATH'];
    run(_javaHome);
}

function runWithMinimumJavaVersion() {
    var minimum = parseRuntimeVersion(minJavaVersionString);
    var JAVA_HOME_OVERRIDE = env['JDEPLOY_JAVA_HOME_OVERRIDE'];
    if (JAVA_HOME_OVERRIDE && fs.existsSync(JAVA_HOME_OVERRIDE)) {
        // An explicit override is honored, as before; warn if it is older than the minimum.
        if (!satisfiesMinimumVersion(readJavaHomeVersion(JAVA_HOME_OVERRIDE), minimum)) {
            console.error("Warning: JDEPLOY_JAVA_HOME_OVERRIDE (" + JAVA_HOME_OVERRIDE
                + ") does not satisfy the minimum Java version " + minJavaVersionString + ".");
        }
        runOnJavaHome(JAVA_HOME_OVERRIDE);
        return;
    }
    if (tryJavaHomeFirst && env['JAVA_HOME']
            && satisfiesMinimumVersion(readJavaHomeVersion(env['JAVA_HOME']), minimum)) {
        runOnJavaHome(env['JAVA_HOME']);
        return;
    }

    var installed = findInstalledRuntimes(javaVersionString, bundleType === 'jdk', javafx);
    var best = pickNewestRuntime(installed);
    if (best && satisfiesMinimumVersion(best.version, minimum)) {
        runOnJavaHome(best.home);
        return;
    }

    var vs = javaVersionString + (javafx ? 'fx' : '');
    var perMajorDir = path.join(jdeployHomeDir, bundleType, vs);
    if (best) {
        console.error("Installed Java runtime " + formatRuntimeVersion(best.version)
            + " is older than the minimum Java version " + minJavaVersionString
            + ". Downloading the latest Java " + targetJavaVersion + " runtime");
    } else {
        console.error("Downloading java runtime environment for version " + targetJavaVersion);
    }
    njre.installVersioned(targetJavaVersion, {type: bundleType, javafx: javafx}, perMajorDir, readExtractedRuntimeVersion)
        .then(function(dir) {
            var fresh = getJavaHomesInPath(dir).map(function(home) {
                return {home: home, version: readJavaHomeVersion(home)};
            });
            var chosen = pickNewestRuntime(fresh.concat(best ? [best] : []));
            if (!chosen) {
                throw new Error("After install, could not find java home in " + dir);
            }
            if (!satisfiesMinimumVersion(chosen.version, minimum)) {
                console.error("Warning: the newest available Java " + targetJavaVersion + " runtime ("
                    + formatRuntimeVersion(chosen.version) + ") is older than the minimum Java version "
                    + minJavaVersionString + ". Running on it anyway.");
            }
            runOnJavaHome(chosen.home);
        })
        .catch(function(err) {
            if (best) {
                console.error("Warning: failed to download a Java runtime that satisfies the minimum Java version "
                    + minJavaVersionString + " (" + err + "). Running on Java "
                    + formatRuntimeVersion(best.version) + " instead.");
                runOnJavaHome(best.home);
            } else {
                console.error("Failed to install JRE", err);
                // Exit with non-zero status code to signal failure to CI/CD systems
                process.exit(1);
            }
        });
}

// Resolves the platform-conditional prefix syntax used in package.json
// "jdeploy.args" entries, mirroring processArg() in the client4j launcher.
//
// Supported prefixes (the bracket lists a comma-separated set of conditions
// that must ALL be satisfied; a condition may itself be a pipe-separated OR
// group such as "mac|linux"):
//   -[conditions]<arg>   generic, e.g. "-[mac]--add-opens java.desktop/...=..."
//   -D[conditions]<rest> becomes "-D<rest>" when the conditions pass
//   -X[conditions]<rest> becomes "-X<rest>" when the conditions pass
//
// Returns the resolved argument string, or '' if the conditions exclude the
// current platform (in which case the caller drops the argument).
function processPackageArg(arg) {
    var isMac = (process.platform === 'darwin');
    var isWin = (process.platform === 'win32');
    var isLinux = (process.platform === 'linux');

    if ((arg.indexOf('-D[') === 0 || arg.indexOf('-X[') === 0 || arg.indexOf('-[') === 0) && arg.indexOf(']') >= 0) {
        var conditionsStr = arg.substring(arg.indexOf('[') + 1, arg.indexOf(']'));
        var conditions = conditionsStr.split(',');
        var fulfilled = true;
        for (var i = 0; i < conditions.length; i++) {
            var condition = conditions[i].trim();
            var lcCondition = condition.toLowerCase();
            if (lcCondition === 'mac' && !isMac) {
                fulfilled = false;
                continue;
            } else if (lcCondition === 'win' && !isWin) {
                fulfilled = false;
                continue;
            } else if (lcCondition === 'linux' && !isLinux) {
                fulfilled = false;
                continue;
            } else if (lcCondition === 'windows' && !isWin) {
                fulfilled = false;
                continue;
            }

            if (condition.indexOf('|') >= 0) {
                lcCondition = '|' + lcCondition + '|';
                fulfilled = false;
                if (isMac && lcCondition.indexOf('|mac|') >= 0) {
                    fulfilled = true;
                } else if (isLinux && lcCondition.indexOf('|linux|') >= 0) {
                    fulfilled = true;
                } else if (isWin && lcCondition.indexOf('|win|') >= 0) {
                    fulfilled = true;
                } else if (isWin && lcCondition.indexOf('|windows|') >= 0) {
                    fulfilled = true;
                }
            }
        }

        if (!fulfilled) {
            return '';
        }
        if (arg.indexOf('-[') === 0) {
            arg = arg.substring(arg.indexOf(']') + 1);
        } else if (arg.indexOf('-D[') === 0) {
            arg = '-D' + arg.substring(arg.indexOf(']') + 1);
        } else if (arg.indexOf('-X[') === 0) {
            arg = '-X' + arg.substring(arg.indexOf(']') + 1);
        }
    }

    return arg;
}

// Categorizes each package.json "jdeploy.args" entry into JVM args (placed
// before -jar) or program args (placed after the jar), mirroring the relevant
// part of processRunArgs() in the client4j launcher.  A "--flag value" JVM
// option (e.g. "--add-opens java.desktop/com.apple.eawt=ALL-UNNAMED") is split
// into two tokens because the JVM expects the flag and value as separate
// arguments.  Package args are appended before the user-supplied CLI args.
function appendPackageArgs(rawArgs, javaArgs, programArgs) {
    if (!Array.isArray(rawArgs)) {
        return;
    }
    rawArgs.forEach(function(rawArg) {
        var arg = processPackageArg(rawArg);
        if (arg === '' || arg === null || typeof arg === 'undefined') {
            return;
        }
        if (arg.indexOf('-D') === 0 || arg.indexOf('-X') === 0) {
            javaArgs.push(arg);
        } else if (arg.indexOf('--') === 0) {
            // JVM module/access options (--add-opens, --add-exports,
            // --add-modules, --module-path, --enable-preview, ...).  Split off a
            // value if one is present in the same token.
            var spaceIdx = arg.indexOf(' ');
            if (spaceIdx >= 0) {
                javaArgs.push(arg.substring(0, spaceIdx));
                javaArgs.push(arg.substring(spaceIdx + 1));
            } else {
                javaArgs.push(arg);
            }
        } else if (arg.indexOf('-p ') === 0) {
            // Short form of --module-path.
            javaArgs.push('-p');
            javaArgs.push(arg.substring(3));
        } else {
            programArgs.push(arg);
        }
    });
}

function run(_javaHome) {
    var fail = reason => {
        console.error(reason);
        process.exit(1);
    };


    classPath = classPath.split(':');
    var classPathStr = '';
    var first = true;
    classPath.forEach(function(part) {
        if (!first) classPathStr += path.delimiter;
        first = false;
        classPathStr += __dirname + '/' + part;
    });
    classPath = classPathStr;

    var userArgs = process.argv.slice(2);
    var javaArgs = [];
    javaArgs.push('-Djdeploy.mode=npx');
    javaArgs.push('-Djdeploy.base='+__dirname);
    javaArgs.push('-Djdeploy.port='+port);
    javaArgs.push('-Djdeploy.war.path='+warPath);
    var programArgs = [];
    // Args declared in package.json (jdeploy.args) come before the user's CLI args.
    appendPackageArgs(packageArgs, javaArgs, programArgs);
    userArgs.forEach(function(arg) {
        if (arg.startsWith('-D') || arg.startsWith('-X')) {
            javaArgs.push(arg);
        } else {
            programArgs.push(arg);
        }
    });
    var cmd = 'java';

    if (!_javaHome) {
        env['PATH'] = path.join(getEmbeddedJavaHome(), 'bin') + path.delimiter + env['PATH'];
        if (env['JAVA_HOME']) {
            env['PATH'] = env['JAVA_HOME'] + path.sep + 'bin' + path.delimiter + env['PATH'];
        }

    } else {
        env['JAVA_HOME'] = _javaHome;
        cmd = _javaHome + path.sep + 'bin' + path.sep + 'java';
    }

    javaArgs.forEach(function(arg) {
        cmd += ' "'+arg+'"';
    });
    if (jarName !== '{'+'{JAR_NAME}}') {
        cmd += ' -jar "'+__dirname+'/'+jarName+'" ';
    } else {
        cmd += ' -cp "'+classPath+'" '+mainClass+' ';
    }

    programArgs.forEach(function(arg) {
        cmd += ' "'+arg+'"';
    });
    var child = exec(cmd, {async: true});
    process.stdin.setEncoding('utf8');

    process.stdin.on('readable', function() {
      var chunk = null;
      while (null !== (chunk = process.stdin.read())) {
        try {
          child.stdin.write(chunk);
        } catch(e){}
      }
    });
    child.on('close', function(code) {
        process.exit(code);
    });

}
