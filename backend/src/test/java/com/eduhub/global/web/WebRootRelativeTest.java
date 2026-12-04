package com.eduhub.global.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

/** 상대 경로면 꺼진다 (D-56). 작업 폴더의 파일이 서빙되면 안 된다. */
@SpringBootTest(properties = "eduhub.web-root=src/main")
@AutoConfigureMockMvc
class WebRootRelativeTest {

	@Autowired
	MockMvc mockMvc;

	@Test
	void 루트와_SPA_경로와_작업_폴더_파일은_404이다() throws Exception {
		for (String path : new String[] {"/", "/courses", "/build.gradle.kts", "/resources/application.yml"}) {
			assertThat(mockMvc.perform(get(path)).andReturn().getResponse().getStatus()).as(path).isEqualTo(404);
		}
	}
}
