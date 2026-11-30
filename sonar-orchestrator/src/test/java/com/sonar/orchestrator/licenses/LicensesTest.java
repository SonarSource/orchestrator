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
import com.sonar.orchestrator.util.Version;
import mockwebserver3.MockResponse;
import mockwebserver3.SocketEffect;
import mockwebserver3.junit4.MockWebServerRule;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.ExpectedException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;

public class LicensesTest {

  private static final String TOKEN_VALUE = "the_user_token";

  @Rule
  public MockWebServerRule github = new MockWebServerRule();

  @Rule
  public ExpectedException expectedException = ExpectedException.none();

  @Test
  public void download_edition_license_and_remove_header_if_present() {
    Licenses underTest = newLicenses(true);
    github.getServer().enqueue(new MockResponse.Builder().body("-----\nheader\n----\nabcde\n\r\n").build());

    Version version = Version.create("7.9.0.10000");
    assertThat(underTest.getLicense(Edition.DEVELOPER, version)).isEqualTo("abcde");
  }

  @Test
  public void fail_if_license_not_found() {
    github.getServer().enqueue(new MockResponse.Builder().code(404).build());

    expectedException.expect(IllegalStateException.class);
    expectedException.expectMessage("Fail to download license. URL [http://localhost:" + github.getServer().getPort() + "/master/edition_testing/de.txt] returned code [404]");

    newLicenses(true).getLicense(Edition.DEVELOPER, Version.create("8.0.0.10000"));
  }

  @Test
  public void fail_if_connection_failure() {
    github.getServer().enqueue(new MockResponse.Builder().onResponseStart(SocketEffect.ShutdownConnection.INSTANCE).build());

    expectedException.expect(IllegalStateException.class);
    expectedException.expectMessage("Can not call http://localhost:" + github.getServer().getPort() + "/master/edition_testing/de.txt due to network failure");

    newLicenses(true).getLicense(Edition.DEVELOPER, Version.create("8.0.0.10000"));
  }

  @Test
  public void fail_if_github_token_is_not_defined() {
    expectedException.expect(RuntimeException.class);
    expectedException.expectMessage("Please provide your GitHub token with the property github.token or the env variable GITHUB_TOKEN");

    newLicenses(false).getLicense(Edition.DEVELOPER, Version.create("8.0.0.10000"));
  }

  @Test
  public void get_licensespring_key_from_property() {
    Licenses underTest = new Licenses(Configuration.builder()
      .setProperty("orchestrator.licensespring.licenseKey", " AAAA-BBBB-CCCC-DDDD\n")
      .setProperty("LICENSESPRING_LICENSE_KEY", "ignored")
      .build());

    assertThat(underTest.getLicenseSpringKey()).isEqualTo("AAAA-BBBB-CCCC-DDDD");
  }

  @Test
  public void get_licensespring_key_from_env_variable() {
    Licenses underTest = new Licenses(Configuration.builder()
      .setProperty("LICENSESPRING_LICENSE_KEY", "AAAA-BBBB-CCCC-DDDD")
      .build());

    assertThat(underTest.getLicenseSpringKey()).isEqualTo("AAAA-BBBB-CCCC-DDDD");
  }

  @Test
  public void fail_if_licensespring_key_is_not_defined() {
    Licenses underTest = new Licenses(Configuration.builder().build());

    assertThatThrownBy(underTest::getLicenseSpringKey)
      .isInstanceOf(NullPointerException.class)
      .hasMessage("Please provide the LicenseSpring license key with the property orchestrator.licensespring.licenseKey or the env variable LICENSESPRING_LICENSE_KEY");
  }

  @Test
  public void licensespring_server_environment_is_read_from_properties_then_env_variables() {
    Licenses underTest = new Licenses(Configuration.builder()
      .setProperty("orchestrator.licensespring.environment", "staging")
      .setProperty("SQ_LICENSESPRING_ENV", "ignored")
      .setProperty("SQ_LICENSESPRING_API_KEY", "the_api_key")
      .setProperty("orchestrator.licensespring.sharedKey", " ")
      .build());

    assertThat(underTest.getLicenseSpringServerEnvironment()).containsOnly(
      entry("SQ_LICENSESPRING_ENV", "staging"),
      entry("SQ_LICENSESPRING_API_KEY", "the_api_key"));
  }

  @Test
  public void licensespring_server_environment_is_empty_if_not_configured() {
    Licenses underTest = new Licenses(Configuration.builder().build());

    assertThat(underTest.getLicenseSpringServerEnvironment()).isEmpty();
  }

  private Licenses newLicenses(boolean withGithubToken) {
    Configuration configuration = Configuration.builder()
      .setProperty("github.token", withGithubToken ? TOKEN_VALUE : null)
      .build();
    return new Licenses(configuration, "http://localhost:" + github.getServer().getPort() + "/");
  }
}
