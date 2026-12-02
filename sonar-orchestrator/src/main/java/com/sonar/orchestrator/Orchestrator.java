/*
 * Orchestrator
 * Copyright (C) SonarSource Sàrl
 * mailto:info AT sonarsource DOT com
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 3 of the License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with this program; if not, write to the Free Software Foundation,
 * Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301, USA.
 */
package com.sonar.orchestrator;

import com.eclipsesource.json.Json;
import com.eclipsesource.json.JsonValue;
import com.sonar.orchestrator.build.Build;
import com.sonar.orchestrator.build.BuildResult;
import com.sonar.orchestrator.build.BuildRunner;
import com.sonar.orchestrator.config.Configuration;
import com.sonar.orchestrator.config.FileSystem;
import com.sonar.orchestrator.container.Server;
import com.sonar.orchestrator.container.SonarDistribution;
import com.sonar.orchestrator.db.Database;
import com.sonar.orchestrator.db.DefaultDatabase;
import com.sonar.orchestrator.http.HttpCall;
import com.sonar.orchestrator.http.HttpMethod;
import com.sonar.orchestrator.http.HttpResponse;
import com.sonar.orchestrator.licenses.LicenseSpringActivator;
import com.sonar.orchestrator.licenses.Licenses;
import com.sonar.orchestrator.locator.FileLocation;
import com.sonar.orchestrator.locator.Location;
import com.sonar.orchestrator.locator.Locators;
import com.sonar.orchestrator.server.CeTaskFailureChecker;
import com.sonar.orchestrator.server.Packaging;
import com.sonar.orchestrator.server.PackagingResolver;
import com.sonar.orchestrator.server.ServerCommandLineFactory;
import com.sonar.orchestrator.server.ServerInstaller;
import com.sonar.orchestrator.server.ServerProcess;
import com.sonar.orchestrator.server.ServerProcessImpl;
import com.sonar.orchestrator.server.StartupLogWatcher;
import com.sonar.orchestrator.server.SynchronousAnalyzer;
import com.sonar.orchestrator.util.SharedDir;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.annotation.Nullable;

import static java.util.Objects.requireNonNull;
import static java.util.Optional.ofNullable;

public class Orchestrator {

  private static final String ORCHESTRATOR_IS_NOT_STARTED = "Orchestrator is not started";
  private static final String SONAR_LOGIN_PROPERTY_NAME = "sonar.login";
  private static final String SONAR_TOKEN_PROPERTY_NAME = "sonar.token";

  private final Configuration config;
  private final Locators locators;
  private final SharedDir shareDir;
  private final SonarDistribution distribution;
  private final Licenses licenses;
  private final AtomicBoolean started = new AtomicBoolean(false);
  @Nullable
  private final StartupLogWatcher startupLogWatcher;

  private DefaultDatabase database;
  private Server server;
  private BuildRunner buildRunner;
  private ServerProcess process;
  private String adminToken;
  private Packaging packaging;
  private final AtomicBoolean licenseSpringLicenseActivated = new AtomicBoolean();

  /**
   * Constructor, but use rather OrchestratorBuilder
   */
  public Orchestrator(Configuration config, SonarDistribution distribution, @Nullable StartupLogWatcher startupLogWatcher) {
    this.config = requireNonNull(config);
    this.locators = new Locators(config);
    this.shareDir = new SharedDir(config);
    this.distribution = requireNonNull(distribution);
    this.licenses = new Licenses(config);
    this.startupLogWatcher = startupLogWatcher;
  }

  /**
   * Install SonarQube without starting it.
   * For advanced usage only! It allows to tweak file system before startup.
   *
   * @since 3.19
   */
  public Server install() {
    if (server == null) {
      database = new DefaultDatabase(this);
      database.start();

      PackagingResolver packagingResolver = new PackagingResolver(locators);
      packaging = packagingResolver.resolve(distribution);
      ServerInstaller serverInstaller = new ServerInstaller(packagingResolver, config, locators, database.getClient());
      server = serverInstaller.install(distribution);
    }
    return server;
  }

