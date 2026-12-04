<!-- Sonar Marketing hosts these approved brand assets on its Kentico Kontent CDN (assets-eu-01.kc-usercontent.com). Shared URLs are intentional; consult Marketing before replacing them. -->
<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://assets-eu-01.kc-usercontent.com/ef593040-b591-0198-9506-ed88b30bc023/a23fc7ba-23f0-489a-829d-ed88c0748521/Sonar_Logo_Dark%20Backgrounds.svg">
    <img src="https://assets-eu-01.kc-usercontent.com/ef593040-b591-0198-9506-ed88b30bc023/82c13eba-d95c-4bb8-8007-7ce77c14e043/Sonar_Logo_Light%20Backgrounds.svg" alt="Sonar logo" width="400">
  </picture>
</p>

[![Build Status](https://github.com/SonarSource/orchestrator/actions/workflows/build.yml/badge.svg?branch=master)](https://github.com/SonarSource/orchestrator/actions/workflows/build.yml?query=branch%3Amaster)

<!-- sonar-marketing:start -->
<!-- Marketing maintains this section. For wording changes, consult the relevant Product Marketing Manager (PMM). Repository maintainers review accuracy and merge changes. -->

# SonarQube Orchestrator

Orchestrator is a Java test library for installing and running SonarQube in integration tests. It provides JUnit 4 and JUnit 5 APIs for developers testing plugins and scanner integrations.

To learn more about the SonarQube product family, visit the [Sonar website](https://www.sonarsource.com/products/sonarqube/).

<!-- sonar-marketing:end -->

## JUnit 4 API

An instance of class `com.sonar.orchestrator.junit4.OrchestratorRule` can be used as `Rule` or `ClassRule`. It will represent a SonarQube server that will be started before tests, and stopped after:

```
public class MyTest {

    @ClassRule
    public static OrchestratorRule ORCHESTRATOR = OrchestratorRule.builderEnv()
      .setSonarVersion("7.0")
      .addPlugin(FileLocation.of("/path/to/plugin.jar"))
      .addPlugin(MavenLocation.of("org.sonarsource.java", "sonar-java-plugin", "5.2.0.13398")
      .setServerProperty("sonar.web.javaOpts", "-Xmx1G")
      .build();

    @Test
    public void myTest() {
        // run SonarQube Scanner
        ORCHESTRATOR.executeBuild(SonarScanner.create(new File("/path/to/project")));

        // requests web services
        String baseUrl = ORCHESTRATOR.getServer().getUrl();
        // ...
    }

}
```

## JUnit 5 API

An instance of class `com.sonar.orchestrator.junit5.OrchestratorExtension` can be used as `Extension`. It will represent a SonarQube server that will be started before tests, and stopped after:

```
class MyTests {

    @RegisterExtension
    static OrchestratorExtension ORCHESTRATOR = OrchestratorExtension.builderEnv()
      .setSonarVersion("7.0")
      .addPlugin(FileLocation.of("/path/to/plugin.jar"))
      .addPlugin(MavenLocation.of("org.sonarsource.java", "sonar-java-plugin", "5.2.0.13398")
      .setServerProperty("sonar.web.javaOpts", "-Xmx1G")
      .build();

    @Test
    void myTest() {
        // run SonarQube Scanner
        ORCHESTRATOR.executeBuild(SonarScanner.create(new File("/path/to/project")));

        // requests web services
        String baseUrl = ORCHESTRATOR.getServer().getUrl();
        // ...
    }

}
```

## Commercial Licenses

`activateLicense()` installs a SonarSource development license fetched from GitHub (requires `github.token`).

`activateLicenseSpringLicense()` activates online a LicenseSpring license, which is required by features such as
Sonar Vortex, Remediation Agent or Hunter Agent (SonarQube Server 2026.5+). The server must reach the LicenseSpring API.
The license is deleted when the orchestrator stops, so that its LicenseSpring activation is released. See the
`orchestrator.licensespring.*` properties in [Configuration](#configuration).

## Version Aliases

Aliases can be used to define the versions of SonarQube and plugins to be installed. Supported values are:

- `DEV` for the latest official build (in terms of version number, not date)
- `DEV[x.y]` for the latest official build of a series. For example `DEV[5.2]` may install version `5.2.0.1234`.
- `LATEST_RELEASE` for the latest release (in terms of version number, not date)
- `LATEST_RELEASE[x.y]` for the latest release of a series, for example `LATEST_RELEASE[5.2]`

The alias `LTS` is no more supported for SonarQube since Orchestrator 3.17. It should be replaced by `LATEST_RELEASE[6.7]`.

Version aliases such as `DEV` and `LATEST_RELEASE` require a supported SonarSource Artifactory host:
`https://repox.jfrog.io`, `https://repox-internal.dev.sonar.build`, `https://repox-internal.sonar.build` or
`https://repox.sonar.build`. They will not work against a plain Maven repository URL (for example Maven Central).
Version alias resolution searches Artifactory with
`remote=1` so Edge Smart Remotes under `sonarsource-releases` / `sonarsource-builds` are included.

## Local Cache

The artifacts downloaded from Artifactory (SonarQube, plugins) are copied to the local directory `~/.sonar/orchestrator/cache`.
This directory is _not_ automatically purged and may grow significantly when using the version alias
`DEV`.

## Configuration

The test environment is configured in the file `~/.sonar/orchestrator/orchestrator.properties`:

    # Token used to download SonarSource private artifacts from Artifactory
    # Use a reader token issued for the configured SaaS or Edge instance.
    # For SaaS, generate your identity token at https://repox.jfrog.io/ui/user_profile
    # This property can be replaced by the environment variable ARTIFACTORY_ACCESS_TOKEN.
    #orchestrator.artifactory.accessToken=xxx

    # Fine-grained Personal access token used to request SonarSource development licenses at https://github.com/sonarsource/licenses.
    # Generate a token from https://github.com/settings/personal-access-tokens/new
    # The token needs `SonarSource` as the Resource Owner and Read-only access for the SonarSource/licenses repository.
    # This property can be replaced by the environment variable GITHUB_TOKEN.
    #github.token=xxx

    # LicenseSpring license key (XXXX-XXXX-XXXX-XXXX) activated by OrchestratorBuilder#activateLicenseSpringLicense().
    # Required by features such as Sonar Vortex, Remediation Agent or Hunter Agent (SonarQube Server 2026.5+).
    # This property can be replaced by the environment variable LICENSESPRING_LICENSE_KEY.
    #orchestrator.licensespring.licenseKey=xxx

    # LicenseSpring tenant used by SonarQube Server, passed to its process as environment variables.
    # Leave undefined to use the production tenant. Each property can be replaced by the environment
    # variable SQ_LICENSESPRING_ENV, SQ_LICENSESPRING_API_KEY or SQ_LICENSESPRING_SHARED_KEY.
    #orchestrator.licensespring.environment=staging
    #orchestrator.licensespring.apiKey=xxx
    #orchestrator.licensespring.sharedKey=xxx

    # Port of SonarQube server. Default value is 0 (random).
    #orchestrator.container.port=10000

    # Maven installation, used when running Scanner for Maven.
    # By default Maven binary is searched in $PATH
    #maven.home=/usr/local/Cellar/maven/3.5.0/libexec

    # Maven local repository (optional), used to search artifacts of plugins before
    # downloading from Artifactory.
    # Default is ~/.m2/repository
    #maven.localRepository=/path/to/maven/repository

    # Instance of Artifactory. Default is SonarSource's instance (https://repox.jfrog.io/artifactory).
    # Supported SonarSource hosts: repox.jfrog.io, repox-internal.dev.sonar.build,
    # repox-internal.sonar.build and repox.sonar.build. These use authenticated
    # Artifactory REST APIs with orchestrator.artifactory.accessToken / ARTIFACTORY_ACCESS_TOKEN.
    # This property can be replaced by the environment variable ARTIFACTORY_URL.
    # To use maven central instead, use https://repo1.maven.org/maven2
    # To use a custom instance, use your own URL that points to a Maven repository
    # (unauthenticated Maven layout client).
    #orchestrator.artifactory.url=https://repo1.maven.org/maven2

For production Edge, configure `https://repox-internal.sonar.build/artifactory` for internal access or
`https://repox.sonar.build/artifactory` for public access, using production Edge reader credentials.
Choose the endpoint reachable from your runner. Existing dev Edge and SaaS endpoints remain supported.

The path to configuration file can be overridden with the system property `orchestrator.configUrl`
or the environment variable `ORCHESTRATOR_CONFIG_URL`.
Example: `-Dorchestrator.configUrl=file:///path/to/orchestrator.properties`

## HTTP Proxy

For running Orchestrator behind a corporate proxy, add Java properties :

    -Dhttp.proxyHost=proxy.company.com
    -Dhttp.proxyPort=80
    -Dhttps.proxyHost=proxy.company.com
    -Dhttps.proxyPort=80
    -Dhttp.nonProxyHosts="localhost|127.0.0.1|*.company.com"
    -Dhttp.proxyUser=foo
    -Dhttp.proxyPassword=bar

## Logging

SonarQube server process output (startup logs) is written to the SLF4J logger `SONARQUBE_PROCESS` at INFO level.
The `logback.xml` bundled with Orchestrator prints it to the console with a plain `%msg%n` pattern.

Projects that provide their own logback configuration (for example `logback-test.xml`) take precedence over the
bundled one. They should declare this logger themselves, or the server output may be reformatted or suppressed.
This output is useful when the server fails to start.

    <appender name="SONARQUBE_PROCESS" class="ch.qos.logback.core.ConsoleAppender">
      <encoder>
        <pattern>%msg%n</pattern>
      </encoder>
    </appender>

    <logger name="SONARQUBE_PROCESS" level="INFO" additivity="false">
      <appender-ref ref="SONARQUBE_PROCESS" />
    </logger>

## License

Copyright 2011-2025 SonarSource Sàrl.

Licensed under the [GNU Lesser General Public License, Version 3.0](http://www.gnu.org/licenses/lgpl.txt)
