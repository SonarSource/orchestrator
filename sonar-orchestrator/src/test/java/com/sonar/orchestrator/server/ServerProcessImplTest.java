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
package com.sonar.orchestrator.server;

import com.sonar.orchestrator.TestModules;
import com.sonar.orchestrator.container.Server;
import com.sonar.orchestrator.util.Version;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.apache.commons.exec.CommandLine;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.DisableOnDebug;
import org.junit.rules.ExpectedException;
import org.junit.rules.TemporaryFolder;
import org.junit.rules.TestRule;
import org.junit.rules.Timeout;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;


public class ServerProcessImplTest {

  @Rule
  public TemporaryFolder temp = new TemporaryFolder();

  @Rule
  public ExpectedException expectedException = ExpectedException.none();

  @Rule
  public TestRule safeguard = new DisableOnDebug(new Timeout(30, TimeUnit.SECONDS));

  private ServerCommandLineFactory commandLineFactory = mock(ServerCommandLineFactory.class);
  private Server server = mock(Server.class);
  private StartupLogWatcher logWatcher = mock(StartupLogWatcher.class);
  private ServerProcessImpl underTest = new ServerProcessImpl(commandLineFactory, server, logWatcher);

  @Test
  public void fresh_env_contains_additional_variables() {
    Map<String, String> env = ServerProcessImpl.freshEnv(Map.of("SQ_LICENSESPRING_ENV", "staging", "GEM_HOME", "/gems"));

    assertThat(env)
      .containsEntry("SQ_LICENSESPRING_ENV", "staging")
      .containsEntry("GEM_HOME", "/gems")
      .doesNotContainKey("RAILS_ENV");
  }

  @Test
  public void successfully_start_and_stop() throws Exception {
    prepareValidCommand("com.sonar.orchestrator.echo.SonarQubeEmulator");
    underTest.start();

    verify(logWatcher).isStarted("starting");
    verify(logWatcher).isStarted("started");

    underTest.stop();
    verify(logWatcher).isStarted("stopped");
  }

  @Test
  public void jvm_shutdown_runs_the_action_while_the_server_is_up_then_stops_it() throws Exception {
    prepareValidCommand("com.sonar.orchestrator.echo.SonarQubeEmulator");
    // the emulator exits as soon as the file of a previous stop is there
    Files.deleteIfExists(new File("../echo/target/temp/sharedmemory").toPath());
    AtomicBoolean serverUpDuringAction = new AtomicBoolean();
    underTest.setBeforeJvmShutdown(() -> serverUpDuringAction.set(underTest.isProcessAlive()));
    underTest.start();

    underTest.shutdownHook().run();

    assertThat(serverUpDuringAction).isTrue();
    assertThat(underTest.isProcessAlive()).isFalse();
  }

  @Test
  public void jvm_shutdown_stops_the_server_even_if_the_action_fails() throws Exception {
    prepareValidCommand("com.sonar.orchestrator.echo.SonarQubeEmulator");
    underTest.setBeforeJvmShutdown(() -> {
      throw new IllegalStateException("boom");
    });
    underTest.start();

    underTest.shutdownHook().run();

    assertThat(underTest.isProcessAlive()).isFalse();
  }

  @Test
  public void jvm_shutdown_does_not_run_the_action_if_the_server_is_already_stopped() throws Exception {
    prepareValidCommand("com.sonar.orchestrator.echo.SonarQubeEmulator");
    AtomicBoolean actionRun = new AtomicBoolean();
    underTest.setBeforeJvmShutdown(() -> actionRun.set(true));
    underTest.start();
    Thread hook = underTest.shutdownHook();
    underTest.stop();

    hook.run();

    assertThat(actionRun).isFalse();
  }

  @Test
  public void stop_unregisters_the_jvm_shutdown_hook() throws Exception {
    prepareValidCommand("com.sonar.orchestrator.echo.SonarQubeEmulator");
    Files.deleteIfExists(new File("../echo/target/temp/sharedmemory").toPath());
    underTest.start();
    Thread hook = underTest.shutdownHook();

    underTest.stop();

    assertThat(underTest.shutdownHook()).isNull();
    // a hook that is not registered anymore can not be removed again
    assertThat(Runtime.getRuntime().removeShutdownHook(hook)).isFalse();
  }

  @Test
  public void can_not_start_twice() throws Exception {
    prepareValidCommand("com.sonar.orchestrator.echo.SonarQubeEmulator");
    underTest.start();
    try {
      expectedException.expectMessage("Server is already started");
      expectedException.expect(IllegalStateException.class);
      underTest.start();
    } finally {
      underTest.stop();
    }
  }

  @Test
  public void can_stop_if_not_started() throws Exception {
    prepareValidCommand("com.sonar.orchestrator.echo.SonarQubeEmulator");
    underTest.start();
    underTest.stop();

    // following stops do not fail
    underTest.stop();
    underTest.stop();

    assertThat(underTest.isProcessAlive()).isFalse();
  }

  @Test
  public void fail_if_command_can_not_be_executed() throws Exception {
    when(server.version()).thenReturn(Version.create("6.7"));

    // execute an invalid command from an invalid directory. That should fail.
    File invalidDir = temp.newFolder();
    when(server.getHome()).thenReturn(invalidDir);
    invalidDir.delete();
    when(commandLineFactory.create(server)).thenReturn(new CommandLine("command_does_not_exist"));

    expectedException.expectMessage("Can not execute command");
    underTest.start();
  }

  @Test
  public void fail_if_server_fails_to_start() throws Exception {
    prepareValidCommand("com.sonar.orchestrator.echo.Fail");

    expectedException.expect(IllegalStateException.class);
    expectedException.expectMessage("Server startup failure");
    underTest.start();

    verify(logWatcher).isStarted("starting");
    verify(logWatcher).isStarted("error");

    underTest.stop();
  }

  @Test
  public void fail_if_server_version_is_older_than_6_2() {
    when(server.version()).thenReturn(Version.create("5.6"));

    expectedException.expect(IllegalStateException.class);
    expectedException.expectMessage("Minimum supported version of SonarQube is 6.2. Got 5.6.");
    underTest.start();
  }

  @Test
  public void fail_on_timeout_if_process_is_alive_but_not_correctly_started() throws IOException {
    prepareValidCommand("com.sonar.orchestrator.echo.Stuck");
    underTest.setStartupTimeout(1);
    // process is stuck, force kill. Let's reduce the regular stop command to
    // 1ms so that test does not wait for 5 minutes before force the kill
    underTest.setStopTimeout(1);

    expectedException.expectMessage("Server did not start in timely fashion");
    underTest.start();

    assertThat(underTest.isProcessAlive()).isFalse();
  }

  private void prepareValidCommand(String mainClass) throws IOException {
    when(server.version()).thenReturn(Version.create("6.7"));
    when(server.getHome()).thenReturn(new File("../echo/target"));
    File jar = TestModules.getFile("../echo/target", "echo-*.jar");
    when(logWatcher.isStarted("started")).thenReturn(true);

    when(commandLineFactory.create(server)).thenReturn(
      new CommandLine("java")
      .addArgument("-cp")
      .addArgument(jar.getCanonicalPath())
      .addArgument(mainClass)
    );
  }


}