  /**
   * Install and start SonarQube.
   * <p>
   * Steps are:
   * 1/ connect to db
   * 2/ download and install SonarQube server
   * 3/ download and install plugins
   * 4/ start SonarQube server
   * 5/ restore Quality profiles, if any
   */
  public void start() {
    if (started.getAndSet(true)) {
      throw new IllegalStateException("Orchestrator is already started");
    }

    install();

    FileSystem fs = config.fileSystem();
    ServerProcessImpl serverProcess = new ServerProcessImpl(new ServerCommandLineFactory(fs), server, startupLogWatcher,
      licenses.getLicenseSpringServerEnvironment());
    // when the JVM exits without stop() having been called, the activation must still be released, while the server is up
    serverProcess.setBeforeJvmShutdown(this::releaseLicenseSpringActivation);
    process = serverProcess;
    process.start();

    for (Location backup : distribution.getProfileBackups()) {
      server.restoreProfile(backup);
    }

    if (distribution.isActivateLicense()) {
      activateLicense();
    } else if (distribution.isActivateLicenseSpringLicense()) {
      activateLicenseSpringLicense();
    }

    buildRunner = new BuildRunner(config, locators);
  }

  /**
   * Set a test license that work for all commercial products
   *
   * @since 3.15
   */
  public void activateLicense() {
    String license = licenses.getLicense(server.getEdition(), server.version());
    configureLicense(license);
  }

  /**
   * Activates online the LicenseSpring license defined in configuration.
   * See {@link OrchestratorBuilder#activateLicenseSpringLicense()}.
   *
   * @since 6.4
   */
  public void activateLicenseSpringLicense() {
    LicenseSpringActivator activator = new LicenseSpringActivator(server);
    // fails before anything is sent, so there is nothing to release
    activator.checkSupported();
    // Set before the request: the server may have activated the license even if the call fails, for example on a read timeout.
    // Releasing an activation that does not exist is harmless.
    licenseSpringLicenseActivated.set(true);
    activator.activate(licenses.getLicenseSpringKey());
  }

  /**
   * Removes the license that have been installed with
   * {@link OrchestratorBuilder#activateLicense()} or {@link OrchestratorBuilder#activateLicenseSpringLicense()}.
   * The activation of a LicenseSpring license is released.
   *
   * @since 3.15
   */
  public void clearLicense() {
    if (licenseSpringLicenseActivated.get()) {
      new LicenseSpringActivator(server).deactivate();
      // cleared only once released, so that stop() and the JVM shutdown still try if the deletion failed
      licenseSpringLicenseActivated.set(false);
    } else {
      configureLicense(null);
    }
  }

  private void configureLicense(@Nullable String license) {
    HttpCall httpCall = server.newHttpCall(license == null ? "api/editions/unset_license" : "api/editions/set_license")
      .setMethod(HttpMethod.POST)
      .setAdminCredentials();
    if (license != null) {
      httpCall.setParam("license", license);
    }
    httpCall.execute();
  }

  /**
   * Put down testing infrastructure
   * 1/ sonarserver
   * 2/ database
   */
  public void stop() {
    if (!started.getAndSet(false)) {
      // ignore double-stop
      return;
    }

    releaseLicenseSpringActivation();
    if (process != null) {
      process.stop();
    }
    if (database != null) {
      database.stop();
    }
  }

  private void releaseLicenseSpringActivation() {
    if (licenseSpringLicenseActivated.getAndSet(false)) {
      new LicenseSpringActivator(server).deactivateQuietly();
    }
  }

  /**
   * restart of the sonarQube server
   */
  public void restartServer() {
    if (process != null) {
      process.stop();
      process.start();
    }
  }

  public Database getDatabase() {
    return database;
  }

  public Configuration getConfiguration() {
    return config;
  }

  public Locators getLocators() {
    return locators;
  }

  public Server getServer() {
    return server;
  }

