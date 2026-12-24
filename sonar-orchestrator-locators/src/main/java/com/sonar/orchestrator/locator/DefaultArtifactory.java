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

import com.eclipsesource.json.Json;
import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonValue;
import com.sonar.orchestrator.config.Configuration;
import com.sonar.orchestrator.http.HttpCall;
import java.io.File;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Optional;
import java.util.stream.StreamSupport;
import javax.annotation.Nullable;
import okhttp3.HttpUrl;
import org.apache.maven.artifact.versioning.ComparableVersion;

import static java.util.Arrays.asList;
import static org.apache.commons.lang3.StringUtils.defaultIfEmpty;

public class DefaultArtifactory extends Artifactory {

  protected DefaultArtifactory(File tempDir, String baseUrl, @Nullable String accessToken, @Nullable String apiKey) {
    super(tempDir, baseUrl, accessToken, apiKey);
  }

  protected static DefaultArtifactory create(Configuration configuration) {
    File downloadTempDir = configuration.fileSystem().getTempDir().toFile();
    String baseUrl = defaultIfEmpty(configuration.getStringByKeys("orchestrator.artifactory.url", "ARTIFACTORY_URL"), "https://repox.jfrog.io/repox");
    String apiKey = configuration.getStringByKeys("orchestrator.artifactory.apiKey", "ARTIFACTORY_API_KEY");
    String accessToken = configuration.getStringByKeys("orchestrator.artifactory.accessToken", "ARTIFACTORY_ACCESS_TOKEN");
    return new DefaultArtifactory(downloadTempDir, baseUrl, accessToken, apiKey);
  }

  @Override
  protected boolean doDownload(MavenLocation location, Path destination) {
    for (String repository : asList("sonarsource", "sonarsource-qa")) {
      if (super.downloadFromRepository(location, destination, repository)) {
        return true;
      }
    }
    return false;
  }

  @Override
  public Optional<String> resolveVersion(MavenLocation location) {
    String repositories;
    if (location.getVersion().startsWith("LATEST_RELEASE")) {
      // only the artifacts that have been released
      repositories = "sonarsource-releases";
    } else if (location.getVersion().startsWith("DEV")) {
      // only the artifacts that have been promoted (master + release branches)
      repositories = "sonarsource-builds";
    } else if (location.getVersion().startsWith("LTS") || location.getVersion().contains("COMPATIBLE")) {
      throw new IllegalStateException("Unsupported version alias for " + location);
    } else {
      return Optional.of(location.getVersion());
    }

    HttpUrl url = HttpUrl.parse(baseUrl).newBuilder()
      .addPathSegments("api/search/versions")
      .addQueryParameter("g", location.getGroupId())
      .addQueryParameter("a", location.getArtifactId())
      // remote=1 is required for Edge (repox.sonar.build / repox.dev.sonar.build): sonarsource-releases/builds are virtuals of
      // Smart Remotes, and Artifactory skips remotes when remote=0 (returns 404 "Unable to find
      // artifact versions"). SaaS still works with remote=1 because locals are always searched.
      .addQueryParameter("remote", "1")
      .addQueryParameter("repos", repositories)
      .addQueryParameter("v", extractVersionFromAlias(location.getVersion()) + "*")
      .build();

    HttpCall call = newArtifactoryCall(url);
    try {
      JsonValue json = Json.parse(call.execute().getBodyAsString());
      JsonArray results = json.asObject().get("results").asArray();
      return StreamSupport.stream(results.spliterator(), false)
        .map(result -> result.asObject().get("version").asString())
        .map(ComparableVersion::new)
        .max(Comparator.naturalOrder())
        .map(ComparableVersion::toString);

    } catch (Exception e) {
      throw new IllegalStateException("Fail to request versions at " + url, e);
    }
  }

}
