package com.ingest.service;

import static com.ingest.service.IngestTestSupport.count;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.ingest.service.IngestTestSupport.Tenant;
import com.ingest.service.auth.ApiKeyRepository;

/** Runs scripts/post-data.sh and .ps1 against the test server. Skipped if the shell is missing. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = TestKeys.BOOTSTRAP)
@Import(TestcontainersConfiguration.class)
class PostDataScriptsIT {

	private static final boolean WINDOWS = System.getProperty("os.name").toLowerCase().contains("win");

	@LocalServerPort
	int port;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	ApiKeyRepository keys;

	record Result(int exit, String output) {
	}

	private Result run(Tenant t, List<String> command, String extraPath) throws Exception {
		var pb = new ProcessBuilder(command).redirectErrorStream(true);
		pb.environment().put("INGEST_KEY", t.ingestKey());
		if (extraPath != null) {
			pb.environment().merge("PATH", extraPath, (old, add) -> add + java.io.File.pathSeparator + old);
		}
		Process p = pb.start();
		String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		assertThat(p.waitFor(120, TimeUnit.SECONDS)).isTrue();
		return new Result(p.exitValue(), out);
	}

	private void assertLoaded(Tenant t, Result r) {
		assertThat(r.exit()).as(r.output()).isZero();
		assertThat(r.output().lines().filter(l -> l.contains(": HTTP 200 ")).count()).isEqualTo(6);
		assertThat(r.output()).doesNotContain(t.ingestKey());
		assertThat(count(jdbc, "SELECT count(*) FROM golden_members WHERE tenant_id = :t", t.id())).isEqualTo(112);
		assertThat(count(jdbc, "SELECT count(*) FROM claims WHERE tenant_id = :t", t.id())).isEqualTo(8);
	}

	@Test
	void bashScriptPostsAllSixFiles() throws Exception {
		Path gitRoot = null;
		String bash = "bash";
		if (WINDOWS) {
			List<Path> candidates = new ArrayList<>();
			for (String base : new String[] { System.getenv("ProgramFiles"), System.getenv("LOCALAPPDATA") + "\\Programs" }) {
				if (base != null) {
					candidates.add(Path.of(base, "Git"));
				}
			}
			gitRoot = candidates.stream().filter(g -> Files.exists(g.resolve("bin/bash.exe"))).findFirst().orElse(null);
			assumeTrue(gitRoot != null, "Git Bash not found");
			bash = gitRoot.resolve("bin/bash.exe").toString();
		}
		Tenant t = IngestTestSupport.newTenant(keys, jdbc);
		Result r = run(t, List.of(bash, "scripts/post-data.sh", "http://localhost:" + port + "/", "data"),
				gitRoot == null ? null : gitRoot.resolve("mingw64/bin").toString());
		assertLoaded(t, r);
	}

	@Test
	void powershellScriptPostsAllSixFiles() throws Exception {
		Tenant t = IngestTestSupport.newTenant(keys, jdbc);
		Result r;
		try {
			r = run(t, List.of("pwsh", "-NoLogo", "-NoProfile", "-NonInteractive", "-File", "scripts/post-data.ps1",
					"-BaseUrl", "http://localhost:" + port, "-DataDir", "data"), null);
		}
		catch (IOException ex) {
			assumeTrue(false, "pwsh not installed");
			return;
		}
		assertLoaded(t, r);
	}

}