  /**
   * File located in the shared directory defined by the system property orchestrator.it_sources or environment variable SONAR_IT_SOURCES.
   * Example : getFileLocationOfShared("javascript/performancing/pom.xml")
   */
  public FileLocation getFileLocationOfShared(String relativePath) {
    return shareDir.getFileLocationOfShared(relativePath);
  }

  public SonarDistribution getDistribution() {
    return distribution;
  }

  public BuildResult executeBuild(Build<?> build) {
    return executeBuild(build, true);
  }

  public BuildResult executeBuild(Build<?> build, boolean waitForComputeEngine) {
    return executeBuildInternal(build, false, waitForComputeEngine);
  }

  public BuildResult executeBuildQuietly(Build<?> build) {
    return executeBuildQuietly(build, true);
  }

  public BuildResult executeBuildQuietly(Build<?> build, boolean waitForComputeEngine) {
    return executeBuildInternal(build, true, waitForComputeEngine);
  }

  private BuildResult executeBuildInternal(Build<?> build, boolean quietly, boolean waitForComputeEngine) {
    requireNonNull(buildRunner, ORCHESTRATOR_IS_NOT_STARTED);

    setDefaultAdminToken(build);

    BuildResult buildResult;
    if (quietly) {
      buildResult = buildRunner.runQuietly(server.getUrl(), build);
    } else {
      buildResult = buildRunner.run(server.getUrl(), build);
    }
    if (waitForComputeEngine) {
      new SynchronousAnalyzer(server).waitForDone();
    }
    return buildResult;
  }

  public String getDefaultAdminToken() {
    if (this.adminToken != null) {
      return this.adminToken;
    }
    return generateDefaultAdminToken();
  }

  private void setDefaultAdminToken(Build<?> build) {
    if (build.getProperties().containsKey(SONAR_LOGIN_PROPERTY_NAME) || build.getProperties().containsKey(SONAR_TOKEN_PROPERTY_NAME)) {
      return;
    }

    if (build.arguments().stream().anyMatch(s -> s.contains(SONAR_LOGIN_PROPERTY_NAME) || s.contains(SONAR_TOKEN_PROPERTY_NAME))) {
      return;
    }

    if (distribution.useDefaultAdminCredentialsForBuilds()) {
      if (packaging.getVersion().isGreaterThanOrEquals(10, 0)) {
        build.setProperty(SONAR_TOKEN_PROPERTY_NAME, getDefaultAdminToken());
      } else {
        // Keep backwards compatibility with SQ < 10.0, where the sonar.token property is not implemented
        build.setProperty(SONAR_LOGIN_PROPERTY_NAME, getDefaultAdminToken());
      }
    }
  }

  private String generateDefaultAdminToken() {
    HttpCall httpCall = server.newHttpCall("api/user_tokens/generate")
      .setParam("name", UUID.randomUUID().toString())
      .setMethod(HttpMethod.POST)
      .setAdminCredentials();
    HttpResponse response = httpCall.execute();
    if (response.isSuccessful()) {
      this.adminToken = ofNullable(Json.parse(response.getBodyAsString()).asObject().get("token"))
        .map(JsonValue::asString)
        .orElseThrow(() -> new IllegalStateException("Could not extract admin token from response: " + response.getBodyAsString()));
      return this.adminToken;
    } else {
      throw new IllegalStateException("Could not get token for admin: " + response.getBodyAsString());
    }
  }

  public BuildResult[] executeBuilds(Build<?>... builds) {
    requireNonNull(buildRunner, ORCHESTRATOR_IS_NOT_STARTED);

    Arrays.stream(builds).forEach(this::setDefaultAdminToken);

    BuildResult[] results = new BuildResult[builds.length];
    for (int index = 0; index < builds.length; index++) {
      results[index] = buildRunner.run(server.getUrl(), builds[index]);
    }
    new SynchronousAnalyzer(server).waitForDone();
    new CeTaskFailureChecker().failIfComputeEngineTaskFailed(server, results);
    return results;
  }

}
