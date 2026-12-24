/*
 * Orchestrator Locators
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
package com.sonar.orchestrator.locator;

import com.sonar.orchestrator.config.Configuration;
import com.sonar.orchestrator.http.HttpCall;
import com.sonar.orchestrator.http.HttpClient;
import com.sonar.orchestrator.http.HttpClientFactory;
import com.sonar.orchestrator.http.HttpResponse;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.stream.Stream;
import javax.annotation.Nullable;
import okhttp3.HttpUrl;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import static org.assertj.core.api.AssertionsForClassTypes.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class ArtifactoryFactoryTest {

  @TempDir
  Path homeDir;

  private static final String DEFAULT_REPOSITORY = "https://repox.jfrog.io/artifactory";
  private static final String INTERNAL_REPOSITORY = "https://repox-internal.dev.sonar.build/artifactory";
  private static final String SOME_MAVEN_REPOSITORY = "https://localhost:9000/maven-repo";
  private static final String ACCESS_TOKEN = "access_token";
  private static final String API_KEY = "api_key";

  @ParameterizedTest
  @MethodSource("params")
  void createArtifactory_shouldInstantiateCorrectArtifactory(Parameters parameters) {
    Artifactory result = ArtifactoryFactory.createArtifactory(getConfiguration(parameters.getInputUrl(), parameters.getInputApiKey(), parameters.getInputAccessToken()));

    Assertions.assertEquals(parameters.getExpectedUrl(), result.getBaseUrl());
    Assertions.assertEquals(parameters.getExpectedApiKey(), result.getApiKey());
    Assertions.assertEquals(parameters.getExpectedAccessToken(), result.getAccessToken());
    assertThat(result).isInstanceOf(parameters.getExpectedClass());
  }

  @ParameterizedTest
  @ValueSource(strings = {
    "https://repox.jfrog.io",
    "https://repox-internal.dev.sonar.build",
    "https://repox-internal.dev.sonar.build/artifactory",
    "https://repox-internal.sonar.build",
    "https://repox-internal.sonar.build/artifactory",
    "https://repox.sonar.build",
    "https://repox.sonar.build/artifactory",
    "https://repox.dev.sonar.build",
    "https://repox.dev.sonar.build/artifactory",
    "https://REPOX-INTERNAL.SONAR.BUILD:443/artifactory",
    "https://REPOX-INTERNAL.DEV.SONAR.BUILD:443/artifactory",
    "https://REPOX.SONAR.BUILD:443/artifactory",
    "https://REPOX.DEV.SONAR.BUILD:443/artifactory"
  })
  void authenticated_hosts_preserve_credentials(String url) {
    try (MockedStatic<HttpClientFactory> clients = mockStatic(HttpClientFactory.class)) {
      Artifactory result = ArtifactoryFactory.createArtifactory(getConfiguration(url, API_KEY, ACCESS_TOKEN));

      assertThat(result).isInstanceOf(DefaultArtifactory.class);
      assertThat(result.getBaseUrl()).isEqualTo(url);
      assertThat(result.getAccessToken()).isEqualTo(ACCESS_TOKEN);
      assertThat(result.getApiKey()).isEqualTo(API_KEY);
      clients.verifyNoInteractions();
    }
  }

  @ParameterizedTest
  @MethodSource("edgeHostsAndTokenKeys")
  void edge_uses_configured_access_token(String url, String tokenKey) {
    Configuration configuration = Configuration.builder()
      .setProperty("orchestrator.home", homeDir)
      .setProperty("orchestrator.artifactory.url", url)
      .setProperty(tokenKey, ACCESS_TOKEN)
      .build();

    Artifactory result = ArtifactoryFactory.createArtifactory(configuration);

    assertThat(result).isInstanceOf(DefaultArtifactory.class);
    assertThat(result.getAccessToken()).isEqualTo(ACCESS_TOKEN);
  }

  @ParameterizedTest
  @ValueSource(strings = {
    "https://repox.jfrog.io.example.com/artifactory",
    "https://prefix-repox.jfrog.io/artifactory",
    "https://repox-internal.dev.sonar.build.example.com/artifactory",
    "https://prefix-repox-internal.dev.sonar.build/artifactory",
    "https://repox-internal.sonar.build.example.com/artifactory",
    "https://prefix-repox-internal.sonar.build/artifactory",
    "https://repox.sonar.build.example.com/artifactory",
    "https://prefix-repox.sonar.build/artifactory",
    "https://repox.dev.sonar.build.example.com/artifactory",
    "https://prefix-repox.dev.sonar.build/artifactory",
    "https://repox.dev.sonar.build@example.com/artifactory",
    "https://example.com/repox.dev.sonar.build",
    "https://repox-internal.sonar.build@example.com/artifactory",
    "https://example.com/repox-internal.sonar.build"
  })
  void unrelated_hosts_do_not_receive_credentials(String url) {
    Artifactory result = ArtifactoryFactory.createArtifactory(getConfiguration(url, API_KEY, ACCESS_TOKEN));

    assertThat(result).isInstanceOf(MavenArtifactory.class);
    assertThat(result.getAccessToken()).isNull();
    assertThat(result.getApiKey()).isNull();
  }

  @ParameterizedTest
  @MethodSource("edgeHostsAndVersionAliases")
  void edge_version_search_uses_only_configured_host_and_includes_remotes(String baseUrl, String alias, String repository) {
    HttpClient client = mock(HttpClient.class);
    HttpCall call = mock(HttpCall.class);
    HttpResponse response = mock(HttpResponse.class);
    when(client.newCall(any(HttpUrl.class))).thenReturn(call);
    when(call.execute()).thenReturn(response);
    when(response.getBodyAsString()).thenReturn("{\"results\":[{\"version\":\"1.2\"}]}");

    try (MockedStatic<HttpClientFactory> clients = mockStatic(HttpClientFactory.class)) {
      clients.when(HttpClientFactory::create).thenReturn(client);
      Artifactory result = ArtifactoryFactory.createArtifactory(getConfiguration(baseUrl, API_KEY, ACCESS_TOKEN));
      clients.verifyNoInteractions();

      assertThat(result.resolveVersion(MavenLocation.of("org.example", "plugin", alias))).hasValue("1.2");

      ArgumentCaptor<HttpUrl> request = ArgumentCaptor.forClass(HttpUrl.class);
      verify(client).newCall(request.capture());
      assertThat(request.getValue()).hasToString(baseUrl
        + "/api/search/versions?g=org.example&a=plugin&remote=1&repos=" + repository + "&v=*");
      verify(call).setHeader("Authorization", "Bearer " + ACCESS_TOKEN);
      clients.verify(HttpClientFactory::create);
      verifyNoMoreInteractions(client);
    }
  }

  private static Stream<String> edgeHosts() {
    return Stream.of("https://repox-internal.sonar.build/artifactory", "https://repox-internal.dev.sonar.build/artifactory",
      "https://repox.sonar.build/artifactory", "https://repox.dev.sonar.build/artifactory");
  }

  private static Stream<Arguments> edgeHostsAndTokenKeys() {
    return edgeHosts().flatMap(url -> Stream.of("orchestrator.artifactory.accessToken", "ARTIFACTORY_ACCESS_TOKEN")
      .map(tokenKey -> Arguments.of(url, tokenKey)));
  }

  private static Stream<Arguments> edgeHostsAndVersionAliases() {
    return edgeHosts().flatMap(url -> Stream.of(
      Arguments.of(url, "LATEST_RELEASE", "sonarsource-releases"),
      Arguments.of(url, "DEV", "sonarsource-builds")));
  }

  private Configuration getConfiguration(String url, String apiKey, String accessToken) {
    HashMap<String, String> properties = new HashMap<>();
    properties.put("orchestrator.artifactory.url", url);
    properties.put("orchestrator.artifactory.apiKey", apiKey);
    properties.put("orchestrator.artifactory.accessToken", accessToken);
    return Configuration.builder()
      .addProperties(properties)
      .setProperty("orchestrator.home", homeDir)
      .build();
  }

  private static Stream<Arguments> params() {
    return Stream.of(
      Arguments.of(new Parameters(null, DEFAULT_REPOSITORY, API_KEY, API_KEY, ACCESS_TOKEN, ACCESS_TOKEN, DefaultArtifactory.class)),
      Arguments.of(new Parameters("", DEFAULT_REPOSITORY, API_KEY, API_KEY, ACCESS_TOKEN, ACCESS_TOKEN, DefaultArtifactory.class)),
      Arguments.of(new Parameters(DEFAULT_REPOSITORY, DEFAULT_REPOSITORY, API_KEY, API_KEY, ACCESS_TOKEN, ACCESS_TOKEN, DefaultArtifactory.class)),
      Arguments.of(new Parameters(INTERNAL_REPOSITORY, INTERNAL_REPOSITORY, API_KEY, API_KEY, ACCESS_TOKEN, ACCESS_TOKEN, DefaultArtifactory.class)),
      Arguments.of(new Parameters(SOME_MAVEN_REPOSITORY, SOME_MAVEN_REPOSITORY, API_KEY, null, ACCESS_TOKEN, null, MavenArtifactory.class))
    );
  }

  static class Parameters {
    private final String inputUrl;
    private final String expectedUrl;
    private final String inputApiKey;
    private final String expectedApiKey;
    private final String inputAccessToken;
    private final String expectedAccessToken;
    private final Class<?> expectedClass;

    public Parameters(@Nullable String inputUrl, String expectedUrl, String inputApiKey, @Nullable String expectedApiKey, String inputAccessToken,
      @Nullable String expectedAccessToken, Class<?> expectedClass) {
      this.inputUrl = inputUrl;
      this.expectedUrl = expectedUrl;
      this.inputApiKey = inputApiKey;
      this.expectedApiKey = expectedApiKey;
      this.inputAccessToken = inputAccessToken;
      this.expectedAccessToken = expectedAccessToken;
      this.expectedClass = expectedClass;
    }

    public String getInputUrl() {
      return inputUrl;
    }

    public String getExpectedUrl() {
      return expectedUrl;
    }

    public String getInputApiKey() {
      return inputApiKey;
    }

    public String getExpectedApiKey() {
      return expectedApiKey;
    }

    public String getInputAccessToken() {
      return inputAccessToken;
    }

    public String getExpectedAccessToken() {
      return expectedAccessToken;
    }

    public Class<?> getExpectedClass() {
      return expectedClass;
    }
  }
}