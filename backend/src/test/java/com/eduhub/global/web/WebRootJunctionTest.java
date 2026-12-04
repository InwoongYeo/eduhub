package com.eduhub.global.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** 운영 배포 스크립트처럼 Windows 정션(mklink /J)으로 current를 바꿔도 새 내용이 나온다 (D-56). */
@SpringBootTest
@AutoConfigureMockMvc
class WebRootJunctionTest {

	@TempDir
	static Path tempDir;

	static boolean junctionCreated;

	@DynamicPropertySource
	static void 설정(DynamicPropertyRegistry registry) throws Exception {
		Files.createDirectories(tempDir.resolve("releases/a"));
		Files.createDirectories(tempDir.resolve("releases/b"));
		Files.writeString(tempDir.resolve("releases/a/index.html"), "release-a");
		Files.writeString(tempDir.resolve("releases/b/index.html"), "release-b");
		junctionCreated = isWindows() && mklink(tempDir.resolve("current"), tempDir.resolve("releases/a"));
		registry.add("eduhub.web-root", () -> tempDir.resolve("current").toString());
	}

	private static boolean isWindows() {
		return System.getProperty("os.name", "").toLowerCase().contains("win");
	}

	private static boolean mklink(Path link, Path target) {
		try {
			Process process = new ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), target.toString())
					.redirectErrorStream(true).start();
			process.getInputStream().readAllBytes();
			return process.waitFor() == 0 && Files.isDirectory(link);
		} catch (Exception e) {
			return false;
		}
	}

	@Autowired
	MockMvc mockMvc;

	@Test
	void 정션을_다시_만들면_새_index_html이_나오고_이전_폴더는_남는다() throws Exception {
		assumeTrue(junctionCreated, "Windows 정션을 만들 수 없는 환경");
		Path current = tempDir.resolve("current");
		mockMvc.perform(get("/courses")).andExpect(status().isOk()).andExpect(content().string("release-a"));

		Files.delete(current);
		assertThat(Files.exists(tempDir.resolve("releases/a/index.html"))).isTrue();
		assertThat(mklink(current, tempDir.resolve("releases/b"))).isTrue();

		mockMvc.perform(get("/")).andExpect(content().string("release-b"));
		mockMvc.perform(get("/courses")).andExpect(content().string("release-b"));
	}
}
