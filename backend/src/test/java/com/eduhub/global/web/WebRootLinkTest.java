package com.eduhub.global.web;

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

/** web-root가 current 링크(배포 스크립트의 정션과 같은 역할)일 때 링크를 바꾸면 새 내용이 나온다 (D-56). */
@SpringBootTest
@AutoConfigureMockMvc
class WebRootLinkTest {

	@TempDir
	static Path tempDir;

	static boolean linked;

	@DynamicPropertySource
	static void 설정(DynamicPropertyRegistry registry) throws Exception {
		Files.createDirectories(tempDir.resolve("releases/a"));
		Files.createDirectories(tempDir.resolve("releases/b"));
		Files.writeString(tempDir.resolve("releases/a/index.html"), "release-a");
		Files.writeString(tempDir.resolve("releases/b/index.html"), "release-b");
		try {
			Files.createSymbolicLink(tempDir.resolve("current"), tempDir.resolve("releases/a"));
			linked = true;
		} catch (Exception e) {
			// Windows에서 권한이 없으면 링크 시나리오는 건너뛴다
			linked = false;
		}
		registry.add("eduhub.web-root", () -> tempDir.resolve("current").toString());
	}

	@Autowired
	MockMvc mockMvc;

	@Test
	void 링크를_바꾸면_새_index_html이_나온다() throws Exception {
		assumeTrue(linked, "심볼릭 링크를 만들 수 없는 환경");
		Path current = tempDir.resolve("current");
		mockMvc.perform(get("/courses")).andExpect(status().isOk()).andExpect(content().string("release-a"));

		Files.delete(current);
		Files.createSymbolicLink(current, tempDir.resolve("releases/b"));

		mockMvc.perform(get("/")).andExpect(content().string("release-b"));
		mockMvc.perform(get("/courses")).andExpect(content().string("release-b"));
	}
}
