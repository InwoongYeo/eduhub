package com.eduhub.global.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** "/" 전용 처리기의 메서드 제한 (D-56). */
class WebRootIndexHandlerTest {

	@TempDir
	Path tempDir;

	@Test
	void GET_HEAD_외_메서드는_405이고_Allow_헤더가_있다() throws Exception {
		Files.writeString(tempDir.resolve("index.html"), "index");
		WebRootConfig config = new WebRootConfig(tempDir.toString());
		MockHttpServletResponse response = new MockHttpServletResponse();

		config.indexHandler().handleRequest(new MockHttpServletRequest("POST", "/"), response);

		assertThat(response.getStatus()).isEqualTo(405);
		assertThat(response.getHeader("Allow")).isEqualTo("GET, HEAD");
	}
}
