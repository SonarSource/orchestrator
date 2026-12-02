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

import com.eclipsesource.json.Json;
import com.sonar.orchestrator.container.Server;
import com.sonar.orchestrator.http.HttpException;
import com.sonar.orchestrator.http.HttpMethod;
import com.sonar.orchestrator.util.Version;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static com.sonar.orchestrator.util.Preconditions.checkState;
import static java.lang.String.format;

/**
 * Activates and releases LicenseSpring licenses through the entitlements web services of SonarQube Server.
 * Online activation requires SonarQube Server to reach the LicenseSpring API.
 *
 * @since 6.4
 */
public class LicenseSpringActivator {

  private static final Logger LOGGER = LoggerFactory.getLogger(LicenseSpringActivator.class);

  static final String ONLINE_ACTIVATION_PATH = "api/v2/entitlements/online-activation";
  static final String LICENSE_PATH = "api/v2/entitlements/license";

  private final Server server;

  public LicenseSpringActivator(Server server) {
    this.server = server;
  }

  /**
   * Fails if the server does not support LicenseSpring licenses. Nothing is sent to the server.
   * It is part of {@link #activate(String)}, and can be called first by a caller that needs to know
   * whether a request, and so a possible activation, has been made.
   */
  public void checkSupported() {
    Version version = server.version();
    checkState(version.isGreaterThanOrEquals(2026, 5),
      "LicenseSpring licenses require SonarQube Server 2026.5 or later. Got %s.", version);
  }

  public void activate(String licenseKey) {
    checkSupported();
    String body = Json.object().add("licenseKey", licenseKey).toString();
    try {
      server.newHttpCall(ONLINE_ACTIVATION_PATH)
        .setMethod(HttpMethod.POST)
        .setAdminCredentials()
        .setBody(body, "application/json")
        .execute();
    } catch (HttpException e) {
      // the reason of the rejection, for example an unknown key or an unreachable LicenseSpring API, is only in the body
      throw new IllegalStateException(format("Fail to activate the LicenseSpring license. SonarQube Server returned code [%d]: %s",
        e.getCode(), e.getBody()), e);
    }
  }

  /**
   * Deletes the license from SonarQube Server, which releases its activation in LicenseSpring.
   */
  public void deactivate() {
    server.newHttpCall(LICENSE_PATH)
      .setMethod(HttpMethod.DELETE)
      .setAdminCredentials()
      .execute();
  }

  /**
   * Same as {@link #deactivate()}, but failures are only logged, for example when stopping the server.
   */
  public void deactivateQuietly() {
    try {
      deactivate();
    } catch (RuntimeException e) {
      LOGGER.warn("Fail to release the LicenseSpring license activation", e);
    }
  }
}
