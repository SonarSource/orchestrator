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
package com.sonar.orchestrator.licenses;

import com.sonar.orchestrator.config.Configuration;
import com.sonar.orchestrator.container.Edition;
import com.sonar.orchestrator.http.HttpClientFactory;
import com.sonar.orchestrator.http.HttpResponse;
import com.sonar.orchestrator.util.Version;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import okhttp3.HttpUrl;
import org.apache.commons.lang3.StringUtils;

import static com.sonar.orchestrator.util.OrchestratorUtils.defaultIfNull;
import static java.lang.String.format;
import static java.util.Objects.requireNonNull;

public class Licenses {

  private static final String TOKEN_PROPERTY = "github.token";
  private static final String TOKEN_ENV_VARIABLE = "GITHUB_TOKEN";
  private static final String LICENSESPRING_KEY_PROPERTY = "orchestrator.licensespring.licenseKey";
  private static final String LICENSESPRING_KEY_ENV_VARIABLE = "LICENSESPRING_LICENSE_KEY";

  /**
   * Orchestrator properties mapped to the environment variables read by SonarQube Server to select
   * the LicenseSpring tenant, for example the staging one.
   */
  private static final Map<String, String> LICENSESPRING_SERVER_ENV_BY_PROPERTY = Map.of(
    "orchestrator.licensespring.environment", "SQ_LICENSESPRING_ENV",
    "orchestrator.licensespring.apiKey", "SQ_LICENSESPRING_API_KEY",
    "orchestrator.licensespring.sharedKey", "SQ_LICENSESPRING_SHARED_KEY");

  private final Configuration configuration;
  private final String baseUrl;
  private final Map<Edition, String> licensesPerEdition = new EnumMap<>(Edition.class);

  Licenses(Configuration configuration, String baseUrl) {
    this.configuration = configuration;
    this.baseUrl = baseUrl;
  }

  public Licenses(Configuration configuration) {
    this(configuration, "https://raw.githubusercontent.com/SonarSource/licenses/");
  }

  public String getLicense(Edition edition, Version version) {
    if (!version.isGreaterThanOrEquals(7, 9)) {
      throw new IllegalArgumentException(String.format("Commercial licenses of SonarQube %s are no longer supported", version));
    }
    return licensesPerEdition.computeIfAbsent(edition, e -> {
      String filename = switch (e) {
        case DEVELOPER -> "de.txt";
        case ENTERPRISE, ENTERPRISE_LW -> "ee.txt";
        case DATACENTER -> "dce.txt";
        default -> throw new IllegalStateException("License does not exist for edition " + e);
      };
      return download(baseUrl + "master/edition_testing/" + filename);
    });
  }

  /**
   * The LicenseSpring license key (format {@code XXXX-XXXX-XXXX-XXXX}) to be activated online by SonarQube Server.
   */
  public String getLicenseSpringKey() {
    String key = configuration.getString(LICENSESPRING_KEY_PROPERTY, configuration.getString(LICENSESPRING_KEY_ENV_VARIABLE));
    requireNonNull(key, () -> format("Please provide the LicenseSpring license key with the property %s or the env variable %s",
      LICENSESPRING_KEY_PROPERTY, LICENSESPRING_KEY_ENV_VARIABLE));
    return StringUtils.trim(key);
  }

  /**
   * Environment variables to be passed to the SonarQube Server process so that it targets the configured LicenseSpring tenant.
   * Each variable can be defined either with its orchestrator property or directly with its name.
   * Undefined variables are not returned, so that SonarQube Server keeps its default tenant.
   */
  public Map<String, String> getLicenseSpringServerEnvironment() {
    Map<String, String> env = new LinkedHashMap<>();
    LICENSESPRING_SERVER_ENV_BY_PROPERTY.forEach((property, envVariable) -> {
      String value = configuration.getString(property, configuration.getString(envVariable));
      if (StringUtils.isNotBlank(value)) {
        env.put(envVariable, value);
      }
    });
    return env;
  }

  private String download(String url) {
    HttpResponse response = HttpClientFactory.create().newCall(HttpUrl.parse(url))
      .setHeader("Authorization", "token " + loadGithubToken())
      .executeUnsafely();
    if (response.isSuccessful()) {
      return cleanUpLicense(response.getBodyAsString());
    }
    throw new IllegalStateException(format("Fail to download license. URL [%s] returned code [%d]", url, response.getCode()));
  }

  private static String cleanUpLicense(String body) {
    String s = defaultIfNull(body, "");
    if (s.contains("-")) {
      s = StringUtils.substringAfterLast(s, "-");
    }
    return StringUtils.trim(s);
  }

  private String loadGithubToken() {
    String token = configuration.getString(TOKEN_PROPERTY, configuration.getString(TOKEN_ENV_VARIABLE));
    requireNonNull(token, () -> format("Please provide your GitHub token with the property %s or the env variable %s", TOKEN_PROPERTY, TOKEN_ENV_VARIABLE));
    return token;
  }
}
