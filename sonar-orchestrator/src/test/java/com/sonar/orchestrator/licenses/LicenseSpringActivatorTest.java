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

import com.sonar.orchestrator.container.Server;
import com.sonar.orchestrator.http.HttpClientFactory;
import com.sonar.orchestrator.http.HttpException;
import com.sonar.orchestrator.util.Version;
import mockwebserver3.MockResponse;
import mockwebserver3.RecordedRequest;
import mockwebserver3.junit4.MockWebServerRule;
import okhttp3.Credentials;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class LicenseSpringActivatorTest {

  private static final String LICENSE_KEY = "AAAA-BBBB-CCCC-DDDD";

  @Rule
  public MockWebServerRule sonarQube = new MockWebServerRule();

  private final Server server = mock(Server.class);
  private final LicenseSpringActivator underTest = new LicenseSpringActivator(server);

  @Before
  public void setUp() {
    when(server.version()).thenReturn(Version.create("2026.5.0.10000"));
    when(server.newHttpCall(anyString()))
      .thenAnswer(invocation -> HttpClientFactory.create().newCall(sonarQube.getServer().url(invocation.getArgument(0, String.class))));
  }

  @Test
  public void activate_posts_license_key_to_online_activation_endpoint() throws Exception {
    sonarQube.getServer().enqueue(new MockResponse.Builder().code(201).build());

    underTest.activate(LICENSE_KEY);

    RecordedRequest request = sonarQube.getServer().takeRequest();
    assertThat(request.getMethod()).isEqualTo("POST");
    assertThat(request.getTarget()).isEqualTo("/api/v2/entitlements/online-activation");
    assertThat(request.getHeaders().get("Authorization")).isEqualTo(Credentials.basic("admin", "admin"));
    assertThat(request.getHeaders().get("Content-Type")).startsWith("application/json");
    assertThat(request.getBody().utf8()).isEqualTo("{\"licenseKey\":\"" + LICENSE_KEY + "\"}");
  }

  @Test
  public void activate_fails_if_server_rejects_license() {
    sonarQube.getServer().enqueue(new MockResponse.Builder().code(502).body("LicenseSpring is not reachable").build());

    assertThatThrownBy(() -> underTest.activate(LICENSE_KEY))
      .isInstanceOf(IllegalStateException.class)
      .hasMessage("Fail to activate the LicenseSpring license. SonarQube Server returned code [502]: LicenseSpring is not reachable")
      .hasCauseInstanceOf(HttpException.class);
  }

  @Test
  public void activate_fails_if_server_is_older_than_2026_5() {
    when(server.version()).thenReturn(Version.create("2026.4.0.10000"));

    assertThatThrownBy(() -> underTest.activate(LICENSE_KEY))
      .isInstanceOf(IllegalStateException.class)
      .hasMessage("LicenseSpring licenses require SonarQube Server 2026.5 or later. Got 2026.4.0.10000.");
    assertThat(sonarQube.getServer().getRequestCount()).isZero();
  }

  @Test
  public void checkSupported_fails_without_request_if_server_is_older_than_2026_5() {
    when(server.version()).thenReturn(Version.create("2026.4.0.10000"));

    assertThatThrownBy(underTest::checkSupported)
      .isInstanceOf(IllegalStateException.class)
      .hasMessage("LicenseSpring licenses require SonarQube Server 2026.5 or later. Got 2026.4.0.10000.");
    assertThat(sonarQube.getServer().getRequestCount()).isZero();
  }

  @Test
  public void checkSupported_passes_if_server_is_2026_5_or_later() {
    underTest.checkSupported();

    assertThat(sonarQube.getServer().getRequestCount()).isZero();
  }

  @Test
  public void deactivate_deletes_license() throws Exception {
    sonarQube.getServer().enqueue(new MockResponse.Builder().code(204).build());

    underTest.deactivate();

    RecordedRequest request = sonarQube.getServer().takeRequest();
    assertThat(request.getMethod()).isEqualTo("DELETE");
    assertThat(request.getTarget()).isEqualTo("/api/v2/entitlements/license");
    assertThat(request.getHeaders().get("Authorization")).isEqualTo(Credentials.basic("admin", "admin"));
  }

  @Test
  public void deactivateQuietly_does_not_fail_if_server_rejects_request() {
    sonarQube.getServer().enqueue(new MockResponse.Builder().code(500).build());

    assertThatCode(underTest::deactivateQuietly).doesNotThrowAnyException();
    assertThat(sonarQube.getServer().getRequestCount()).isEqualTo(1);
  }
}
